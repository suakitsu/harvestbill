package com.pocket.autoledger.farm

import com.pocket.autoledger.farm.data.FarmPlotEntity
import com.pocket.autoledger.farm.data.FarmProfileEntity
import com.pocket.autoledger.farm.engine.FarmGrowthRules
import com.pocket.autoledger.farm.model.ContractStatus
import com.pocket.autoledger.farm.model.FarmCatalog
import com.pocket.autoledger.farm.model.FarmWeather
import com.pocket.autoledger.farm.model.PlotSoilType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FarmGrowthAndEconomyTest {

    @Test
    fun surplusCoinCurve_isSubLinearAndCapped() {
        assertEquals(0, FarmCatalog.computeSurplusCoins(0L))
        assertEquals(0, FarmCatalog.computeSurplusCoins(-500L))

        val saved10Yuan = FarmCatalog.computeSurplusCoins(1_000L)
        val saved50Yuan = FarmCatalog.computeSurplusCoins(5_000L)
        val savedHuge = FarmCatalog.computeSurplusCoins(500_000L) // ¥5000 inflated budget attempt

        assertTrue("Expected ¥10 surplus to reward > 15 coins, got $saved10Yuan", saved10Yuan in 20..35)
        assertTrue("Expected ¥50 surplus to reward more than ¥10", saved50Yuan > saved10Yuan)
        assertTrue("Expected sub-linear scaling (¥50 < 5x ¥10)", saved50Yuan < saved10Yuan * 3)
        val saved200Yuan = FarmCatalog.computeSurplusCoins(20_000L)
        assertTrue("Expected anti-cheat cap <= 85 coins, got $savedHuge", savedHuge in 75..85)
        assertEquals("Expected surplus coins to saturate at ¥200 cap", saved200Yuan, savedHuge)
    }

    @Test
    fun wishTreeStage_progressesThroughFiveMilestones() {
        assertEquals(0, FarmCatalog.wishTreeStage(0L, 300_000L))
        assertEquals(1, FarmCatalog.wishTreeStage(60_000L, 300_000L))
        assertEquals(2, FarmCatalog.wishTreeStage(135_000L, 300_000L))
        assertEquals(3, FarmCatalog.wishTreeStage(210_000L, 300_000L))
        assertEquals(4, FarmCatalog.wishTreeStage(290_000L, 300_000L))
        assertEquals(4, FarmCatalog.wishTreeStage(400_000L, 300_000L))
    }

    @Test
    fun evaluatePlot_sunnyAndGreenhouseAndWaterBoostWorkCorrectly() {
        val t0 = 1_700_000_000_000L
        // Carrot takes 180 minutes (3 hours)
        val normalPlot = FarmPlotEntity(
            plotIndex = 0,
            cropId = "carrot",
            plantedAtMs = t0,
            soilType = PlotSoilType.NORMAL.name
        )

        // After 1.5h in SUNNY (+20% => 1.8h effective / 3h = 60%)
        val sunnyMid = FarmGrowthRules.evaluatePlot(normalPlot, FarmWeather.SUNNY, t0 + 90 * 60_000L)
        assertEquals(0.60f, sunnyMid.progress, 0.01f)
        assertFalse(sunnyMid.isMature)
        assertEquals(1, sunnyMid.stageIndex)

        // Adding 1 watering boost (+90m = 1.5h) pushes effective time past 3h -> mature!
        val wateredPlot = normalPlot.copy(
            growthBonusSeconds = FarmGrowthRules.WATER_BOOST_SECONDS,
            wateredAtMs = t0 + 90 * 60_000L
        )
        val wateredEval = FarmGrowthRules.evaluatePlot(wateredPlot, FarmWeather.SUNNY, t0 + 90 * 60_000L)
        assertTrue(wateredEval.isMature)
        assertEquals(3, wateredEval.stageIndex)
        assertTrue(wateredEval.isWateredRecently)

        // Greenhouse is immune to RAINY weather slowdown (stays >= 1.25x instead of 0.95 * 1.25)
        val glassPlot = normalPlot.copy(soilType = PlotSoilType.GREENHOUSE.name)
        val rainGlass = FarmGrowthRules.evaluatePlot(glassPlot, FarmWeather.RAINY, t0 + 60 * 60_000L)
        val rainNormal = FarmGrowthRules.evaluatePlot(normalPlot, FarmWeather.RAINY, t0 + 60 * 60_000L)
        assertTrue(rainGlass.progress > rainNormal.progress)
        // 60m * 1.0 * 1.25 / 180m = 0.4167
        assertEquals(0.4167f, rainGlass.progress, 0.01f)
    }

    @Test
    fun evaluatePlot_activeContractTurnsGoldenOnMaturity_downgradedStaysDowngraded() {
        val t0 = 1_700_000_000_000L
        val activeStrawberry = FarmPlotEntity(
            plotIndex = 1,
            cropId = "strawberry", // 360 min
            plantedAtMs = t0,
            contractStatus = ContractStatus.ACTIVE.name
        )
        val matureActive = FarmGrowthRules.evaluatePlot(activeStrawberry, FarmWeather.SUNNY, t0 + 400 * 60_000L)
        assertTrue(matureActive.isMature)
        assertEquals(ContractStatus.GOLDEN, matureActive.effectiveContractStatus)

        val brokenStrawberry = activeStrawberry.copy(contractStatus = ContractStatus.DOWNGRADED.name)
        val matureBroken = FarmGrowthRules.evaluatePlot(brokenStrawberry, FarmWeather.SUNNY, t0 + 400 * 60_000L)
        assertTrue(matureBroken.isMature)
        assertEquals(ContractStatus.DOWNGRADED, matureBroken.effectiveContractStatus)
    }

    @Test
    fun sellPrice_appliesGoldenAndRainbowMultipliers() {
        val strawberry = FarmCatalog.findCrop("strawberry")!! // sellBase=56, golden=2.4x
        val normalSunny = FarmGrowthRules.computeSellPrice(strawberry, isGolden = false, quantity = 1, weather = FarmWeather.SUNNY)
        val goldenSunny = FarmGrowthRules.computeSellPrice(strawberry, isGolden = true, quantity = 1, weather = FarmWeather.SUNNY)
        val goldenRainbow = FarmGrowthRules.computeSellPrice(strawberry, isGolden = true, quantity = 1, weather = FarmWeather.RAINBOW)

        assertEquals(56, normalSunny)
        assertTrue(goldenSunny > normalSunny * 2)
        assertTrue(goldenRainbow > goldenSunny)
    }

    @Test
    fun weatherResolution_resetsToSunnyAfterExpiry() {
        val now = 2_000_000_000L
        val activeRainbow = FarmProfileEntity(weather = FarmWeather.RAINBOW.name, weatherUntilMs = now + 60_000L)
        val expiredRainbow = FarmProfileEntity(weather = FarmWeather.RAINBOW.name, weatherUntilMs = now - 1_000L)

        assertEquals(FarmWeather.RAINBOW, FarmGrowthRules.resolveWeather(activeRainbow, now))
        assertEquals(FarmWeather.SUNNY, FarmGrowthRules.resolveWeather(expiredRainbow, now))
    }

    @Test
    fun profileExcludedCategories_parsesCleanly() {
        val profile = FarmProfileEntity(excludedCategoriesCsv = " 居家水电 , 医疗健康, , 教育学习 ")
        assertEquals(setOf("居家水电", "医疗健康", "教育学习"), profile.excludedCategorySet())
    }

    @Test
    fun farmGrid5x5_defaultUnlocksCenter2x2Only() {
        assertEquals(25, FarmGrowthRules.UNLOCK_ORDER.size)
        assertEquals((0 until 25).toSet(), FarmGrowthRules.UNLOCK_ORDER.toSet())

        val defaultUnlocked = (0 until 25).filter { FarmGrowthRules.isPlotUnlocked(it, FarmGrowthRules.DEFAULT_UNLOCKED_PLOTS) }
        assertEquals(listOf(6, 7, 11, 12), defaultUnlocked)
        assertEquals(4, defaultUnlocked.size)

        val fullUnlocked = (0 until 25).filter { FarmGrowthRules.isPlotUnlocked(it, 25) }
        assertEquals(25, fullUnlocked.size)
    }

    @Test
    fun farmPathfinder_neverCrossesFenceOrRiverWater() {
        // 1. Inside 5x5 garden (7,7) -> Farmhouse front door (3,2): must exit via fence gate, zero fence tiles!
        val toHouse = com.pocket.autoledger.farm.ui.FarmPathfinder.findPath(7f, 7f, 3, 2)
        assertTrue(toHouse.isNotEmpty())
        assertTrue(toHouse.none { (c, r) -> com.pocket.autoledger.farm.ui.FarmPathfinder.isFenceBlocked(c.toInt(), r.toInt()) })
        assertTrue(toHouse.none { (c, r) -> com.pocket.autoledger.farm.ui.FarmPathfinder.isRiverBlocked(c.toInt(), r.toInt()) })

        // 2. Inside 5x5 garden (7,7) -> South-West Market Stall (4,14): must cross south gate (7,10) AND wooden bridge (7,12)!
        val toMarket = com.pocket.autoledger.farm.ui.FarmPathfinder.findPath(7f, 7f, 4, 14)
        assertTrue(toMarket.isNotEmpty())
        assertTrue(toMarket.any { (c, r) -> c.toInt() == 7 && r.toInt() == 10 })
        assertTrue(toMarket.any { (c, r) -> c.toInt() == 7 && r.toInt() == 12 })
        assertTrue(toMarket.none { (c, r) -> com.pocket.autoledger.farm.ui.FarmPathfinder.isFenceBlocked(c.toInt(), r.toInt()) })
        assertTrue(toMarket.none { (c, r) -> com.pocket.autoledger.farm.ui.FarmPathfinder.isRiverBlocked(c.toInt(), r.toInt()) })
    }
}
