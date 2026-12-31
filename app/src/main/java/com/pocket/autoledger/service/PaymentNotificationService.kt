package com.pocket.autoledger.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.pocket.autoledger.AutoLedgerApp
import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.parser.DynamicRuleEngine
import com.pocket.autoledger.parser.NotificationBillParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

class PaymentNotificationService : NotificationListenerService() {

    private val parserScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private data class PendingNotification(
        val app: AutoLedgerApp,
        val packageName: String,
        val title: String,
        val text: String,
        val bigText: String,
        val receivedAt: Long
    )
    private val parserQueue = Channel<PendingNotification>(
        capacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    private val parserWorker = parserScope.launch {
        for (item in parserQueue) {
            try {
                parse(
                    app = item.app,
                    pkg = item.packageName,
                    title = item.title,
                    text = item.text,
                    bigText = item.bigText,
                    receivedAt = item.receivedAt
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("PaymentNotification", "通知解析失败：${e.javaClass.simpleName}")
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        isConnected = false
    }

    override fun onDestroy() {
        parserQueue.close()
        parserScope.cancel()
        isConnected = false
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        val pkg = posted.packageName.orEmpty()
        if (pkg.isEmpty() || pkg == packageName) return
        val app = applicationContext as? AutoLedgerApp ?: return
        if (!app.coordinator.allowsNotification(pkg)) return

        // Never retain the notification (including bitmaps and RemoteViews) on
        // the work queue. Some third-party notifications have malformed extras.
        try {
            val extras = posted.notification?.extras ?: return
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
            if (title.isEmpty() && text.isEmpty() && bigText.isEmpty()) return
            val receivedAt = System.currentTimeMillis()
            parserQueue.trySend(
                PendingNotification(app, pkg, title, text, bigText, receivedAt)
            )
        } catch (e: RuntimeException) {
            android.util.Log.w("PaymentNotification", "通知内容不可读：${e.javaClass.simpleName}")
        }
    }

    private fun parse(
        app: AutoLedgerApp, pkg: String, title: String, text: String, bigText: String, receivedAt: Long
    ) {
        if (NotificationBillParser.isExplicitlyRejected(title, text, bigText)) return

        val candidate = DynamicRuleEngine.matchNotification(
            packageName = pkg,
            title = title,
            text = text,
            bigText = bigText,
            nowMs = receivedAt
        ) ?: NotificationBillParser.parse(
            packageName = pkg,
            title = title,
            text = text,
            bigText = bigText,
            nowMs = receivedAt
        )

        if (candidate != null) {
            app.coordinator.onCandidateCaptured(candidate, pkg)
            return
        }

        val knownAiPkg = pkg == com.pocket.autoledger.parser.WeChatScreenParser.PACKAGE_NAME ||
            pkg == com.pocket.autoledger.parser.AlipayScreenParser.PACKAGE_NAME ||
            com.pocket.autoledger.parser.QQScreenParser.isSupportedPackage(pkg) ||
            com.pocket.autoledger.parser.EcommerceScreenParser.isSupportedPackage(pkg) ||
            DynamicRuleEngine.allNotificationRulePackages().contains(pkg) ||
            NotificationBillParser.isKnownBankOrSmsPackage(pkg)
        if (!knownAiPkg) return

        val rawBody = listOf(title, bigText.ifBlank { text })
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        if (rawBody.length >= 6) {
            app.coordinator.onUnmatchedTextCandidate(
                source = CaptureSource.NOTIFICATION,
                sourcePackage = pkg,
                rawText = rawBody,
                notificationTitle = title,
                nowMs = receivedAt
            )
        }
    }

    companion object {
        @Volatile
        var isConnected: Boolean = false
            private set
    }
}
