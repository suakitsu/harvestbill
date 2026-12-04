package com.pocket.autoledger.farm.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.MonetizationOn
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.farm.engine.PlotGrowthState
import com.pocket.autoledger.farm.model.FarmBuildingType
import com.pocket.autoledger.farm.model.FarmCatalog
import com.pocket.autoledger.ui.theme.ExpenseRed
import com.pocket.autoledger.ui.theme.GlassAccent
import com.pocket.autoledger.ui.theme.GlassCardBorder
import com.pocket.autoledger.ui.theme.GlassPrimary
import com.pocket.autoledger.ui.theme.IncomeGreen
import com.pocket.autoledger.ui.theme.InkPrimary
import com.pocket.autoledger.ui.theme.InkSecondary
import kotlinx.coroutines.delay
import java.time.LocalTime

@Composable
fun FarmScreen(
    farmViewModel: FarmViewModel,
    onBackToLedger: () -> Unit
) {
    val state by farmViewModel.uiState.collectAsState()
    val feedback by farmViewModel.feedback.collectAsState()
    val atlas = rememberFarmAssetAtlas()

    var camera by remember { mutableStateOf(EstateCameraState()) }
    var activeBuilding by remember { mutableStateOf<FarmBuildingType?>(null) }
    var marketTargetPlot by remember { mutableStateOf<Int?>(null) }
    var inspectingPlotIndex by remember { mutableStateOf<Int?>(null) }
    var isNightOverride by remember {
        val hour = LocalTime.now().hour
        mutableStateOf(hour >= 20 || hour < 6)
    }

    LaunchedEffect(Unit) {
        farmViewModel.refreshBudgets()
    }

    LaunchedEffect(feedback) {
        if (!feedback.isNullOrBlank()) {
            delay(2800L)
            farmViewModel.consumeFeedback()
        }
    }

    val hudBg = if (isNightOverride) Color(0xB80F172A) else Color(0xDCFFFFFF)
    val hudBorder = if (isNightOverride) Color(0x4494A3B8) else GlassCardBorder
    val hudInk = if (isNightOverride) Color(0xFFF8FAFC) else InkPrimary
    val hudSub = if (isNightOverride) Color(0xFFCBD5E1) else InkSecondary

    Box(modifier = Modifier.fillMaxSize()) {
        // Full-bleed 2.5D Isometric Estate Map
        FarmEstateCanvas(
            state = state,
            atlas = atlas,
            camera = camera,
            onCameraChange = { camera = it },
            onPlotTapped = { plotState ->
                when {
                    plotState.crop == null -> {
                        marketTargetPlot = plotState.plot.plotIndex
                        activeBuilding = FarmBuildingType.MARKET
                    }
                    plotState.isMature -> {
                        farmViewModel.harvestPlot(plotState.plot.plotIndex)
                    }
                    else -> {
                        inspectingPlotIndex = plotState.plot.plotIndex
                    }
                }
            },
            onBuildingTapped = { building ->
                if (building == FarmBuildingType.MARKET) marketTargetPlot = null
                activeBuilding = building
            },
            isNightMode = isNightOverride,
            modifier = Modifier.fillMaxSize()
        )

        // Top Frosted HUD Overlay
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Back to Ledger Capsule
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = hudBg,
                    border = BorderStroke(1.dp, hudBorder),
                    shadowElevation = 6.dp,
                    modifier = Modifier.clickable(onClick = onBackToLedger)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回账单",
                            tint = hudInk,
                            modifier = Modifier.size(16.dp)
                        )
                        Text("返回账单", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = hudInk)
                    }
                }

                // Coins + Dew + Day/Night Toggle Capsule
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = hudBg,
                        border = BorderStroke(1.dp, hudBorder),
                        shadowElevation = 6.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Rounded.MonetizationOn, contentDescription = null, tint = Color(0xFFF59E0B), modifier = Modifier.size(16.dp))
                                Text("${state.profile.coins}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = hudInk)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                Icon(Icons.Rounded.WaterDrop, contentDescription = null, tint = Color(0xFF0EA5E9), modifier = Modifier.size(15.dp))
                                Text("${state.profile.dew}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = hudInk)
                            }
                        }
                    }

                    Surface(
                        shape = CircleShape,
                        color = hudBg,
                        border = BorderStroke(1.dp, hudBorder),
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .size(34.dp)
                            .clickable { isNightOverride = !isNightOverride }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                if (isNightOverride) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                contentDescription = "切换昼夜",
                                tint = if (isNightOverride) Color(0xFFFDE047) else GlassPrimary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }

            // Compact Daily Budget & Weather Status Strip (Tap opens Farmhouse!)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = hudBg,
                border = BorderStroke(1.dp, hudBorder),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { activeBuilding = FarmBuildingType.FARMHOUSE }
            ) {
                Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${state.weather.label} · ${state.weather.bonusLabel}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isNightOverride) Color(0xFF6EE7B7) else Color(0xFF047857)
                        )
                        val today = state.todayBudget
                        Text(
                            text = if (today.isOverspent) {
                                "今日超支 ¥${MoneyFormat.centsToYuanString(-today.remainingCents)}"
                            } else {
                                "今日预算余 ¥${MoneyFormat.centsToYuanString(today.remainingCents)}"
                            },
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (today.isOverspent) ExpenseRed else hudInk
                        )
                    }
                    val spentRatio = if (state.todayBudget.budgetCents > 0L) {
                        (state.todayBudget.eligibleSpentCents.toFloat() / state.todayBudget.budgetCents.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    LinearProgressIndicator(
                        progress = { spentRatio },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = if (state.todayBudget.isOverspent) ExpenseRed else IncomeGreen,
                        trackColor = if (isNightOverride) Color(0x33FFFFFF) else Color(0xFFE2E8F0)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "单指拖拽漫游 · 双指缩放 · 点地图建筑交互",
                            fontSize = 10.sp,
                            color = hudSub
                        )
                        Text(
                            text = "累计省 ¥${MoneyFormat.centsToYuanString(state.profile.savedTotalCents)}",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isNightOverride) Color(0xFF93C5FD) else GlassPrimary
                        )
                    }
                }
            }
        }

        // Floating Feedback Banner above bottom dock
        AnimatedVisibility(
            visible = !feedback.isNullOrBlank(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 86.dp, start = 20.dp, end = 20.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xEB0F172A),
                shadowElevation = 8.dp
            ) {
                Text(
                    text = feedback.orEmpty(),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                )
            }
        }

        // Bottom Frosted Quick Action Dock
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = hudBg,
            border = BorderStroke(1.dp, hudBorder),
            shadowElevation = 10.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Quick Water All
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Brush.linearGradient(listOf(GlassAccent, GlassPrimary)))
                        .clickable { farmViewModel.waterAll() }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.WaterDrop, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Text("一键浇水", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }

                // Quick Harvest All
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF34D399), IncomeGreen)))
                        .clickable { farmViewModel.harvestAll() }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.Eco, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Text(
                            if (state.matureCount > 0) "收获(${state.matureCount})" else "一键收获",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }

                // Quick Weeding shortcut
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (isNightOverride) Color(0x33FFFFFF) else Color(0xFFECFDF5),
                    modifier = Modifier
                        .weight(0.9f)
                        .clickable { activeBuilding = FarmBuildingType.WEED_WELL }
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Rounded.Spa, contentDescription = null, tint = IncomeGreen, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("拔草省钱", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (isNightOverride) Color(0xFF6EE7B7) else Color(0xFF047857))
                    }
                }

                // Reset Camera Center
                Surface(
                    shape = CircleShape,
                    color = if (isNightOverride) Color(0x28FFFFFF) else Color(0xFFF1F5F9),
                    modifier = Modifier
                        .size(38.dp)
                        .clickable { camera = EstateCameraState() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.CenterFocusStrong, contentDescription = "居中视角", tint = hudInk, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }

    // Active Building Bottom Sheets
    when (activeBuilding) {
        FarmBuildingType.FARMHOUSE -> FarmhouseSheet(
            state = state,
            onSettleYesterday = { farmViewModel.settleYesterday() },
            onClaimZeroSpend = { farmViewModel.claimZeroSpend() },
            onSaveBudget = { budgetYuan, excluded, wishTitle, wishGoal ->
                farmViewModel.updateBudgetAndWish(budgetYuan, excluded, wishTitle, wishGoal)
            },
            onDismiss = { activeBuilding = null }
        )
        FarmBuildingType.MARKET -> MarketSeedSheet(
            state = state,
            targetPlotIndex = marketTargetPlot,
            cropsBitmap = atlas.crops,
            onPlant = { plotIdx, cropId -> farmViewModel.plantCrop(plotIdx, cropId) },
            onDismiss = {
                activeBuilding = null
                marketTargetPlot = null
            }
        )
        FarmBuildingType.BARN -> BarnInventorySheet(
            state = state,
            cropsBitmap = atlas.crops,
            onSellAll = { farmViewModel.sellAllInventory() },
            onDismiss = { activeBuilding = null }
        )
        FarmBuildingType.WISH_TREE -> WishTreeSheet(
            state = state,
            treesBitmap = atlas.trees,
            onSaveWish = { budgetYuan, excluded, wishTitle, wishGoal ->
                farmViewModel.updateBudgetAndWish(budgetYuan, excluded, wishTitle, wishGoal)
            },
            onDismiss = { activeBuilding = null }
        )
        FarmBuildingType.WEED_WELL -> WeedingWellSheet(
            onRecordWeeding = { title, yuan -> farmViewModel.recordWeeding(title, yuan) },
            onDismiss = { activeBuilding = null }
        )
        null -> Unit
    }

    val inspectedPlot = inspectingPlotIndex?.let { idx ->
        state.plots.firstOrNull { it.plot.plotIndex == idx }
    }
    if (inspectedPlot != null && inspectedPlot.crop != null) {
        PlotDetailSheet(
            plotState = inspectedPlot,
            coins = state.profile.coins,
            dew = state.profile.dew,
            cropsBitmap = atlas.crops,
            onWater = { farmViewModel.waterPlot(inspectedPlot.plot.plotIndex) },
            onHarvest = { farmViewModel.harvestPlot(inspectedPlot.plot.plotIndex) },
            onUpgradeSoil = { farmViewModel.upgradePlotSoil(inspectedPlot.plot.plotIndex) },
            onDismiss = { inspectingPlotIndex = null }
        )
    }
}
