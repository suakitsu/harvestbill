package com.pocket.autoledger.farm.engine

import androidx.room.withTransaction
import com.pocket.autoledger.data.db.AutoLedgerDatabase
import com.pocket.autoledger.data.db.TransactionEntity
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.data.repository.LedgerChangeListener
import com.pocket.autoledger.farm.data.FarmInventoryEntity
import com.pocket.autoledger.farm.data.FarmPlotEntity
import com.pocket.autoledger.farm.data.FarmProfileEntity
import com.pocket.autoledger.farm.data.FarmRewardLedgerEntity
import com.pocket.autoledger.farm.data.FarmSavingRecordEntity
import com.pocket.autoledger.farm.model.ContractStatus
import com.pocket.autoledger.farm.model.CropDef
import com.pocket.autoledger.farm.model.FarmCatalog
import com.pocket.autoledger.farm.model.FarmWeather
import com.pocket.autoledger.farm.model.PlotSoilType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.ceil
import kotlin.math.roundToInt

data class PlotGrowthState(
    val plot: FarmPlotEntity,
    val crop: CropDef?,
    val progress: Float,
    val stageIndex: Int,
    val isMature: Boolean,
    val remainingMinutes: Int,
    val isWateredRecently: Boolean,
    val effectiveContractStatus: ContractStatus,
    val isUnlocked: Boolean = true
)

data class FarmActionResult(
    val success: Boolean,
    val message: String,
    val coinsDelta: Int = 0,
    val dewDelta: Int = 0
)

data class DailyBudgetSnapshot(
    val dateKey: String,
    val budgetCents: Long,
    val eligibleSpentCents: Long,
    val txCount: Int
) {
    val remainingCents: Long get() = budgetCents - eligibleSpentCents
    val isOverspent: Boolean get() = eligibleSpentCents > budgetCents
}

object FarmGrowthRules {

    const val WATER_BOOST_SECONDS = 90 * 60L       // 1 dewdrop = +1.5h growth boost
    const val WEED_NUTRIENT_SECONDS = 60 * 60L     // 1 weeding save = +1h growth for all growing plots
    const val WATER_RECENT_WINDOW_MS = 4 * 3_600_000L
    const val DAILY_DEW_TX_CAP = 5
    const val DAILY_CATFIX_CAP = 3
    const val DAILY_WEED_CAP = 2
    const val FERTILE_UPGRADE_COST = 55
    const val GREENHOUSE_UPGRADE_COST = 95

    const val FARM_GRID_DIM = 5
    const val FARM_TOTAL_PLOTS = 25
    const val DEFAULT_UNLOCKED_PLOTS = 4 // Center 2x2 unlocked by default; remaining 21 unlock via future progression

    /**
     * Outward ring unlock order for the 5x5 farm grid (indices 0..24):
     * First 4 = center 2x2 (6, 7, 11, 12); next 5 expand to 3x3; remaining 16 expand to full 5x5.
     */
    val UNLOCK_ORDER: List<Int> = listOf(
        6, 7, 11, 12,
        8, 13, 18, 17, 16,
        1, 2, 3, 5, 10, 15, 21, 22, 23, 19, 14, 9, 0, 4, 20, 24
    )

    fun isPlotUnlocked(plotIndex: Int, unlockedCount: Int): Boolean {
        val rank = UNLOCK_ORDER.indexOf(plotIndex)
        return rank in 0 until unlockedCount.coerceIn(0, FARM_TOTAL_PLOTS)
    }

    fun evaluatePlot(
        plot: FarmPlotEntity,
        weather: FarmWeather,
        nowMs: Long,
        isUnlocked: Boolean = true
    ): PlotGrowthState {
        val crop = FarmCatalog.findCrop(plot.cropId)
            ?: return PlotGrowthState(
                plot = plot,
                crop = null,
                progress = 0f,
                stageIndex = 0,
                isMature = false,
                remainingMinutes = 0,
                isWateredRecently = false,
                effectiveContractStatus = ContractStatus.NONE,
                isUnlocked = isUnlocked
            )

        val soil = PlotSoilType.fromName(plot.soilType)
        val effectiveWeatherMult = if (soil == PlotSoilType.GREENHOUSE && weather == FarmWeather.RAINY) {
            1.0f
        } else {
            weather.growthMultiplier
        }
        val speedMult = effectiveWeatherMult * soil.growthBonus
        val elapsedRealSec = ((nowMs - plot.plantedAtMs).coerceAtLeast(0L) / 1000L).toDouble()
        val effectiveSec = elapsedRealSec * speedMult + plot.growthBonusSeconds.toDouble()
        val requiredSec = (crop.growDurationMinutes * 60L).coerceAtLeast(60L).toDouble()
        val progress = (effectiveSec / requiredSec).toFloat().coerceIn(0f, 1f)
        val isMature = progress >= 0.999f
        val stageIndex = when {
            isMature -> 3
            progress >= 0.62f -> 2
            progress >= 0.28f -> 1
            else -> 0
        }
        val remainingEffectiveSec = (requiredSec - effectiveSec).coerceAtLeast(0.0)
        val remainingMinutes = if (isMature) 0 else ceil(remainingEffectiveSec / (60.0 * speedMult)).toInt().coerceAtLeast(1)
        val baseStatus = ContractStatus.fromName(plot.contractStatus)
        val effectiveStatus = if (isMature && baseStatus == ContractStatus.ACTIVE) {
            ContractStatus.GOLDEN
        } else {
            baseStatus
        }
        val wateredRecently = plot.wateredAtMs > 0L && (nowMs - plot.wateredAtMs) <= WATER_RECENT_WINDOW_MS

        return PlotGrowthState(
            plot = plot,
            crop = crop,
            progress = progress,
            stageIndex = stageIndex,
            isMature = isMature,
            remainingMinutes = remainingMinutes,
            isWateredRecently = wateredRecently,
            effectiveContractStatus = effectiveStatus,
            isUnlocked = isUnlocked
        )
    }

    fun computeSellPrice(crop: CropDef, isGolden: Boolean, quantity: Int, weather: FarmWeather): Int {
        if (quantity <= 0) return 0
        val unitBase = crop.sellBaseCoins * (if (isGolden) crop.goldenMultiplier else 1.0f)
        val unitFinal = (unitBase * weather.sellMultiplier).roundToInt().coerceAtLeast(1)
        return unitFinal * quantity
    }

    fun resolveWeather(profile: FarmProfileEntity, nowMs: Long): FarmWeather {
        val current = FarmWeather.fromName(profile.weather)
        return if (profile.weatherUntilMs > 0L && nowMs > profile.weatherUntilMs) {
            FarmWeather.SUNNY
        } else {
            current
        }
    }
}

class FarmEngine(
    private val db: AutoLedgerDatabase,
    private val zoneId: ZoneId = ZoneId.systemDefault()
) : LedgerChangeListener {

    private val mutex = Mutex()
    private val profileDao = db.farmProfileDao()
    private val plotDao = db.farmPlotDao()
    private val inventoryDao = db.farmInventoryDao()
    private val rewardDao = db.farmRewardLedgerDao()
    private val savingDao = db.farmSavingRecordDao()
    private val txDao = db.transactionDao()

    fun observeProfile(): Flow<FarmProfileEntity?> = profileDao.observeProfile()
    fun observePlots(): Flow<List<FarmPlotEntity>> = plotDao.observeAll()
    fun observeInventory(): Flow<List<FarmInventoryEntity>> = inventoryDao.observeAll()
    fun observeSavingRecords(): Flow<List<FarmSavingRecordEntity>> = savingDao.observeRecent()
    fun observeRecentRewards(): Flow<List<FarmRewardLedgerEntity>> = rewardDao.observeRecent()

    suspend fun ensureReady(): FarmProfileEntity {
        AutoLedgerDatabase.ensureSeeded(db)
        return profileDao.getProfile() ?: FarmProfileEntity().also { profileDao.insertIgnore(it) }
    }

    suspend fun getTodayBudgetSnapshot(nowMs: Long = System.currentTimeMillis()): DailyBudgetSnapshot {
        val profile = ensureReady()
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        return computeDaySnapshot(today, profile)
    }

    suspend fun getYesterdayBudgetSnapshot(nowMs: Long = System.currentTimeMillis()): DailyBudgetSnapshot {
        val profile = ensureReady()
        val yesterday = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate().minusDays(1)
        return computeDaySnapshot(yesterday, profile)
    }

    private suspend fun computeDaySnapshot(day: LocalDate, profile: FarmProfileEntity): DailyBudgetSnapshot {
        val startMs = day.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val endMs = day.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        val txs = txDao.getInRange(startMs, endMs)
        val excluded = profile.excludedCategorySet()
        val eligibleSpent = txs
            .filter { it.type == TransactionType.EXPENSE.name && it.categoryName !in excluded }
            .sumOf { it.amountCents }
        return DailyBudgetSnapshot(
            dateKey = day.toString(),
            budgetCents = profile.dailyBudgetCents,
            eligibleSpentCents = eligibleSpent,
            txCount = txs.size
        )
    }

    // -------------------------------------------------------------------------
    // LedgerChangeListener hooks (auto + manual bookkeeping integration)
    // -------------------------------------------------------------------------

    override suspend fun onTransactionInserted(transaction: TransactionEntity) {
        handleTransactionInserted(transaction, System.currentTimeMillis())
    }

    override suspend fun onTransactionUpdated(previous: TransactionEntity?, updated: TransactionEntity) {
        handleTransactionUpdated(previous, updated, System.currentTimeMillis())
    }

    override suspend fun onTransactionDeleted(transaction: TransactionEntity) {
        handleTransactionDeleted(transaction)
    }

    suspend fun handleTransactionInserted(tx: TransactionEntity, nowMs: Long = System.currentTimeMillis()) {
        mutex.withLock {
            var profile = ensureReady()
            val txDate = Instant.ofEpochMilli(tx.timestamp).atZone(zoneId).toLocalDate()
            val dateKey = txDate.toString()
            val refKey = "tx:${tx.id}"

            db.withTransaction {
                if (rewardDao.findByRefKey(refKey) == null) {
                    val todayTxCount = rewardDao.countByDateAndKind(dateKey, "TX_RECORD")
                    var dewGain = 0
                    var coinGain = 0
                    val summaryParts = mutableListOf<String>()

                    if (todayTxCount < FarmGrowthRules.DAILY_DEW_TX_CAP) {
                        dewGain += 1
                        summaryParts += "记账 +1 晨露"
                    }
                    if (todayTxCount == 0) {
                        coinGain += 12
                        summaryParts += "每日首记 +12 丰收币"
                    }
                    if (tx.type == TransactionType.INCOME.name && tx.amountCents >= 100L) {
                        val incomeCount = rewardDao.countByDateAndKind(dateKey, "TX_INCOME")
                        if (incomeCount == 0) {
                            coinGain += 15
                            summaryParts += "收入入账触发彩虹 +15 币"
                            rewardDao.insertIgnore(
                                FarmRewardLedgerEntity(
                                    refKey = "inc:${tx.id}",
                                    dateKey = dateKey,
                                    kind = "TX_INCOME",
                                    coinsDelta = 15,
                                    summary = "收入入账触发丰收彩虹",
                                    createdAtMs = nowMs
                                )
                            )
                            profile = profile.copy(
                                weather = FarmWeather.RAINBOW.name,
                                weatherUntilMs = nowMs + 12 * 3_600_000L
                            )
                        }
                    }

                    if (dewGain > 0 || coinGain > 0) {
                        rewardDao.insertIgnore(
                            FarmRewardLedgerEntity(
                                refKey = refKey,
                                dateKey = dateKey,
                                kind = "TX_RECORD",
                                coinsDelta = coinGain,
                                dewDelta = dewGain,
                                summary = summaryParts.joinToString(" · "),
                                createdAtMs = nowMs
                            )
                        )
                        profile = profile.copy(
                            coins = profile.coins + coinGain,
                            dew = profile.dew + dewGain
                        )
                        profileDao.update(profile)
                    }
                }
            }

            // Saving Contract & Daily Overspend Weather checks for EXPENSE
            if (tx.type == TransactionType.EXPENSE.name) {
                val plots = plotDao.getAll()
                plots.forEach { plot ->
                    val crop = FarmCatalog.findCrop(plot.cropId) ?: return@forEach
                    if (plot.contractStatus == ContractStatus.ACTIVE.name &&
                        crop.isContract &&
                        tx.timestamp >= plot.plantedAtMs &&
                        crop.contractCategories.contains(tx.categoryName)
                    ) {
                        val newSpent = plot.contractSpentCents + tx.amountCents
                        val newStatus = if (newSpent > crop.contractLimitCents) {
                            ContractStatus.DOWNGRADED.name
                        } else {
                            plot.contractStatus
                        }
                        plotDao.upsert(
                            plot.copy(
                                contractSpentCents = newSpent,
                                contractStatus = newStatus
                            )
                        )
                    }
                }

                // If today's budget-eligible spending exceeds daily budget -> switch to gentle RAINY & free-water crops
                val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
                if (txDate == today) {
                    val snapshot = computeDaySnapshot(today, profile)
                    if (snapshot.isOverspent && profile.weather != FarmWeather.RAINBOW.name) {
                        profile = profile.copy(
                            weather = FarmWeather.RAINY.name,
                            weatherUntilMs = today.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
                        )
                        profileDao.update(profile)
                        plotDao.getAll().forEach { plot ->
                            if (plot.cropId != null) {
                                plotDao.upsert(plot.copy(wateredAtMs = nowMs))
                            }
                        }
                    }
                }
            }
        }
    }

    suspend fun handleTransactionUpdated(
        previous: TransactionEntity?,
        updated: TransactionEntity,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (previous == null || previous.categoryId == updated.categoryId) return
        mutex.withLock {
            val profile = ensureReady()
            val dateKey = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate().toString()
            val refKey = "catfix:${updated.id}"
            if (rewardDao.findByRefKey(refKey) != null) return
            if (rewardDao.countByDateAndKind(dateKey, "TX_CATEGORY_FIX") >= FarmGrowthRules.DAILY_CATFIX_CAP) return

            rewardDao.insertIgnore(
                FarmRewardLedgerEntity(
                    refKey = refKey,
                    dateKey = dateKey,
                    kind = "TX_CATEGORY_FIX",
                    dewDelta = 1,
                    summary = "纠正分类学习规则 +1 晨露",
                    createdAtMs = nowMs
                )
            )
            profileDao.update(profile.copy(dew = profile.dew + 1))
        }
    }

    suspend fun handleTransactionDeleted(tx: TransactionEntity) {
        mutex.withLock {
            val profile = ensureReady()
            db.withTransaction {
                val refKey = "tx:${tx.id}"
                val entry = rewardDao.findByRefKey(refKey)
                // Also remove any income rainbow reward marker so Undo/re-insert behaves cleanly
                rewardDao.deleteByRefKey("inc:${tx.id}")
                if (entry != null) {
                    rewardDao.deleteByRefKey(refKey)
                    profileDao.update(
                        profile.copy(
                            coins = (profile.coins - entry.coinsDelta).coerceAtLeast(0),
                            dew = (profile.dew - entry.dewDelta).coerceAtLeast(0)
                        )
                    )
                }

                // Reverse saving-contract spend so deleting duplicate expenses (or Undoing via AI Steward) stays accurate
                if (tx.type == TransactionType.EXPENSE.name) {
                    val plots = plotDao.getAll()
                    plots.forEach { plot ->
                        val crop = FarmCatalog.findCrop(plot.cropId) ?: return@forEach
                        val status = ContractStatus.fromName(plot.contractStatus)
                        if ((status == ContractStatus.ACTIVE || status == ContractStatus.DOWNGRADED) &&
                            crop.isContract &&
                            tx.timestamp >= plot.plantedAtMs &&
                            crop.contractCategories.contains(tx.categoryName)
                        ) {
                            val newSpent = (plot.contractSpentCents - tx.amountCents).coerceAtLeast(0L)
                            val newStatus = if (status == ContractStatus.DOWNGRADED && newSpent <= crop.contractLimitCents) {
                                ContractStatus.ACTIVE.name
                            } else {
                                plot.contractStatus
                            }
                            plotDao.upsert(
                                plot.copy(
                                    contractSpentCents = newSpent,
                                    contractStatus = newStatus
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Money-Saving Mechanics: Budget Surplus, Zero-Spend Check-In, Weeding Well
    // -------------------------------------------------------------------------

    suspend fun settleYesterdaySurplus(nowMs: Long = System.currentTimeMillis()): FarmActionResult {
        return mutex.withLock {
            val profile = ensureReady()
            val yesterday = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate().minusDays(1)
            val yKey = yesterday.toString()
            if (profile.lastSettledDate >= yKey) {
                return@withLock FarmActionResult(false, "昨日结余已结算过啦")
            }
            val snap = computeDaySnapshot(yesterday, profile)
            if (snap.txCount == 0) {
                return@withLock FarmActionResult(false, "昨日无记账记录，若确实未消费可使用「零消费打卡」")
            }
            if (snap.remainingCents <= 0L) {
                profileDao.update(profile.copy(lastSettledDate = yKey))
                return@withLock FarmActionResult(false, "昨日日常支出超出预算，今天继续守护农田吧")
            }

            val bonusCoins = FarmCatalog.computeSurplusCoins(snap.remainingCents)
            val refKey = "settle:$yKey"
            rewardDao.insertIgnore(
                FarmRewardLedgerEntity(
                    refKey = refKey,
                    dateKey = yKey,
                    kind = "BUDGET_SURPLUS",
                    coinsDelta = bonusCoins,
                    savedCentsDelta = snap.remainingCents,
                    summary = "昨日预算结余 ¥${MoneyFormat.centsToYuanString(snap.remainingCents)}",
                    createdAtMs = nowMs
                )
            )
            savingDao.insert(
                FarmSavingRecordEntity(
                    dateKey = yKey,
                    kind = "BUDGET_SURPLUS",
                    title = "昨日预算结余结算",
                    savedCents = snap.remainingCents,
                    coinsAwarded = bonusCoins,
                    createdAtMs = nowMs
                )
            )
            profileDao.update(
                profile.copy(
                    coins = profile.coins + bonusCoins,
                    savedTotalCents = profile.savedTotalCents + snap.remainingCents,
                    weather = FarmWeather.SUNNY.name,
                    weatherUntilMs = nowMs + 24 * 3_600_000L,
                    lastSettledDate = yKey,
                    streakDays = profile.streakDays + 1
                )
            )
            FarmActionResult(
                success = true,
                message = "昨日省下 ¥${MoneyFormat.centsToYuanString(snap.remainingCents)}，获 +$bonusCoins 丰收币，心愿树同步成长！",
                coinsDelta = bonusCoins
            )
        }
    }

    suspend fun claimZeroSpendCheckIn(nowMs: Long = System.currentTimeMillis()): FarmActionResult {
        return mutex.withLock {
            val profile = ensureReady()
            val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
            val todayKey = today.toString()
            if (profile.lastZeroSpendDate == todayKey) {
                return@withLock FarmActionResult(false, "今日已完成过零消费打卡")
            }
            val snap = computeDaySnapshot(today, profile)
            if (snap.eligibleSpentCents > 0L) {
                return@withLock FarmActionResult(false, "今日已有日常支出记录，无法进行零消费打卡")
            }
            val savedCents = profile.dailyBudgetCents
            val bonusCoins = FarmCatalog.computeSurplusCoins(savedCents)
            rewardDao.insertIgnore(
                FarmRewardLedgerEntity(
                    refKey = "zero:$todayKey",
                    dateKey = todayKey,
                    kind = "ZERO_SPEND",
                    coinsDelta = bonusCoins,
                    dewDelta = 1,
                    savedCentsDelta = savedCents,
                    summary = "今日零消费打卡",
                    createdAtMs = nowMs
                )
            )
            savingDao.insert(
                FarmSavingRecordEntity(
                    dateKey = todayKey,
                    kind = "ZERO_SPEND",
                    title = "今日零消费自律打卡",
                    savedCents = savedCents,
                    coinsAwarded = bonusCoins,
                    createdAtMs = nowMs
                )
            )
            profileDao.update(
                profile.copy(
                    coins = profile.coins + bonusCoins,
                    dew = profile.dew + 1,
                    savedTotalCents = profile.savedTotalCents + savedCents,
                    weather = FarmWeather.SUNNY.name,
                    weatherUntilMs = nowMs + 24 * 3_600_000L,
                    lastZeroSpendDate = todayKey,
                    streakDays = profile.streakDays + 1
                )
            )
            FarmActionResult(
                success = true,
                message = "零消费打卡成功！省下 ¥${MoneyFormat.centsToYuanString(savedCents)}，获 +$bonusCoins 丰收币与 +1 晨露",
                coinsDelta = bonusCoins,
                dewDelta = 1
            )
        }
    }

    suspend fun recordWeedingSave(
        title: String,
        savedCents: Long,
        nowMs: Long = System.currentTimeMillis()
    ): FarmActionResult {
        val cleanTitle = title.trim().ifEmpty { "忍住冲动消费" }
        if (savedCents <= 0L) return FarmActionResult(false, "请输入大于 0 的省钱金额")
        val clampedSaved = savedCents.coerceAtMost(500_000L) // cap single entry at ¥5000

        return mutex.withLock {
            val profile = ensureReady()
            val todayKey = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate().toString()
            val countToday = savingDao.countByDateAndKind(todayKey, "WEED")
            if (countToday >= FarmGrowthRules.DAILY_WEED_CAP) {
                return@withLock FarmActionResult(false, "今日拔草营养液已达上限（每日 ${FarmGrowthRules.DAILY_WEED_CAP} 次），明天继续加油！")
            }

            val bonusCoins = 15
            savingDao.insert(
                FarmSavingRecordEntity(
                    dateKey = todayKey,
                    kind = "WEED",
                    title = cleanTitle,
                    savedCents = clampedSaved,
                    coinsAwarded = bonusCoins,
                    createdAtMs = nowMs
                )
            )
            profileDao.update(
                profile.copy(
                    coins = profile.coins + bonusCoins,
                    savedTotalCents = profile.savedTotalCents + clampedSaved
                )
            )
            // Pour Weeding Nutrient onto ALL growing plots (+60 min boost!)
            var boostedCount = 0
            plotDao.getAll().forEach { plot ->
                if (plot.cropId != null) {
                    plotDao.upsert(plot.copy(growthBonusSeconds = plot.growthBonusSeconds + FarmGrowthRules.WEED_NUTRIENT_SECONDS))
                    boostedCount++
                }
            }
            val boostHint = if (boostedCount > 0) "，全田 $boostedCount 块作物加速 1 小时" else ""
            FarmActionResult(
                success = true,
                message = "拔草成功！省下 ¥${MoneyFormat.centsToYuanString(clampedSaved)}，获 +$bonusCoins 丰收币$boostHint",
                coinsDelta = bonusCoins
            )
        }
    }

    // -------------------------------------------------------------------------
    // Core Farming Actions: Plant, Water, Harvest, Sell, Upgrade, Settings
    // -------------------------------------------------------------------------

    suspend fun plantCrop(
        plotIndex: Int,
        cropId: String,
        nowMs: Long = System.currentTimeMillis()
    ): FarmActionResult {
        val crop = FarmCatalog.findCrop(cropId) ?: return FarmActionResult(false, "未找到该种子")
        return mutex.withLock {
            val profile = ensureReady()
            val plot = plotDao.getByIndex(plotIndex) ?: return@withLock FarmActionResult(false, "地块不存在")
            if (!FarmGrowthRules.isPlotUnlocked(plotIndex, profile.unlockedPlots)) {
                return@withLock FarmActionResult(false, "该地块尚未开垦，后续玩法解锁")
            }
            if (plot.cropId != null) return@withLock FarmActionResult(false, "该地块已种植作物")
            if (profile.coins < crop.seedCostCoins) {
                return@withLock FarmActionResult(false, "丰收币不足（需要 ${crop.seedCostCoins} 币）")
            }

            val weather = FarmGrowthRules.resolveWeather(profile, nowMs)
            profileDao.update(profile.copy(coins = profile.coins - crop.seedCostCoins))
            plotDao.upsert(
                plot.copy(
                    cropId = crop.id,
                    plantedAtMs = nowMs,
                    growthBonusSeconds = 0L,
                    wateredAtMs = if (weather == FarmWeather.RAINY) nowMs else 0L,
                    contractStatus = if (crop.isContract) ContractStatus.ACTIVE.name else ContractStatus.NONE.name,
                    contractSpentCents = 0L
                )
            )
            val tagMsg = if (crop.isContract) "（省钱契约已生效！）" else ""
            FarmActionResult(
                success = true,
                message = "已种下「${crop.name}」$tagMsg",
                coinsDelta = -crop.seedCostCoins
            )
        }
    }

    suspend fun waterPlot(plotIndex: Int, nowMs: Long = System.currentTimeMillis()): FarmActionResult {
        return mutex.withLock {
            val profile = ensureReady()
            val plot = plotDao.getByIndex(plotIndex) ?: return@withLock FarmActionResult(false, "地块不存在")
            if (!FarmGrowthRules.isPlotUnlocked(plotIndex, profile.unlockedPlots)) {
                return@withLock FarmActionResult(false, "该地块尚未开垦，后续玩法解锁")
            }
            if (plot.cropId == null) return@withLock FarmActionResult(false, "空地无需浇水")
            val weather = FarmGrowthRules.resolveWeather(profile, nowMs)
            val state = FarmGrowthRules.evaluatePlot(plot, weather, nowMs)
            if (state.isMature) return@withLock FarmActionResult(false, "作物已成熟，点击即可收获！")
            if (profile.dew <= 0) return@withLock FarmActionResult(false, "晨露不足，记一笔账即可获取晨露")

            profileDao.update(profile.copy(dew = profile.dew - 1))
            plotDao.upsert(
                plot.copy(
                    growthBonusSeconds = plot.growthBonusSeconds + FarmGrowthRules.WATER_BOOST_SECONDS,
                    wateredAtMs = nowMs
                )
            )
            FarmActionResult(
                success = true,
                message = "浇水成功！「${state.crop?.name}」加速 1.5 小时",
                dewDelta = -1
            )
        }
    }

    suspend fun waterAllGrowing(nowMs: Long = System.currentTimeMillis()): FarmActionResult {
        return mutex.withLock {
            var profile = ensureReady()
            if (profile.dew <= 0) return@withLock FarmActionResult(false, "晨露不足，去记一笔账获取吧")
            val weather = FarmGrowthRules.resolveWeather(profile, nowMs)
            val plots = plotDao.getAll()
            var count = 0
            for (plot in plots) {
                if (profile.dew <= 0) break
                if (plot.cropId == null) continue
                val eval = FarmGrowthRules.evaluatePlot(plot, weather, nowMs)
                if (!eval.isMature) {
                    profile = profile.copy(dew = profile.dew - 1)
                    plotDao.upsert(
                        plot.copy(
                            growthBonusSeconds = plot.growthBonusSeconds + FarmGrowthRules.WATER_BOOST_SECONDS,
                            wateredAtMs = nowMs
                        )
                    )
                    count++
                }
            }
            if (count == 0) return@withLock FarmActionResult(false, "当前没有需要浇水的生长中作物")
            profileDao.update(profile)
            FarmActionResult(
                success = true,
                message = "已消耗 $count 滴晨露一键浇灌 $count 块农田！",
                dewDelta = -count
            )
        }
    }

    suspend fun harvestPlot(plotIndex: Int, nowMs: Long = System.currentTimeMillis()): FarmActionResult {
        return mutex.withLock {
            val profile = ensureReady()
            val plot = plotDao.getByIndex(plotIndex) ?: return@withLock FarmActionResult(false, "地块不存在")
            val weather = FarmGrowthRules.resolveWeather(profile, nowMs)
            val eval = FarmGrowthRules.evaluatePlot(plot, weather, nowMs)
            val crop = eval.crop ?: return@withLock FarmActionResult(false, "该地块没有作物")
            if (!eval.isMature) {
                return@withLock FarmActionResult(false, "「${crop.name}」还需约 ${eval.remainingMinutes} 分钟成熟")
            }

            val isGolden = eval.effectiveContractStatus == ContractStatus.GOLDEN ||
                PlotSoilType.fromName(plot.soilType) != PlotSoilType.NORMAL
            val existingInv = inventoryDao.find(crop.id, isGolden)
            inventoryDao.upsert(
                FarmInventoryEntity(
                    id = existingInv?.id ?: 0L,
                    cropId = crop.id,
                    isGolden = isGolden,
                    quantity = (existingInv?.quantity ?: 0) + 1,
                    totalHarvested = (existingInv?.totalHarvested ?: 0) + 1
                )
            )
            plotDao.upsert(
                plot.copy(
                    cropId = null,
                    plantedAtMs = 0L,
                    growthBonusSeconds = 0L,
                    wateredAtMs = 0L,
                    contractStatus = ContractStatus.NONE.name,
                    contractSpentCents = 0L
                )
            )
            profileDao.update(profile.copy(totalHarvestCount = profile.totalHarvestCount + 1))

            val prefix = if (isGolden) "金品·" else ""
            FarmActionResult(
                success = true,
                message = "收获「$prefix${crop.name}」已存入丰收粮仓！"
            )
        }
    }

    suspend fun harvestAllMature(nowMs: Long = System.currentTimeMillis()): FarmActionResult {
        return mutex.withLock {
            val profile = ensureReady()
            val weather = FarmGrowthRules.resolveWeather(profile, nowMs)
            val plots = plotDao.getAll()
            var harvested = 0
            var goldenCount = 0
            for (plot in plots) {
                val eval = FarmGrowthRules.evaluatePlot(plot, weather, nowMs)
                val crop = eval.crop ?: continue
                if (!eval.isMature) continue
                val isGolden = eval.effectiveContractStatus == ContractStatus.GOLDEN ||
                    PlotSoilType.fromName(plot.soilType) != PlotSoilType.NORMAL
                if (isGolden) goldenCount++
                val existingInv = inventoryDao.find(crop.id, isGolden)
                inventoryDao.upsert(
                    FarmInventoryEntity(
                        id = existingInv?.id ?: 0L,
                        cropId = crop.id,
                        isGolden = isGolden,
                        quantity = (existingInv?.quantity ?: 0) + 1,
                        totalHarvested = (existingInv?.totalHarvested ?: 0) + 1
                    )
                )
                plotDao.upsert(
                    plot.copy(
                        cropId = null,
                        plantedAtMs = 0L,
                        growthBonusSeconds = 0L,
                        wateredAtMs = 0L,
                        contractStatus = ContractStatus.NONE.name,
                        contractSpentCents = 0L
                    )
                )
                harvested++
            }
            if (harvested == 0) return@withLock FarmActionResult(false, "暂无已成熟的作物")
            profileDao.update(profile.copy(totalHarvestCount = profile.totalHarvestCount + harvested))
            val goldenNote = if (goldenCount > 0) "（含 $goldenCount 份金品！）" else ""
            FarmActionResult(success = true, message = "一键收获 $harvested 份作物$goldenNote，已存入丰收粮仓")
        }
    }

    suspend fun sellAllInventory(nowMs: Long = System.currentTimeMillis()): FarmActionResult {
        return mutex.withLock {
            val profile = ensureReady()
            val items = inventoryDao.getNonEmpty()
            if (items.isEmpty()) return@withLock FarmActionResult(false, "粮仓暂无可售作物")
            val weather = FarmGrowthRules.resolveWeather(profile, nowMs)
            var totalCoins = 0
            var totalCount = 0
            items.forEach { item ->
                val crop = FarmCatalog.findCrop(item.cropId) ?: return@forEach
                totalCoins += FarmGrowthRules.computeSellPrice(crop, item.isGolden, item.quantity, weather)
                totalCount += item.quantity
            }
            inventoryDao.clearQuantities()
            profileDao.update(profile.copy(coins = profile.coins + totalCoins))
            val rainbowTag = if (weather == FarmWeather.RAINBOW) "（含彩虹 +30% 加成）" else ""
            FarmActionResult(
                success = true,
                message = "售出 $totalCount 份作物，进账 +$totalCoins 丰收币$rainbowTag！",
                coinsDelta = totalCoins
            )
        }
    }

    suspend fun upgradePlotSoil(plotIndex: Int): FarmActionResult {
        return mutex.withLock {
            val profile = ensureReady()
            val plot = plotDao.getByIndex(plotIndex) ?: return@withLock FarmActionResult(false, "地块不存在")
            if (!FarmGrowthRules.isPlotUnlocked(plotIndex, profile.unlockedPlots)) {
                return@withLock FarmActionResult(false, "该地块尚未开垦，后续玩法解锁")
            }
            val currentSoil = PlotSoilType.fromName(plot.soilType)
            val (nextSoil, cost) = when (currentSoil) {
                PlotSoilType.NORMAL -> PlotSoilType.FERTILE to FarmGrowthRules.FERTILE_UPGRADE_COST
                PlotSoilType.FERTILE -> PlotSoilType.GREENHOUSE to FarmGrowthRules.GREENHOUSE_UPGRADE_COST
                PlotSoilType.GREENHOUSE -> return@withLock FarmActionResult(false, "该地块已建成最高级毛玻璃温室！")
            }
            if (profile.coins < cost) {
                return@withLock FarmActionResult(false, "丰收币不足（升级${nextSoil.label}需要 $cost 币）")
            }
            profileDao.update(profile.copy(coins = profile.coins - cost))
            plotDao.upsert(plot.copy(soilType = nextSoil.name))
            FarmActionResult(
                success = true,
                message = "${plotIndex + 1} 号地已升级为「${nextSoil.label}」！",
                coinsDelta = -cost
            )
        }
    }

    suspend fun updateBudgetAndWish(
        dailyBudgetCents: Long,
        excludedCategories: Set<String>,
        wishTitle: String,
        wishGoalCents: Long
    ): FarmActionResult {
        return mutex.withLock {
            val profile = ensureReady()
            val safeBudget = dailyBudgetCents.coerceIn(500L, 1_000_000L)
            val safeGoal = wishGoalCents.coerceIn(1_000L, 100_000_000L)
            val cleanTitle = wishTitle.trim().ifEmpty { "攒一笔心愿基金" }
            profileDao.update(
                profile.copy(
                    dailyBudgetCents = safeBudget,
                    excludedCategoriesCsv = excludedCategories.joinToString(","),
                    wishTitle = cleanTitle,
                    wishGoalCents = safeGoal
                )
            )
            FarmActionResult(success = true, message = "已更新日常预算与心愿目标")
        }
    }
}
