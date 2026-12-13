package com.pocket.autoledger.service

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.pocket.autoledger.AutoLedgerApp
import com.pocket.autoledger.util.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class KeepAliveForegroundService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = NotificationHelper.buildKeepAliveNotification(
            context = this,
            accessibilityAlive = AutoLedgerAccessibilityService.isRunning
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NotificationHelper.KEEP_ALIVE_NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NotificationHelper.KEEP_ALIVE_NOTIF_ID, notification)
        }

        if (intent?.action == ACTION_RECOGNIZE_CURRENT_SCREEN) {
            val started = AutoLedgerAccessibilityService.requestShadeDismissAndRecognize()
            if (!started) {
                mainHandler.post {
                    Toast.makeText(
                        this,
                        "请先开启 HarvestBill 无障碍服务后再使用一键识屏",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_RECOGNIZE_CURRENT_SCREEN = "com.pocket.autoledger.ACTION_RECOGNIZE_CURRENT_SCREEN"
        fun syncState(context: Context, enabled: Boolean) {
            val intent = Intent(context, KeepAliveForegroundService::class.java)
            if (enabled) {
                runCatching { ContextCompat.startForegroundService(context, intent) }
            } else {
                runCatching { context.stopService(intent) }
            }
        }

        fun refreshIfNeeded(context: Context) {
            val app = context.applicationContext as? AutoLedgerApp ?: return
            CoroutineScope(Dispatchers.IO).launch {
                val settings = app.settingsStore.current()
                if (settings.keepAliveNotification && settings.autoLedgerEnabled) {
                    syncState(context, true)
                }
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val supported = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!supported) return
        val app = context.applicationContext as? AutoLedgerApp ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                try {
                    ScheduledBillScheduler.runDueAndReschedule(app)
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    android.util.Log.w("BootReceiver", "恢复定时记账失败：${e.javaClass.simpleName}")
                }
                if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                    try {
                        val settings = app.settingsStore.current()
                        if (settings.keepAliveNotification && settings.autoLedgerEnabled) {
                            KeepAliveForegroundService.syncState(app, true)
                        }
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        android.util.Log.w("BootReceiver", "恢复守护服务失败：${e.javaClass.simpleName}")
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
