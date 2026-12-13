package com.pocket.autoledger.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.pocket.autoledger.AutoLedgerApp
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.data.repository.ExecutedScheduledBill
import com.pocket.autoledger.util.NotificationHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZonedDateTime

object ScheduledBillScheduler {

    const val ACTION_RUN_DUE_BILLS = "com.pocket.autoledger.ACTION_RUN_SCHEDULED_BILLS"
    private const val MAIN_ALARM_REQUEST_CODE = 4201
    private const val BACKUP_ALARM_REQUEST_CODE = 4202
    private const val RECOVERY_DELAY_MS = 10 * 60_000L
    private const val BACKUP_OFFSET_MS = 5 * 60_000L
    private const val CONTINUATION_DELAY_MS = 8_000L
    private val runMutex = Mutex()

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
    }

    fun openExactAlarmSettings(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun buildAlarmPendingIntent(context: Context, requestCode: Int): PendingIntent {
        val intent = Intent(context, ScheduledBillReceiver::class.java).apply {
            action = ACTION_RUN_DUE_BILLS
            data = Uri.parse("harvestbill://scheduled/alarm/$requestCode")
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /**
     * DB-independent fallback wakeup registered when execution or rescheduling fails,
     * ensuring a single transient error never permanently breaks the alarm chain.
     */
    private fun scheduleRecoveryAlarm(context: Context, delayMs: Long = RECOVERY_DELAY_MS) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val backupPi = buildAlarmPendingIntent(context, BACKUP_ALARM_REQUEST_CODE)
        val triggerAt = System.currentTimeMillis() + delayMs
        runCatching {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, backupPi)
        }.onFailure { err ->
            android.util.Log.e("ScheduledBillScheduler", "注册恢复闹钟失败: ${err.javaClass.simpleName}", err)
        }
    }

    private fun notifyExecutedBills(app: AutoLedgerApp, executed: List<ExecutedScheduledBill>) {
        if (executed.isEmpty()) return
        try {
            if (executed.size <= 3) {
                executed.forEach { item ->
                    NotificationHelper.showScheduledRecordedNotification(
                        context = app,
                        txId = item.transaction.id,
                        amountCents = item.transaction.amountCents,
                        type = TransactionType.fromName(item.transaction.type),
                        categoryName = item.transaction.categoryName,
                        merchant = item.transaction.merchant,
                        channel = PaymentChannel.fromName(item.transaction.paymentChannel),
                        scheduleLabel = ScheduledBillPlanner.formatScheduleLabel(item.task)
                    )
                }
            } else {
                val first = executed.first()
                NotificationHelper.showScheduledSummaryNotification(
                    context = app,
                    count = executed.size,
                    latestTxId = first.transaction.id,
                    sampleTitle = first.transaction.merchant
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            android.util.Log.w("ScheduledBillScheduler", "定时记账通知发送失败: ${e.javaClass.simpleName}")
        }
    }

    suspend fun runDueAndReschedule(context: Context): Int = runMutex.withLock {
        val app = context.applicationContext as? AutoLedgerApp ?: return 0
        try {
            val report = app.repository.executeDueScheduledBills(ZonedDateTime.now())
            notifyExecutedBills(app, report.executed)
            if (report.hasMoreDue) {
                // Continue remaining catch-up batch shortly without risking BroadcastReceiver ANR
                scheduleRecoveryAlarm(app, CONTINUATION_DELAY_MS)
            } else {
                rescheduleNextAlarmLocked(app, ZonedDateTime.now(), hasFailures = report.failedTaskIds.isNotEmpty())
            }
            report.executed.size
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            android.util.Log.e("ScheduledBillScheduler", "定时记账执行或重调度异常，已安排恢复重试", e)
            scheduleRecoveryAlarm(app)
            throw e
        }
    }

    suspend fun rescheduleOnly(context: Context) = runMutex.withLock {
        val app = context.applicationContext as? AutoLedgerApp ?: return
        try {
            rescheduleNextAlarmLocked(app, ZonedDateTime.now(), hasFailures = false)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            android.util.Log.e("ScheduledBillScheduler", "重调度定时闹钟失败，已安排恢复重试", e)
            scheduleRecoveryAlarm(app)
            throw e
        }
    }

    private suspend fun rescheduleNextAlarmLocked(
        app: AutoLedgerApp,
        now: ZonedDateTime,
        hasFailures: Boolean
    ) {
        val alarmManager = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val enabledTasks = app.repository.getEnabledScheduledBills()
        val mainPi = buildAlarmPendingIntent(app, MAIN_ALARM_REQUEST_CODE)
        val backupPi = buildAlarmPendingIntent(app, BACKUP_ALARM_REQUEST_CODE)
        val nextTriggerMs = ScheduledBillPlanner.earliestNextAlarmMillis(enabledTasks, now)
        if (nextTriggerMs == null) {
            runCatching { alarmManager.cancel(mainPi) }
            runCatching { alarmManager.cancel(backupPi) }
            return
        }

        val exactGranted = canScheduleExactAlarms(app)
        var scheduledMain = false
        if (exactGranted) {
            scheduledMain = runCatching {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextTriggerMs, mainPi)
                true
            }.onFailure { err ->
                android.util.Log.w("ScheduledBillScheduler", "精确闹钟注册失败，回退普通闹钟: ${err.javaClass.simpleName}")
            }.getOrDefault(false)
        }

        if (scheduledMain) {
            // Register a non-exact backup alarm that survives Android 12+ exact-alarm revocation
            val backupAt = if (hasFailures) {
                minOf(nextTriggerMs + BACKUP_OFFSET_MS, System.currentTimeMillis() + RECOVERY_DELAY_MS)
            } else {
                nextTriggerMs + BACKUP_OFFSET_MS
            }
            runCatching {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, backupAt, backupPi)
            }.onFailure { err ->
                android.util.Log.w("ScheduledBillScheduler", "备份闹钟注册失败: ${err.javaClass.simpleName}")
            }
        } else {
            // Exact alarm unavailable or failed -> use non-exact alarm as primary and clear redundant backup
            runCatching { alarmManager.cancel(backupPi) }
            val triggerAt = if (hasFailures) {
                minOf(nextTriggerMs, System.currentTimeMillis() + RECOVERY_DELAY_MS)
            } else {
                nextTriggerMs
            }
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, mainPi)
        }
    }
}

class ScheduledBillReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != ScheduledBillScheduler.ACTION_RUN_DUE_BILLS &&
            action != AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        ) {
            return
        }
        val app = context.applicationContext as? AutoLedgerApp ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ScheduledBillScheduler.runDueAndReschedule(app)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                android.util.Log.w("ScheduledBillReceiver", "执行定时记账失败: ${e.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }
}
