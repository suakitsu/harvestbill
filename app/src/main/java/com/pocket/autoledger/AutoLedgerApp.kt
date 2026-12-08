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
import com.pocket.autoledger.util.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AutoLedgerApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var database: AutoLedgerDatabase
        private set
    lateinit var settingsStore: SettingsStore
        private set
    lateinit var repository: LedgerRepository
        private set
    lateinit var farmEngine: FarmEngine
        private set
    lateinit var ocrEngine: OfflineOcrEngine
        private set
    lateinit var aiClient: AiCategoryClient
        private set
    lateinit var classifier: BillClassifier
        private set
    lateinit var coordinator: BillCaptureCoordinator
        private set
    lateinit var debugOverlayManager: DebugDumpOverlayManager
        private set

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.ensureChannels(this)

        database = AutoLedgerDatabase.getInstance(this)
        settingsStore = SettingsStore(this)
        repository = LedgerRepository(database)
        farmEngine = FarmEngine(database)
        repository.changeListener = farmEngine
        ocrEngine = OfflineOcrEngine()
        aiClient = AiCategoryClient()
        classifier = BillClassifier(repository, aiClient)
        DynamicRuleEngine.initialize(this)
        coordinator = BillCaptureCoordinator(this, repository, settingsStore, classifier, aiClient)
        debugOverlayManager = DebugDumpOverlayManager(this)

        appScope.launch {
            repository.ensureInitialized()
            val settings = settingsStore.current()
            if (settings.keepAliveNotification && settings.autoLedgerEnabled) {
                KeepAliveForegroundService.syncState(this@AutoLedgerApp, true)
            }
            if (settings.debugDumpOverlayEnabled) {
                debugOverlayManager.setVisible(true)
            }
        }
    }
}
