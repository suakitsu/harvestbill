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
    private const val ALARM_REQUEST_CODE = 4201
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

    private fun buildAlarmPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, ScheduledBillReceiver::class.java).apply {
            action = ACTION_RUN_DUE_BILLS
        }
        return PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    suspend fun runDueAndReschedule(context: Context): Int = runMutex.withLock {
        val app = context.applicationContext as? AutoLedgerApp ?: return 0
        val now = ZonedDateTime.now()
        val executed = app.repository.executeDueScheduledBills(now)

        if (executed.isNotEmpty()) {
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
        }

        rescheduleNextAlarmLocked(app, ZonedDateTime.now())
        executed.size
    }

    suspend fun rescheduleOnly(context: Context) = runMutex.withLock {
        val app = context.applicationContext as? AutoLedgerApp ?: return
        rescheduleNextAlarmLocked(app, ZonedDateTime.now())
    }

    private suspend fun rescheduleNextAlarmLocked(app: AutoLedgerApp, now: ZonedDateTime) {
        val alarmManager = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val enabledTasks = app.repository.getEnabledScheduledBills()
        val pi = buildAlarmPendingIntent(app)
        val nextTriggerMs = ScheduledBillPlanner.earliestNextAlarmMillis(enabledTasks, now)
        if (nextTriggerMs == null) {
            runCatching { alarmManager.cancel(pi) }
            return
        }

        runCatching {
            if (canScheduleExactAlarms(app)) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextTriggerMs, pi)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextTriggerMs, pi)
            }
        }.onFailure { err ->
            android.util.Log.w("ScheduledBillScheduler", "注册定时记账闹钟失败，回退普通闹钟: ${err.javaClass.simpleName}")
            runCatching { alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextTriggerMs, pi) }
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
