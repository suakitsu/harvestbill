package com.pocket.autoledger.data.prefs

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.pocket.autoledger.classifier.AiCategoryClient
import com.pocket.autoledger.data.model.RecordMode
import com.pocket.autoledger.parser.DynamicRuleEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val legacyApiKeyPref = stringPreferencesKey("ai_api_key")
private val encryptedApiKeyPref = stringPreferencesKey("ai_api_key_gcm_v1")

internal object LocalKeystoreCipher {
    private const val ALIAS = "com.pocket.autoledger.ai_api_key.v1"
    private const val PROVIDER = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    @Synchronized
    private fun key(create: Boolean): SecretKey {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) { "系统不支持密钥库 AES" }
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        val existing = store.getKey(ALIAS, null)
        if (existing is SecretKey) return existing
        check(create && !store.containsAlias(ALIAS)) { "解密密钥不可用" }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    fun encrypt(value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val data = Base64.encodeToString(
            cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP
        )
        return "$iv:$data"
    }

    fun decrypt(value: String): String {
        val parts = value.split(':', limit = 2)
        require(parts.size == 2)
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val data = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(data), Charsets.UTF_8)
    }
}

private object ApiKeyMigration : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        currentData[legacyApiKeyPref] != null

    override suspend fun migrate(currentData: Preferences): Preferences {
        val old = currentData[legacyApiKeyPref] ?: return currentData
        val next = currentData.toMutablePreferences()
        if (old.isNotEmpty() && currentData[encryptedApiKeyPref] == null) {
            try {
                next[encryptedApiKeyPref] = LocalKeystoreCipher.encrypt(old)
            } catch (_: Exception) {
                return currentData
            }
        }
        next.remove(legacyApiKeyPref)
        return next
    }

    override suspend fun cleanUp() = Unit
}

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "auto_ledger_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
    produceMigrations = { listOf(ApiKeyMigration) }
)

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
    val floatingAiOrbEnabled: Boolean = false,
    val floatingOrbRightSide: Boolean = true,
    val floatingOrbYFraction: Float = 0.72f,
    val farmEnabled: Boolean = true,
    val activeBookId: String = "personal",
    val syncDeviceId: String = ""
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
        val ACTIVE_BOOK_ID = stringPreferencesKey("active_book_id")
        val SYNC_DEVICE_ID = stringPreferencesKey("sync_device_id")
    }

    private fun orbFraction(value: Float): Float =
        if (value.isFinite()) value.coerceIn(0.14f, 0.84f) else 0.72f

    private fun decode(prefs: Preferences): AppSettings {
        val encrypted = prefs[encryptedApiKeyPref]
        val apiKey = if (encrypted == null) {
            prefs[legacyApiKeyPref].orEmpty()
        } else {
            try {
                LocalKeystoreCipher.decrypt(encrypted)
            } catch (_: Exception) {
                ""
            }
        }
        val useCustom = prefs[Keys.AI_USE_CUSTOM] ?: false
        val savedModel = prefs[Keys.AI_MODEL] ?: AiCategoryClient.DEFAULT_MODEL
        return AppSettings(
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
            overlayCountdownSeconds = (prefs[Keys.OVERLAY_COUNTDOWN] ?: 5).coerceIn(0, 30),
            keepAliveNotification = prefs[Keys.KEEP_ALIVE_NOTIFICATION] ?: true,
            debugDumpOverlayEnabled = prefs[Keys.DEBUG_DUMP_OVERLAY] ?: false,
            aiEnabled = prefs[Keys.AI_ENABLED] ?: false,
            aiFallbackBillParseEnabled = prefs[Keys.AI_FALLBACK_BILL_PARSE] ?: true,
            customRuleFeedUrl = DynamicRuleEngine.resolveRuleFeedUrl(prefs[Keys.CUSTOM_RULE_FEED_URL]),
            aiUseCustomProvider = useCustom,
            aiBaseUrl = prefs[Keys.AI_BASE_URL] ?: AiCategoryClient.DEFAULT_BASE_URL,
            aiApiKey = apiKey,
            aiModel = if (!useCustom && (savedModel == "deepseek-flash" || savedModel == "deepseek-v4-pro")) {
                AiCategoryClient.DEFAULT_MODEL
            } else {
                savedModel
            },
            floatingAiOrbEnabled = prefs[Keys.FLOATING_AI_ORB_ENABLED] ?: false,
            floatingOrbRightSide = prefs[Keys.FLOATING_ORB_RIGHT_SIDE] ?: true,
            floatingOrbYFraction = orbFraction(prefs[Keys.FLOATING_ORB_Y_FRACTION] ?: 0.72f),
            farmEnabled = prefs[Keys.FARM_ENABLED] ?: true,
            activeBookId = prefs[Keys.ACTIVE_BOOK_ID]?.takeIf { it.isNotBlank() } ?: "personal",
            syncDeviceId = prefs[Keys.SYNC_DEVICE_ID].orEmpty()
        )
    }

    // Decoding a configured API key may make blocking calls to Android Keystore.
    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map(::decode).flowOn(Dispatchers.IO)

    suspend fun current(): AppSettings = settingsFlow.first()

    suspend fun getOrCreateDeviceId(): String {
        val existing = current().syncDeviceId
        if (existing.isNotBlank()) return existing
        var resolved = ""
        context.dataStore.edit { prefs ->
            val saved = prefs[Keys.SYNC_DEVICE_ID]
            if (!saved.isNullOrBlank()) {
                resolved = saved
            } else {
                val created = "dev_" + java.util.UUID.randomUUID().toString().replace("-", "").take(12)
                prefs[Keys.SYNC_DEVICE_ID] = created
                resolved = created
            }
        }
        return resolved
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { prefs ->
            val old = decode(prefs)
            val updated = transform(old)
            val newKey = updated.aiApiKey.trim()
            if (newKey != old.aiApiKey) {
                if (newKey.isEmpty()) {
                    prefs.remove(encryptedApiKeyPref)
                } else {
                    prefs[encryptedApiKeyPref] = try {
                        LocalKeystoreCipher.encrypt(newKey)
                    } catch (e: Exception) {
                        throw java.io.IOException("安全存储不可用，API 密钥未保存", e)
                    }
                }
                prefs.remove(legacyApiKeyPref)
            }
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
            prefs[Keys.OVERLAY_COUNTDOWN] = updated.overlayCountdownSeconds.coerceIn(0, 30)
            prefs[Keys.KEEP_ALIVE_NOTIFICATION] = updated.keepAliveNotification
            prefs[Keys.DEBUG_DUMP_OVERLAY] = updated.debugDumpOverlayEnabled
            prefs[Keys.AI_ENABLED] = updated.aiEnabled
            prefs[Keys.AI_FALLBACK_BILL_PARSE] = updated.aiFallbackBillParseEnabled
            prefs[Keys.CUSTOM_RULE_FEED_URL] = updated.customRuleFeedUrl.trim()
                .ifBlank { DynamicRuleEngine.DEFAULT_RULE_FEED_URL }
            prefs[Keys.AI_USE_CUSTOM] = updated.aiUseCustomProvider
            prefs[Keys.AI_BASE_URL] = updated.aiBaseUrl.trim()
            prefs[Keys.AI_MODEL] = updated.aiModel.trim()
            prefs[Keys.FLOATING_AI_ORB_ENABLED] = updated.floatingAiOrbEnabled
            prefs[Keys.FLOATING_ORB_RIGHT_SIDE] = updated.floatingOrbRightSide
            prefs[Keys.FLOATING_ORB_Y_FRACTION] = orbFraction(updated.floatingOrbYFraction)
            prefs[Keys.FARM_ENABLED] = updated.farmEnabled
            prefs[Keys.ACTIVE_BOOK_ID] = updated.activeBookId.trim().ifBlank { "personal" }
            if (updated.syncDeviceId.isNotBlank()) {
                prefs[Keys.SYNC_DEVICE_ID] = updated.syncDeviceId
            }
        }
    }
}
