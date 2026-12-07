package com.pocket.autoledger.farm.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocket.autoledger.AutoLedgerApp
import com.pocket.autoledger.farm.data.FarmInventoryEntity
import com.pocket.autoledger.farm.data.FarmProfileEntity
import com.pocket.autoledger.farm.data.FarmSavingRecordEntity
import com.pocket.autoledger.farm.engine.DailyBudgetSnapshot
import com.pocket.autoledger.farm.engine.FarmActionResult
import com.pocket.autoledger.farm.engine.FarmGrowthRules
import com.pocket.autoledger.farm.engine.PlotGrowthState
import com.pocket.autoledger.farm.model.FarmCatalog
import com.pocket.autoledger.farm.model.FarmWeather
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class FarmUiState(
    val profile: FarmProfileEntity = FarmProfileEntity(),
    val weather: FarmWeather = FarmWeather.SUNNY,
    val plots: List<PlotGrowthState> = emptyList(),
    val inventory: List<FarmInventoryEntity> = emptyList(),
    val savingRecords: List<FarmSavingRecordEntity> = emptyList(),
    val todayBudget: DailyBudgetSnapshot = DailyBudgetSnapshot("", 8_000L, 0L, 0),
    val yesterdayBudget: DailyBudgetSnapshot = DailyBudgetSnapshot("", 8_000L, 0L, 0),
    val nowMs: Long = System.currentTimeMillis()
) {
    val matureCount: Int get() = plots.count { it.isMature }
    val growingCount: Int get() = plots.count { it.crop != null && !it.isMature }
    val emptyPlotIndex: Int? get() = plots.firstOrNull { it.isUnlocked && it.crop == null }?.plot?.plotIndex
    val inventoryItemCount: Int get() = inventory.sumOf { it.quantity }
    val wishTreeStage: Int get() = FarmCatalog.wishTreeStage(profile.savedTotalCents, profile.wishGoalCents)
    val canSettleYesterday: Boolean
        get() = yesterdayBudget.dateKey.isNotEmpty() &&
            profile.lastSettledDate < yesterdayBudget.dateKey &&
            yesterdayBudget.txCount > 0 &&
            yesterdayBudget.remainingCents > 0L
    val canClaimZeroSpendToday: Boolean
        get() = todayBudget.dateKey.isNotEmpty() &&
            profile.lastZeroSpendDate != todayBudget.dateKey &&
            todayBudget.eligibleSpentCents == 0L
    val hasAttentionDot: Boolean
        get() = matureCount > 0 || canSettleYesterday
}

class FarmViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as AutoLedgerApp
    private val engine = app.farmEngine

    private val _manualTickMs = MutableStateFlow(System.currentTimeMillis())
    private val periodicTickFlow = flow {
        emit(System.currentTimeMillis())
        while (true) {
            delay(15_000L)
            emit(System.currentTimeMillis())
        }
    }
    private val tickerFlow = merge(_manualTickMs, periodicTickFlow)
    private val _todayBudget = MutableStateFlow(DailyBudgetSnapshot("", 8_000L, 0L, 0))
    private val _yesterdayBudget = MutableStateFlow(DailyBudgetSnapshot("", 8_000L, 0L, 0))
    private val _feedback = MutableStateFlow<String?>(null)
    val feedback: StateFlow<String?> = _feedback.asStateFlow()

    private val baseDataFlow = combine(
        engine.observeProfile(),
        engine.observePlots(),
        engine.observeInventory(),
        engine.observeSavingRecords(),
        tickerFlow
    ) { profile, plots, inventory, records, now ->
        val safeProfile = profile ?: FarmProfileEntity()
        val weather = FarmGrowthRules.resolveWeather(safeProfile, now)
        val evaluatedPlots = plots.map {
            FarmGrowthRules.evaluatePlot(
                plot = it,
                weather = weather,
                nowMs = now,
                isUnlocked = FarmGrowthRules.isPlotUnlocked(it.plotIndex, safeProfile.unlockedPlots)
            )
        }
        FarmUiState(
            profile = safeProfile,
            weather = weather,
            plots = evaluatedPlots,
            inventory = inventory,
            savingRecords = records,
            nowMs = now
        )
    }

    val uiState: StateFlow<FarmUiState> = combine(
        baseDataFlow,
        _todayBudget,
        _yesterdayBudget
    ) { base, today, yesterday ->
        base.copy(todayBudget = today, yesterdayBudget = yesterday)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = FarmUiState()
    )

    init {
        viewModelScope.launch {
            engine.ensureReady()
            refreshBudgets()
        }
    }

    fun refreshBudgets() {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            _manualTickMs.value = now
            _todayBudget.value = engine.getTodayBudgetSnapshot(now)
            _yesterdayBudget.value = engine.getYesterdayBudgetSnapshot(now)
        }
    }

    fun consumeFeedback() {
        _feedback.value = null
    }

    private fun runAction(block: suspend () -> FarmActionResult) {
        viewModelScope.launch {
            val result = block()
            _feedback.value = result.message
            refreshBudgets()
        }
    }

    fun plantCrop(plotIndex: Int, cropId: String) = runAction { engine.plantCrop(plotIndex, cropId) }
    fun waterPlot(plotIndex: Int) = runAction { engine.waterPlot(plotIndex) }
    fun waterAll() = runAction { engine.waterAllGrowing() }
    fun harvestPlot(plotIndex: Int) = runAction { engine.harvestPlot(plotIndex) }
    fun harvestAll() = runAction { engine.harvestAllMature() }
    fun sellAllInventory() = runAction { engine.sellAllInventory() }
    fun upgradePlotSoil(plotIndex: Int) = runAction { engine.upgradePlotSoil(plotIndex) }
    fun settleYesterday() = runAction { engine.settleYesterdaySurplus() }
    fun claimZeroSpend() = runAction { engine.claimZeroSpendCheckIn() }

    fun recordWeeding(title: String, savedYuan: Double) {
        val cents = (savedYuan * 100.0).toLong()
        runAction { engine.recordWeedingSave(title, cents) }
    }

    fun updateBudgetAndWish(
        dailyBudgetYuan: Double,
        excludedCategories: Set<String>,
        wishTitle: String,
        wishGoalYuan: Double
    ) {
        val budgetCents = (dailyBudgetYuan * 100.0).toLong()
        val goalCents = (wishGoalYuan * 100.0).toLong()
        runAction {
            engine.updateBudgetAndWish(
                dailyBudgetCents = budgetCents,
                excludedCategories = excludedCategories,
                wishTitle = wishTitle,
                wishGoalCents = goalCents
            )
        }
    }
}
