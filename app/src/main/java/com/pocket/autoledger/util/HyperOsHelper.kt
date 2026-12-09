package com.pocket.autoledger.util

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.pocket.autoledger.service.AutoLedgerAccessibilityService
import com.pocket.autoledger.service.PaymentNotificationService

data class PermissionHealth(
    val accessibilityEnabled: Boolean,
    val accessibilityConnected: Boolean,
    val notificationListenerEnabled: Boolean,
    val overlayGranted: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val postNotificationGranted: Boolean,
    val isXiaomiDevice: Boolean
)

object HyperOsHelper {

    fun isXiaomiDevice(): Boolean {
        val m = Build.MANUFACTURER.lowercase()
        val b = Build.BRAND.lowercase()
        return m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") ||
            b.contains("xiaomi") || b.contains("redmi") || b.contains("poco")
    }

    fun inspectHealth(context: Context): PermissionHealth {
        val accEnabled = isAccessibilityServiceEnabled(context)
        val accConnected = AutoLedgerAccessibilityService.isRunning
        val notifListener = isNotificationListenerEnabled(context)
        val overlay = Settings.canDrawOverlays(context)
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryIgnored = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        val postNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        return PermissionHealth(
            accessibilityEnabled = accEnabled,
            accessibilityConnected = accConnected,
            notificationListenerEnabled = notifListener,
            overlayGranted = overlay,
            batteryOptimizationIgnored = batteryIgnored,
            postNotificationGranted = postNotif,
            isXiaomiDevice = isXiaomiDevice()
        )
    }

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val expected = ComponentName(context, AutoLedgerAccessibilityService::class.java).flattenToString()
        val expectedShort = ComponentName(context, AutoLedgerAccessibilityService::class.java).flattenToShortString()
        return enabledServices.split(':').any {
            it.equals(expected, ignoreCase = true) || it.equals(expectedShort, ignoreCase = true)
        }
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val flat = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        val expected = ComponentName(context, PaymentNotificationService::class.java)
        return flat.split(':').any {
            ComponentName.unflattenFromString(it.trim()) == expected
        }
    }

    fun openAppDetails(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        safeStart(context, intent)
    }

    fun openAccessibilitySettings(context: Context) {
        safeStart(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun openNotificationListenerSettings(context: Context) {
        safeStart(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun openOverlayPermissionSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        safeStart(context, intent) { openAppDetails(context) }
    }

    fun openIgnoreBatteryOptimization(context: Context) {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        safeStart(context, intent) {
            safeStart(
                context,
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    /**
     * Xiaomi HyperOS / MIUI specific: "后台弹出界面" + "显示悬浮窗" permission editor.
     */
    fun openXiaomiPermissionEditor(context: Context) {
        val miuiIntent = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
            setClassName(
                "com.miui.securitycenter",
                "com.miui.permcenter.permissions.PermissionsEditorActivity"
            )
            putExtra("extra_pkgname", context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        safeStart(context, miuiIntent) { openAppDetails(context) }
    }

    /**
     * Xiaomi HyperOS / MIUI specific: Auto-start management.
     */
    fun openXiaomiAutoStart(context: Context) {
        val autoStartIntent = Intent().apply {
            component = ComponentName(
                "com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity"
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        safeStart(context, autoStartIntent) { openAppDetails(context) }
    }

    /**
     * Xiaomi HyperOS / MIUI specific: Per-app battery saver ("省电策略 -> 无限制").
     */
    fun openXiaomiBatterySaver(context: Context) {
        val batteryIntent = Intent().apply {
            component = ComponentName(
                "com.miui.powerkeeper",
                "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"
            )
            putExtra("package_name", context.packageName)
            putExtra("package_label", "HarvestBill")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        safeStart(context, batteryIntent) { openIgnoreBatteryOptimization(context) }
    }

    /**
     * Opens permission / app-details settings for the device's system speech engine
     * (e.g. Xiaomi "系统语音引擎" com.xiaomi.mibrain.speech) when it rejects third-party callers
     * with ERROR_INSUFFICIENT_PERMISSIONS even though HarvestBill itself already has RECORD_AUDIO.
     */
    fun openSpeechEngineSettings(context: Context, enginePackage: String?) {
        val targetPkg = enginePackage?.trim().orEmpty().ifBlank {
            if (isXiaomiDevice()) "com.xiaomi.mibrain.speech" else ""
        }
        if (targetPkg.isNotEmpty() && isXiaomiDevice()) {
            val miuiPermIntent = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                setClassName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.permissions.PermissionsEditorActivity"
                )
                putExtra("extra_pkgname", targetPkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            safeStart(context, miuiPermIntent) {
                openPackageDetails(context, targetPkg)
            }
            return
        }
        if (targetPkg.isNotEmpty()) {
            openPackageDetails(context, targetPkg)
        } else {
            val voiceSettings = Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            safeStart(context, voiceSettings) { openAppDetails(context) }
        }
    }

    private fun openPackageDetails(context: Context, targetPackage: String) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", targetPackage, null)
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        safeStart(context, intent) {
            val voiceSettings = Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            safeStart(context, voiceSettings)
        }
    }

    private fun safeStart(context: Context, intent: Intent, fallback: (() -> Unit)? = null) {
        runCatching {
            context.startActivity(intent)
        }.onFailure {
            fallback?.invoke()
        }
    }
}
