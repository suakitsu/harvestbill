package com.pocket.autoledger.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.pocket.autoledger.classifier.AiCategoryClient
import com.pocket.autoledger.data.model.RecordMode
import com.pocket.autoledger.parser.DynamicRuleEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "auto_ledger_settings")

data class AppSettings(
    val autoLedgerEnabled: Boolean = true,
    val listenWechat: Boolean = true,
    val listenAlipay: Boolean = true,
    val listenEcommerce: Boolean = true,
    val listenNotifications: Boolean = true,
    val autoOcrFallbackEnabled: Boolean = false,
    val shakeToOcrEnabled: Boolean = false,
    val recordTransfers: Boolean = true,
    val recordBillDetailPage: Boolean = false,
    val recordMode: RecordMode = RecordMode.FLOATING_CONFIRM,
    val overlayCountdownSeconds: Int = 5,
    val keepAliveNotification: Boolean = true,
    val debugDumpOverlayEnabled: Boolean = false,
    val aiEnabled: Boolean = false,
    val aiFallbackBillParseEnabled: Boolean = true,
    val customRuleFeedUrl: String = DynamicRuleEngine.DEFAULT_RULE_FEED_URL,
    val aiUseCustomProvider: Boolean = false,
    val aiBaseUrl: String = AiCategoryClient.DEFAULT_BASE_URL,
    val aiApiKey: String = "",
    val aiModel: String = AiCategoryClient.DEFAULT_MODEL,
    val floatingAiOrbEnabled: Boolean = true,
    val floatingOrbRightSide: Boolean = true,
    val floatingOrbYFraction: Float = 0.72f,
    val farmEnabled: Boolean = true
)

class SettingsStore(private val context: Context) {

    private object Keys {
        val AUTO_LEDGER_ENABLED = booleanPreferencesKey("auto_ledger_enabled")
        val LISTEN_WECHAT = booleanPreferencesKey("listen_wechat")
        val LISTEN_ALIPAY = booleanPreferencesKey("listen_alipay")
        val LISTEN_ECOMMERCE = booleanPreferencesKey("listen_ecommerce")
        val LISTEN_NOTIFICATIONS = booleanPreferencesKey("listen_notifications")
        val AUTO_OCR_FALLBACK = booleanPreferencesKey("auto_ocr_fallback_v2")
        val SHAKE_TO_OCR = booleanPreferencesKey("shake_to_ocr")
        val RECORD_TRANSFERS = booleanPreferencesKey("record_transfers")
        val RECORD_BILL_DETAIL = booleanPreferencesKey("record_bill_detail")
        val RECORD_MODE = stringPreferencesKey("record_mode")
        val OVERLAY_COUNTDOWN = intPreferencesKey("overlay_countdown")
        val KEEP_ALIVE_NOTIFICATION = booleanPreferencesKey("keep_alive_notification")
        val DEBUG_DUMP_OVERLAY = booleanPreferencesKey("debug_dump_overlay")
        val AI_ENABLED = booleanPreferencesKey("ai_enabled")
        val AI_FALLBACK_BILL_PARSE = booleanPreferencesKey("ai_fallback_bill_parse")
        val CUSTOM_RULE_FEED_URL = stringPreferencesKey("custom_rule_feed_url")
        val AI_USE_CUSTOM = booleanPreferencesKey("ai_use_custom")
        val AI_BASE_URL = stringPreferencesKey("ai_base_url")
        val AI_API_KEY = stringPreferencesKey("ai_api_key")
        val AI_MODEL = stringPreferencesKey("ai_model")
        val FLOATING_AI_ORB_ENABLED = booleanPreferencesKey("floating_ai_orb_enabled")
        val FLOATING_ORB_RIGHT_SIDE = booleanPreferencesKey("floating_orb_right_side")
        val FLOATING_ORB_Y_FRACTION = floatPreferencesKey("floating_orb_y_fraction")
        val FARM_ENABLED = booleanPreferencesKey("farm_enabled")
    }

    private fun decode(prefs: Preferences): AppSettings = AppSettings(
        autoLedgerEnabled = prefs[Keys.AUTO_LEDGER_ENABLED] ?: true,
        listenWechat = prefs[Keys.LISTEN_WECHAT] ?: true,
        listenAlipay = prefs[Keys.LISTEN_ALIPAY] ?: true,
        listenEcommerce = prefs[Keys.LISTEN_ECOMMERCE] ?: true,
        listenNotifications = prefs[Keys.LISTEN_NOTIFICATIONS] ?: true,
        autoOcrFallbackEnabled = prefs[Keys.AUTO_OCR_FALLBACK] ?: false,
        shakeToOcrEnabled = prefs[Keys.SHAKE_TO_OCR] ?: false,
        recordTransfers = prefs[Keys.RECORD_TRANSFERS] ?: true,
        recordBillDetailPage = prefs[Keys.RECORD_BILL_DETAIL] ?: false,
        recordMode = RecordMode.fromName(prefs[Keys.RECORD_MODE] ?: RecordMode.FLOATING_CONFIRM.name),
        overlayCountdownSeconds = prefs[Keys.OVERLAY_COUNTDOWN] ?: 5,
        keepAliveNotification = prefs[Keys.KEEP_ALIVE_NOTIFICATION] ?: true,
        debugDumpOverlayEnabled = prefs[Keys.DEBUG_DUMP_OVERLAY] ?: false,
        aiEnabled = prefs[Keys.AI_ENABLED] ?: false,
        aiFallbackBillParseEnabled = prefs[Keys.AI_FALLBACK_BILL_PARSE] ?: true,
        customRuleFeedUrl = prefs[Keys.CUSTOM_RULE_FEED_URL]?.takeIf { it.isNotBlank() }
            ?: DynamicRuleEngine.DEFAULT_RULE_FEED_URL,
        aiUseCustomProvider = prefs[Keys.AI_USE_CUSTOM] ?: false,
        aiBaseUrl = prefs[Keys.AI_BASE_URL] ?: AiCategoryClient.DEFAULT_BASE_URL,
        aiApiKey = prefs[Keys.AI_API_KEY] ?: "",
        aiModel = run {
            val useCustom = prefs[Keys.AI_USE_CUSTOM] ?: false
            val saved = prefs[Keys.AI_MODEL] ?: AiCategoryClient.DEFAULT_MODEL
            if (!useCustom && (saved == "deepseek-flash" || saved == "deepseek-v4-pro")) {
                AiCategoryClient.DEFAULT_MODEL
            } else {
                saved
            }
        },
        floatingAiOrbEnabled = prefs[Keys.FLOATING_AI_ORB_ENABLED] ?: true,
        floatingOrbRightSide = prefs[Keys.FLOATING_ORB_RIGHT_SIDE] ?: true,
        floatingOrbYFraction = (prefs[Keys.FLOATING_ORB_Y_FRACTION] ?: 0.72f).coerceIn(0.14f, 0.84f),
        farmEnabled = prefs[Keys.FARM_ENABLED] ?: true
    )

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map(::decode)

    suspend fun current(): AppSettings = settingsFlow.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { prefs ->
            val updated = transform(decode(prefs))
            prefs[Keys.AUTO_LEDGER_ENABLED] = updated.autoLedgerEnabled
            prefs[Keys.LISTEN_WECHAT] = updated.listenWechat
            prefs[Keys.LISTEN_ALIPAY] = updated.listenAlipay
            prefs[Keys.LISTEN_ECOMMERCE] = updated.listenEcommerce
            prefs[Keys.LISTEN_NOTIFICATIONS] = updated.listenNotifications
            prefs[Keys.AUTO_OCR_FALLBACK] = updated.autoOcrFallbackEnabled
            prefs[Keys.SHAKE_TO_OCR] = updated.shakeToOcrEnabled
            prefs[Keys.RECORD_TRANSFERS] = updated.recordTransfers
            prefs[Keys.RECORD_BILL_DETAIL] = updated.recordBillDetailPage
            prefs[Keys.RECORD_MODE] = updated.recordMode.name
            prefs[Keys.OVERLAY_COUNTDOWN] = updated.overlayCountdownSeconds
            prefs[Keys.KEEP_ALIVE_NOTIFICATION] = updated.keepAliveNotification
            prefs[Keys.DEBUG_DUMP_OVERLAY] = updated.debugDumpOverlayEnabled
            prefs[Keys.AI_ENABLED] = updated.aiEnabled
            prefs[Keys.AI_FALLBACK_BILL_PARSE] = updated.aiFallbackBillParseEnabled
            prefs[Keys.CUSTOM_RULE_FEED_URL] = updated.customRuleFeedUrl.trim()
                .ifBlank { DynamicRuleEngine.DEFAULT_RULE_FEED_URL }
            prefs[Keys.AI_USE_CUSTOM] = updated.aiUseCustomProvider
            prefs[Keys.AI_BASE_URL] = updated.aiBaseUrl.trim()
            prefs[Keys.AI_API_KEY] = updated.aiApiKey.trim()
            prefs[Keys.AI_MODEL] = updated.aiModel.trim()
            prefs[Keys.FLOATING_AI_ORB_ENABLED] = updated.floatingAiOrbEnabled
            prefs[Keys.FLOATING_ORB_RIGHT_SIDE] = updated.floatingOrbRightSide
            prefs[Keys.FLOATING_ORB_Y_FRACTION] = updated.floatingOrbYFraction.coerceIn(0.14f, 0.84f)
            prefs[Keys.FARM_ENABLED] = updated.farmEnabled
        }
    }
}
