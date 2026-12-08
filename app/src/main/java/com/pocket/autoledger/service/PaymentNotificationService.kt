package com.pocket.autoledger.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.pocket.autoledger.AutoLedgerApp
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
        if (sbn == null) return
        val pkg = sbn.packageName.orEmpty()
        if (pkg == packageName) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()

        val candidate = NotificationBillParser.parse(
            packageName = pkg,
            title = title,
            text = text,
            bigText = bigText
        ) ?: return

        val app = applicationContext as? AutoLedgerApp ?: return
        app.coordinator.onCandidateCaptured(candidate, pkg)
    }

    companion object {
        @Volatile
        var isConnected: Boolean = false
            private set
    }
}
