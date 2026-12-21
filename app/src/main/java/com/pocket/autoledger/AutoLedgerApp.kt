package com.pocket.autoledger

import android.app.Application
import com.pocket.autoledger.classifier.AiCategoryClient
import com.pocket.autoledger.classifier.BillClassifier
import com.pocket.autoledger.data.db.AutoLedgerDatabase
import com.pocket.autoledger.data.prefs.SettingsStore
import com.pocket.autoledger.data.repository.LedgerRepository
import com.pocket.autoledger.farm.engine.FarmEngine
import com.pocket.autoledger.ocr.OfflineOcrEngine
import com.pocket.autoledger.overlay.DebugDumpOverlayManager
import com.pocket.autoledger.parser.DynamicRuleEngine
import com.pocket.autoledger.service.BillCaptureCoordinator
import com.pocket.autoledger.service.KeepAliveForegroundService
import com.pocket.autoledger.service.ScheduledBillScheduler
import com.pocket.autoledger.sync.SharedLedgerSyncManager
import com.pocket.autoledger.util.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AutoLedgerApp : Application() {

    private val exceptionHandler = kotlinx.coroutines.CoroutineExceptionHandler { _, error ->
        android.util.Log.e("AutoLedgerApp", "后台初始化未完成", error)
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

    val database: AutoLedgerDatabase by lazy { AutoLedgerDatabase.getInstance(this) }
    val settingsStore: SettingsStore by lazy { SettingsStore(this) }
    val farmEngine: FarmEngine by lazy { FarmEngine(database) }
    val repository: LedgerRepository by lazy {
        LedgerRepository(database).also { it.changeListener = farmEngine }
    }
    val sharedSyncManager: SharedLedgerSyncManager by lazy {
        SharedLedgerSyncManager(repository, settingsStore)
    }
    val ocrEngine: OfflineOcrEngine by lazy { OfflineOcrEngine() }
    val aiClient: AiCategoryClient by lazy { AiCategoryClient() }
    val classifier: BillClassifier by lazy { BillClassifier(repository, aiClient) }
    val coordinator: BillCaptureCoordinator by lazy {
        BillCaptureCoordinator(this, repository, settingsStore, classifier, aiClient)
    }
    val debugOverlayManager: DebugDumpOverlayManager by lazy { DebugDumpOverlayManager(this) }

    private inline fun <T : Any> startupStep(name: String, action: () -> T): T? =
        try {
            action()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            android.util.Log.e("AutoLedgerApp", "$name 初始化失败", e)
            null
        }

    override fun onCreate() {
        super.onCreate()
        val channelsReady = startupStep("通知渠道") {
            NotificationHelper.ensureChannels(this)
            true
        } == true
        val rulesReady = startupStep("动态规则") {
            DynamicRuleEngine.initialize(this)
            true
        } == true

        val captureReady = rulesReady && startupStep("采集协调器") {
            coordinator
            true
        } == true
        val overlay = startupStep("调试悬浮层") { debugOverlayManager }

        appScope.launch {
            val dbReady = startupStep("数据库") {
                repository.ensureInitialized()
                true
            } == true

            if (dbReady) {
                startupStep("定时记账调度") {
                    ScheduledBillScheduler.runDueAndReschedule(this@AutoLedgerApp)
                    Unit
                }
            }

            val settings = startupStep("设置存储") {
                settingsStore.current()
            } ?: return@launch

            if (dbReady && captureReady && channelsReady &&
                settings.keepAliveNotification && settings.autoLedgerEnabled
            ) {
                startupStep("保活服务") {
                    KeepAliveForegroundService.syncState(this@AutoLedgerApp, true)
                    Unit
                }
            }
            if (settings.debugDumpOverlayEnabled && overlay != null) {
                kotlinx.coroutines.withContext(Dispatchers.Main.immediate) {
                    startupStep("显示调试悬浮层") {
                        overlay.setVisible(true)
                        Unit
                    }
                }
            }
        }
    }
}
