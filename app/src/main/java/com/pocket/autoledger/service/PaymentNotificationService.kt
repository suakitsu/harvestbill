package com.pocket.autoledger.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.pocket.autoledger.AutoLedgerApp
import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.parser.DynamicRuleEngine
import com.pocket.autoledger.parser.NotificationBillParser

class PaymentNotificationService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        isConnected = false
    }

    override fun onDestroy() {
        isConnected = false
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        val pkg = posted.packageName.orEmpty()
        if (pkg.isEmpty() || pkg == packageName) return
        val app = applicationContext as? AutoLedgerApp ?: return
        if (!app.coordinator.allowsNotification(pkg)) return

        val extras = posted.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        if (NotificationBillParser.isExplicitlyRejected(title, text, bigText)) return

        val candidate = DynamicRuleEngine.matchNotification(
            packageName = pkg,
            title = title,
            text = text,
            bigText = bigText
        ) ?: NotificationBillParser.parse(
            packageName = pkg,
            title = title,
            text = text,
            bigText = bigText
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
                notificationTitle = title
            )
        }
    }

    companion object {
        @Volatile
        var isConnected: Boolean = false
            private set
    }
}
