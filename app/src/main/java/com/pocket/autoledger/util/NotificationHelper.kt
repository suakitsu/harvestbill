package com.pocket.autoledger.util

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.pocket.autoledger.MainActivity
import com.pocket.autoledger.R
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.service.KeepAliveForegroundService

object NotificationHelper {

    private const val LEGACY_CHANNEL_KEEP_ALIVE = "auto_ledger_keep_alive"
    private const val LEGACY_CHANNEL_KEEP_ALIVE_V2 = "auto_ledger_keep_alive_v2"
    const val CHANNEL_KEEP_ALIVE = "auto_ledger_keep_alive_v3"
    const val CHANNEL_AUTO_RECORD = "auto_ledger_records"
    const val KEEP_ALIVE_NOTIF_ID = 1001

    @Volatile
    private var channelsReady = false

    @Synchronized
    fun ensureChannels(context: Context) {
        if (channelsReady || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { manager.deleteNotificationChannel(LEGACY_CHANNEL_KEEP_ALIVE) }
        runCatching { manager.deleteNotificationChannel(LEGACY_CHANNEL_KEEP_ALIVE_V2) }

        // IMPORTANCE_DEFAULT with null sound & no vibration stays 100% silent while preventing
        // Android 12+/HyperOS from auto-collapsing the persistent notification into the minimized silent tray,
        // so the "识图记账" button is immediately visible and tappable on pull-down without expanding first!
        val keepAlive = NotificationChannel(
            CHANNEL_KEEP_ALIVE,
            "自动记账运行守护",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "保持后台自动记账稳定运行，并在下拉通知栏直接展示「识图记账」快捷按钮（全程静音）"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val records = NotificationChannel(
            CHANNEL_AUTO_RECORD,
            "自动记账入账提醒",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "静默自动记账完成后的金额与分类摘要提醒"
        }

        manager.createNotificationChannels(listOf(keepAlive, records))
        channelsReady = true
    }

    fun buildKeepAliveNotification(context: Context, accessibilityAlive: Boolean): Notification {
        ensureChannels(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPi = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val recognizeIntent = Intent(context, KeepAliveForegroundService::class.java).apply {
            action = KeepAliveForegroundService.ACTION_RECOGNIZE_CURRENT_SCREEN
        }
        val recognizePi = PendingIntent.getForegroundService(
            context,
            1002,
            recognizeIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val title = if (accessibilityAlive) "HarvestBill 守护中" else "HarvestBill 待授权"
        val subtitle = if (accessibilityAlive) "自动记账运行中" else "点击前往开启无障碍"

        val compactView = RemoteViews(context.packageName, R.layout.notification_keep_alive).apply {
            setTextViewText(R.id.tv_notif_title, title)
            setTextViewText(R.id.tv_notif_subtitle, subtitle)
            setOnClickPendingIntent(R.id.btn_recognize_screen, recognizePi)
        }

        return NotificationCompat.Builder(context, CHANNEL_KEEP_ALIVE)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(compactView)
            .setCustomBigContentView(compactView)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(openPi)
            .build()
    }

    fun showSilentRecordedNotification(
        context: Context,
        txId: Long,
        amountCents: Long,
        type: TransactionType,
        categoryName: String,
        merchant: String,
        channel: PaymentChannel
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannels(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            data = android.net.Uri.Builder()
                .scheme("autoledger")
                .authority("transaction")
                .appendPath(txId.toString())
                .build()
            putExtra("open_tx_id", txId)
        }
        val pi = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val amountStr = MoneyFormat.centsToDisplay(amountCents, type)
        val notif = NotificationCompat.Builder(context, CHANNEL_AUTO_RECORD)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("已自动记账 $amountStr · $categoryName")
            .setContentText("${channel.shortLabel} | $merchant（点击可修改分类）")
            .setSilent(true)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(txId.toString(), 2000, notif)
        }
    }

    fun showOverlayRequiredNotification(
        context: Context,
        amountCents: Long,
        type: TransactionType,
        merchant: String,
        channel: PaymentChannel
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannels(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            2099,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val amountStr = MoneyFormat.centsToDisplay(amountCents, type)
        val notif = NotificationCompat.Builder(context, CHANNEL_AUTO_RECORD)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("待确认账单 $amountStr（缺少悬浮窗权限）")
            .setContentText("${channel.shortLabel} | $merchant（已拦截直存，请开启悬浮窗后确认）")
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify("overlay_pending", 2099, notif)
        }
    }

    fun showScheduledRecordedNotification(
        context: Context,
        txId: Long,
        amountCents: Long,
        type: TransactionType,
        categoryName: String,
        merchant: String,
        channel: PaymentChannel,
        scheduleLabel: String
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannels(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            action = "com.pocket.autoledger.OPEN_SCHEDULED_TX"
            data = android.net.Uri.parse("harvestbill://scheduled/transaction/$txId")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("open_tx_id", txId)
        }
        val pi = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val amountStr = MoneyFormat.centsToDisplay(amountCents, type)
        val notif = NotificationCompat.Builder(context, CHANNEL_AUTO_RECORD)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("定时记账已完成 $amountStr · $categoryName")
            .setContentText("${channel.shortLabel} | $merchant（$scheduleLabel 自动入账）")
            .setSilent(true)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify("scheduled_$txId", 3001, notif)
        }
    }

    fun showScheduledSummaryNotification(
        context: Context,
        count: Int,
        latestTxId: Long,
        sampleTitle: String
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannels(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            action = "com.pocket.autoledger.OPEN_SCHEDULED_SUMMARY"
            data = android.net.Uri.parse("harvestbill://scheduled/summary")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("open_tx_id", latestTxId)
        }
        val pi = PendingIntent.getActivity(
            context,
            3099,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_AUTO_RECORD)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("已完成 $count 笔定时记账")
            .setContentText("包含「$sampleTitle」等定时账单，点击查看明细")
            .setSilent(true)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify("scheduled_summary", 3099, notif)
        }
    }
}
