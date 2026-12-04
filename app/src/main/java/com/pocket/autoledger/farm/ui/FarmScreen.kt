package com.pocket.autoledger.farm.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.MonetizationOn
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.farm.model.CropDef
import com.pocket.autoledger.farm.model.FarmBuildingType
import com.pocket.autoledger.farm.model.FarmCatalog
import com.pocket.autoledger.ui.theme.ExpenseRed
import com.pocket.autoledger.ui.theme.GlassCardBorder
import com.pocket.autoledger.ui.theme.GlassPrimary
import com.pocket.autoledger.ui.theme.IncomeGreen
import com.pocket.autoledger.ui.theme.InkPrimary
import com.pocket.autoledger.ui.theme.InkSecondary
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private sealed class ActiveDragTool {
    data class Seed(val crop: CropDef) : ActiveDragTool()
    data object WateringCan : ActiveDragTool()
    data object Sickle : ActiveDragTool()
}

/**
 * Full-Screen Roam-First 2.5D Living Farm Screen:
 * - Default is always pure Roam (pan/zoom/tap) with NO bottom mode hotbar.
 * - Top-left hand-drawn Seed Pouch expands an in-place stitched Seed Pouch UI; drag any seed onto plots to plant!
 * - Right side features hand-drawn Watering Can & Sickle; drag onto plots for fluid Hay-Day watering & fast harvesting!
 */
@Composable
fun FarmScreen(
    farmViewModel: FarmViewModel,
    onBackToLedger: () -> Unit
) {
    val state by farmViewModel.uiState.collectAsState()
    val feedback by farmViewModel.feedback.collectAsState()
    val atlas = rememberFarmAssetAtlas()
    val vfx = remember { WorldVfxController() }
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    var camera by remember { mutableStateOf(EstateCameraState()) }
    var canvasSize by remember { mutableStateOf(Size.Zero) }
    var rootOrigin by remember { mutableStateOf(Offset.Zero) }

    var showSeedPouch by remember { mutableStateOf(false) }
    var showQuickWeedPopover by remember { mutableStateOf(false) }
    var configSheetBuilding by remember { mutableStateOf<FarmBuildingType?>(null) }
    var isNightOverride by remember { mutableStateOf(false) }

    // Root-level drag-and-drop state for Seed Pouch, Watering Can & Sickle
    var activeDragTool by remember { mutableStateOf<ActiveDragTool?>(null) }
    var dragFingerPos by remember { mutableStateOf(Offset.Zero) }
    var hoveredPlotIndex by remember { mutableStateOf<Int?>(null) }
    var localToast by remember { mutableStateOf<String?>(null) }

    val latestState by rememberUpdatedState(state)
    val latestCamera by rememberUpdatedState(camera)
    val latestCanvasSize by rememberUpdatedState(canvasSize)

    // Optimistic per-gesture touched plots so a single smooth drag can sweep across multiple plots without double-firing
    val dragTouchedPlots = remember { mutableSetOf<Int>() }
    var dragVirtualCoins by remember { mutableStateOf(0) }
    var dragVirtualDew by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        farmViewModel.refreshBudgets()
    }

    LaunchedEffect(feedback) {
        if (!feedback.isNullOrBlank()) {
            delay(2400L)
            farmViewModel.consumeFeedback()
        }
    }

    LaunchedEffect(localToast) {
        if (!localToast.isNullOrBlank()) {
            delay(2100L)
            localToast = null
        }
    }

    fun processDragAt(tool: ActiveDragTool, rootPos: Offset) {
        val localInCanvas = rootPos - rootOrigin
        dragFingerPos = localInCanvas
        // Aim slightly above the fingertip so the user's thumb doesn't occlude the target plot
        val tipPos = Offset(localInCanvas.x, localInCanvas.y - with(density) { 26.dp.toPx() })
        val plotIdx = FarmIsoCamera.plotIndexAtScreen(tipPos, latestCanvasSize, latestCamera)
        val ps = if (plotIdx != null) latestState.plots.firstOrNull { it.plot.plotIndex == plotIdx } else null
        if (plotIdx == null || ps == null || !ps.isUnlocked) {
            hoveredPlotIndex = null
            return
        }
        hoveredPlotIndex = plotIdx
        if (plotIdx in dragTouchedPlots) return

        val dim = FarmAssetAtlas.FARM_GRID_DIM
        val gc = FarmAssetAtlas.FARM_START_COL + (plotIdx % dim)
        val gr = FarmAssetAtlas.FARM_START_ROW + (plotIdx / dim)
        val worldPos = isoToWorld(gc.toFloat(), gr.toFloat())

        when (tool) {
            is ActiveDragTool.Seed -> {
                if (ps.crop == null) {
                    if (dragVirtualCoins >= tool.crop.seedCostCoins) {
                        dragTouchedPlots += plotIdx
                        dragVirtualCoins -= tool.crop.seedCostCoins
                        farmViewModel.plantCrop(plotIdx, tool.crop.id)
                        vfx.sendFarmerToPlot(plotIdx)
                        vfx.spawnSplash(worldPos.x, worldPos.y, Color(0xFF10B981), 10)
                        vfx.spawnCallout(worldPos.x, worldPos.y - 34f, "种下 ${tool.crop.name}", android.graphics.Color.rgb(4, 120, 87))
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    } else {
                        dragTouchedPlots += plotIdx
                        vfx.spawnCallout(worldPos.x, worldPos.y - 34f, "丰收币不足", android.graphics.Color.rgb(220, 38, 38))
                    }
                }
            }
            ActiveDragTool.WateringCan -> {
                if (ps.crop != null && !ps.isMature) {
                    if (dragVirtualDew > 0) {
                        dragTouchedPlots += plotIdx
                        dragVirtualDew -= 1
                        farmViewModel.waterPlot(plotIdx)
                        vfx.sendFarmerToPlot(plotIdx)
                        vfx.spawnSplash(worldPos.x, worldPos.y, Color(0xFF38BDF8), 11)
                        vfx.spawnCallout(worldPos.x, worldPos.y - 34f, "+1.5h 润土", android.graphics.Color.rgb(2, 132, 199))
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    } else {
                        dragTouchedPlots += plotIdx
                        vfx.spawnCallout(worldPos.x, worldPos.y - 34f, "晨露不足 · 记账获取", android.graphics.Color.rgb(71, 85, 105))
                    }
                }
            }
            ActiveDragTool.Sickle -> {
                val crop = ps.crop
                if (crop != null && ps.isMature) {
                    dragTouchedPlots += plotIdx
                    farmViewModel.harvestPlot(plotIdx)
                    vfx.sendFarmerToPlot(plotIdx)
                    vfx.spawnFlyingCropToBarn(worldPos.x, worldPos.y, crop)
                    vfx.spawnSplash(worldPos.x, worldPos.y, Color(0xFFF59E0B), 12)
                    vfx.spawnCallout(worldPos.x, worldPos.y - 38f, "收获 ${crop.name}", android.graphics.Color.rgb(180, 83, 9))
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            }
        }
    }

    val hudBg = if (isNightOverride) Color(0xB80F172A) else Color(0xE0FFFFFF)
    val hudBorder = if (isNightOverride) Color(0x4494A3B8) else GlassCardBorder
    val hudInk = if (isNightOverride) Color(0xFFF8FAFC) else InkPrimary

    val hoverAccent = when (activeDragTool) {
        is ActiveDragTool.Seed -> Color(0xFF10B981)
        ActiveDragTool.WateringCan -> Color(0xFF38BDF8)
        ActiveDragTool.Sickle -> Color(0xFFF59E0B)
        null -> Color(0xFF10B981)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { rootOrigin = it.positionInRoot() }
    ) {
        // Full-Screen Roam-First 2.5D Isometric Estate Canvas
        FarmEstateCanvas(
            state = state,
            atlas = atlas,
            camera = camera,
            vfx = vfx,
            hoveredPlotIndex = hoveredPlotIndex,
            hoverAccentColor = hoverAccent,
            onCanvasSizeChanged = { canvasSize = it },
            onCameraChange = { camera = it },
            onPlotTapped = { ps, worldPos ->
                showQuickWeedPopover = false
                val crop = ps.crop
                when {
                    crop == null -> {
                        showSeedPouch = true
                        localToast = "从左上角种子袋拖出种子到农田即可种植"
                    }
                    ps.isMature -> {
                        farmViewModel.harvestPlot(ps.plot.plotIndex)
                        vfx.sendFarmerToPlot(ps.plot.plotIndex)
                        vfx.spawnFlyingCropToBarn(worldPos.x, worldPos.y, crop)
                        vfx.spawnSplash(worldPos.x, worldPos.y, Color(0xFFF59E0B), 12)
                        vfx.spawnCallout(worldPos.x, worldPos.y - 38f, "收获 ${crop.name}", android.graphics.Color.rgb(180, 83, 9))
                    }
                    else -> {
                        if (state.profile.dew > 0) {
                            farmViewModel.waterPlot(ps.plot.plotIndex)
                            vfx.sendFarmerToPlot(ps.plot.plotIndex)
                            vfx.spawnSplash(worldPos.x, worldPos.y, Color(0xFF38BDF8), 11)
                            vfx.spawnCallout(worldPos.x, worldPos.y - 34f, "${crop.name} +1.5h", android.graphics.Color.rgb(2, 132, 199))
                        } else {
                            vfx.spawnCallout(worldPos.x, worldPos.y - 34f, "还需 ${ps.remainingMinutes}分", android.graphics.Color.rgb(71, 85, 105))
                        }
                    }
                }
            },
            onBuildingTapped = { building, worldPos ->
                showSeedPouch = false
                when (building) {
                    FarmBuildingType.FARMHOUSE -> {
                        when {
                            state.canSettleYesterday -> {
                                farmViewModel.settleYesterday()
                                vfx.spawnSplash(worldPos.x, worldPos.y + 42f, Color(0xFFF59E0B), 16)
                                vfx.spawnCallout(worldPos.x, worldPos.y + 18f, "省钱结余已入账!", android.graphics.Color.rgb(4, 120, 87))
                            }
                            state.canClaimZeroSpendToday -> {
                                farmViewModel.claimZeroSpend()
                                vfx.spawnSplash(worldPos.x, worldPos.y + 42f, Color(0xFF10B981), 16)
                                vfx.spawnCallout(worldPos.x, worldPos.y + 18f, "零消费打卡成功!", android.graphics.Color.rgb(4, 120, 87))
                            }
                            else -> configSheetBuilding = FarmBuildingType.FARMHOUSE
                        }
                    }
                    FarmBuildingType.BARN -> {
                        if (state.inventoryItemCount > 0) {
                            farmViewModel.sellAllInventory()
                            vfx.spawnSplash(worldPos.x, worldPos.y + 40f, Color(0xFFF59E0B), 18)
                            vfx.spawnCallout(worldPos.x, worldPos.y + 14f, "一键卖币成功!", android.graphics.Color.rgb(180, 83, 9))
                        } else {
                            configSheetBuilding = FarmBuildingType.BARN
                        }
                    }
                    FarmBuildingType.MARKET -> {
                        showSeedPouch = true
                    }
                    FarmBuildingType.WEED_WELL -> {
                        showQuickWeedPopover = !showQuickWeedPopover
                    }
                    FarmBuildingType.WISH_TREE -> {
                        configSheetBuilding = FarmBuildingType.WISH_TREE
                    }
                }
            },
            isNightMode = isNightOverride,
            modifier = Modifier.fillMaxSize()
        )

        // 1. Minimal Top Bar (Back + Budget Pill | Coins + Dew + Day/Night)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    onClick = onBackToLedger,
                    shape = CircleShape,
                    color = hudBg,
                    border = BorderStroke(1.dp, hudBorder),
                    shadowElevation = 6.dp,
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回账单", tint = hudInk, modifier = Modifier.size(18.dp))
                    }
                }

                val today = state.todayBudget
                Surface(
                    onClick = { configSheetBuilding = FarmBuildingType.FARMHOUSE },
                    shape = RoundedCornerShape(18.dp),
                    color = hudBg,
                    border = BorderStroke(1.dp, hudBorder),
                    shadowElevation = 6.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (today.isOverspent) ExpenseRed else IncomeGreen)
                        )
                        Text(
                            text = if (today.isOverspent) {
                                "超¥${MoneyFormat.centsToYuanString(-today.remainingCents)}"
                            } else {
                                "余¥${MoneyFormat.centsToYuanString(today.remainingCents)}"
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = hudInk
                        )
                        Icon(Icons.Rounded.Tune, contentDescription = "预算设置", tint = hudInk.copy(alpha = 0.72f), modifier = Modifier.size(13.dp))
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = hudBg,
                    border = BorderStroke(1.dp, hudBorder),
                    shadowElevation = 6.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Icon(Icons.Rounded.MonetizationOn, contentDescription = null, tint = Color(0xFFF59E0B), modifier = Modifier.size(16.dp))
                            Text("${state.profile.coins}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = hudInk)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            Icon(Icons.Rounded.WaterDrop, contentDescription = null, tint = Color(0xFF0EA5E9), modifier = Modifier.size(15.dp))
                            Text("${state.profile.dew}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = hudInk)
                        }
                    }
                }

                Surface(
                    onClick = { isNightOverride = !isNightOverride },
                    shape = CircleShape,
                    color = hudBg,
                    border = BorderStroke(1.dp, hudBorder),
                    shadowElevation = 6.dp,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isNightOverride) Icons.Rounded.NightsStay else Icons.Rounded.WbSunny,
                            contentDescription = "切换昼夜",
                            tint = if (isNightOverride) Color(0xFFFDE047) else Color(0xFFF59E0B),
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }
        }

        // 2. Top-Left Hand-Drawn Seed Pouch Button + In-Place Stitched Seed Pouch UI (NOT a drawer!)
        val pouchAlpha by animateFloatAsState(
            targetValue = if (activeDragTool is ActiveDragTool.Seed) 0.22f else 1f,
            label = "pouchAlpha"
        )
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = 14.dp, top = 62.dp)
                .alpha(pouchAlpha),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Hand-drawn burlap Seed Pouch circular iconic button (zero text label, circular ripple)
            Surface(
                onClick = {
                    showSeedPouch = !showSeedPouch
                    showQuickWeedPopover = false
                },
                shape = CircleShape,
                color = if (showSeedPouch) Color(0xFFFFF8E1) else Color(0xF2FFFDF7),
                border = BorderStroke(2.dp, Color(0xFF2B2320)),
                shadowElevation = 8.dp,
                modifier = Modifier.size(54.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    CelSeedPouchIcon(size = 38.dp, isOpen = showSeedPouch)
                }
            }

            // Custom hand-drawn stitched Burlap/Parchment Open Seed Pouch UI
            AnimatedVisibility(
                visible = showSeedPouch,
                enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut()
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color(0xF6FFF8E7),
                    border = BorderStroke(2.2.dp, Color(0xFF2B2320)),
                    shadowElevation = 12.dp,
                    modifier = Modifier.width(232.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .border(
                                width = 1.5.dp,
                                color = Color(0xFFD4A36A),
                                shape = RoundedCornerShape(20.dp)
                            )
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("手绘种子袋", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF3E2414))
                                Text("按住种子拖到农田播种", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF8C5332))
                            }
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFEED8B8))
                                    .clickable { showSeedPouch = false },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Color(0xFF4A2E1B), modifier = Modifier.size(14.dp))
                            }
                        }

                        // 2-column grid of draggable hand-drawn seed packets
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            FarmCatalog.crops.chunked(2).forEach { pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    pair.forEach { crop ->
                                        val canAfford = state.profile.coins >= crop.seedCostCoins
                                        var packetRootPos by remember { mutableStateOf(Offset.Zero) }
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .onGloballyPositioned { packetRootPos = it.positionInRoot() }
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(if (canAfford) Color(0xFFFFFDF6) else Color(0xFFF1EAE0))
                                                .border(
                                                    width = 1.5.dp,
                                                    color = if (crop.isContract) Color(0xFF10B981) else Color(0xFFC4925B),
                                                    shape = RoundedCornerShape(14.dp)
                                                )
                                                .pointerInput(crop.id) {
                                                    detectDragGestures(
                                                        onDragStart = { localOffset ->
                                                            dragTouchedPlots.clear()
                                                            dragVirtualCoins = latestState.profile.coins
                                                            val tool = ActiveDragTool.Seed(crop)
                                                            activeDragTool = tool
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            processDragAt(tool, packetRootPos + localOffset)
                                                        },
                                                        onDragEnd = {
                                                            activeDragTool = null
                                                            hoveredPlotIndex = null
                                                            if (dragTouchedPlots.isNotEmpty()) {
                                                                showSeedPouch = false
                                                            }
                                                            dragTouchedPlots.clear()
                                                        },
                                                        onDragCancel = {
                                                            activeDragTool = null
                                                            hoveredPlotIndex = null
                                                            dragTouchedPlots.clear()
                                                        }
                                                    ) { change, _ ->
                                                        change.consume()
                                                        processDragAt(ActiveDragTool.Seed(crop), packetRootPos + change.position)
                                                    }
                                                }
                                                .padding(horizontal = 6.dp, vertical = 6.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                CelCropIcon(cropId = crop.id, size = 28.dp)
                                                Column {
                                                    Text(
                                                        text = crop.name,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = if (canAfford) Color(0xFF3E2414) else InkSecondary,
                                                        maxLines = 1
                                                    )
                                                    Text(
                                                        text = "${crop.seedCostCoins}币" + if (crop.isContract) "·契" else "",
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = if (crop.isContract) Color(0xFF047857) else Color(0xFFD97706)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Top-Right Hand-Drawn Draggable Watering Can & Harvest Sickle Tools (iconic, circular ripple)
        Column(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(end = 14.dp, top = 62.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Draggable Watering Can
            var canRootPos by remember { mutableStateOf(Offset.Zero) }
            val draggingCan = activeDragTool == ActiveDragTool.WateringCan
            Box(
                modifier = Modifier
                    .onGloballyPositioned { canRootPos = it.positionInRoot() }
                    .alpha(if (draggingCan) 0.35f else 1f)
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color(0xF2F0F9FF),
                    border = BorderStroke(2.dp, Color(0xFF2B2320)),
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .size(54.dp)
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { localOffset ->
                                    showSeedPouch = false
                                    showQuickWeedPopover = false
                                    dragTouchedPlots.clear()
                                    dragVirtualDew = latestState.profile.dew
                                    activeDragTool = ActiveDragTool.WateringCan
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    processDragAt(ActiveDragTool.WateringCan, canRootPos + localOffset)
                                },
                                onDragEnd = {
                                    activeDragTool = null
                                    hoveredPlotIndex = null
                                    dragTouchedPlots.clear()
                                },
                                onDragCancel = {
                                    activeDragTool = null
                                    hoveredPlotIndex = null
                                    dragTouchedPlots.clear()
                                }
                            ) { change, _ ->
                                change.consume()
                                processDragAt(ActiveDragTool.WateringCan, canRootPos + change.position)
                            }
                        }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .clickable {
                                localToast = "按住拖动水壶划过作物即可浇水加速"
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        CelWateringCanIcon(size = 38.dp, isPouring = false)
                    }
                }
                // Dew count pill badge
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 3.dp, y = (-3).dp)
                        .clip(CircleShape)
                        .background(Color(0xFF0EA5E9))
                        .border(1.5.dp, Color(0xFF2B2320), CircleShape)
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("${state.profile.dew}", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                }
            }

            // Draggable Harvest Sickle
            var sickleRootPos by remember { mutableStateOf(Offset.Zero) }
            val draggingSickle = activeDragTool == ActiveDragTool.Sickle
            Box(
                modifier = Modifier
                    .onGloballyPositioned { sickleRootPos = it.positionInRoot() }
                    .alpha(if (draggingSickle) 0.35f else 1f)
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color(0xF2FFFBEB),
                    border = BorderStroke(2.dp, Color(0xFF2B2320)),
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .size(54.dp)
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { localOffset ->
                                    showSeedPouch = false
                                    showQuickWeedPopover = false
                                    dragTouchedPlots.clear()
                                    activeDragTool = ActiveDragTool.Sickle
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    processDragAt(ActiveDragTool.Sickle, sickleRootPos + localOffset)
                                },
                                onDragEnd = {
                                    activeDragTool = null
                                    hoveredPlotIndex = null
                                    dragTouchedPlots.clear()
                                },
                                onDragCancel = {
                                    activeDragTool = null
                                    hoveredPlotIndex = null
                                    dragTouchedPlots.clear()
                                }
                            ) { change, _ ->
                                change.consume()
                                processDragAt(ActiveDragTool.Sickle, sickleRootPos + change.position)
                            }
                        }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .clickable {
                                localToast = "按住拖动镰刀划过成熟作物即可快速收割"
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        CelSickleIcon(size = 38.dp, isSwinging = false)
                    }
                }
                if (state.matureCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 3.dp, y = (-3).dp)
                            .clip(CircleShape)
                            .background(Color(0xFF10B981))
                            .border(1.5.dp, Color(0xFF2B2320), CircleShape)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("${state.matureCount}", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                    }
                }
            }
        }

        // 4. Subtle Toast Banner (top-center)
        val activeToast = localToast ?: feedback
        AnimatedVisibility(
            visible = !activeToast.isNullOrBlank(),
            enter = fadeIn() + slideInVertically { -it / 2 },
            exit = fadeOut() + slideOutVertically { -it / 2 },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 56.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xE81E293B),
                shadowElevation = 8.dp
            ) {
                Text(
                    text = activeToast.orEmpty(),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }

        // 5. Minimal Bottom-Right Quick-Weed & Recenter Controls (NO bottom mode hotbar!)
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 14.dp, bottom = 18.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AnimatedVisibility(
                visible = showQuickWeedPopover,
                enter = slideInVertically { it / 2 } + fadeIn(),
                exit = slideOutVertically { it / 2 } + fadeOut()
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = hudBg,
                    border = BorderStroke(1.dp, hudBorder),
                    shadowElevation = 10.dp,
                    modifier = Modifier.width(300.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("快捷拔草 · 忍住没买变成全田 +1h 营养液", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = hudInk)
                            Text(
                                text = "自定义",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = GlassPrimary,
                                modifier = Modifier.clickable {
                                    showQuickWeedPopover = false
                                    configSheetBuilding = FarmBuildingType.WEED_WELL
                                }
                            )
                        }
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            listOf(
                                "忍住奶茶" to 24.0,
                                "自己做饭" to 28.0,
                                "删购物车" to 68.0,
                                "绿色通勤" to 18.0
                            ).forEach { (label, yuan) ->
                                Surface(
                                    onClick = {
                                        farmViewModel.recordWeeding(label, yuan)
                                        showQuickWeedPopover = false
                                        val centerW = isoToWorld(7f, 7f)
                                        vfx.sendFarmerToBuilding(FarmBuildingType.WEED_WELL)
                                        vfx.spawnSplash(centerW.x, centerW.y, Color(0xFF10B981), 18)
                                        vfx.spawnCallout(centerW.x, centerW.y - 60f, "拔草省¥${yuan.toInt()} · 全田+1h!", android.graphics.Color.rgb(4, 120, 87))
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color(0xFFECFDF5),
                                    border = BorderStroke(1.dp, IncomeGreen.copy(alpha = 0.4f))
                                ) {
                                    Text(
                                        text = "$label ¥${yuan.toInt()}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF047857),
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = {
                        showQuickWeedPopover = !showQuickWeedPopover
                        showSeedPouch = false
                    },
                    shape = CircleShape,
                    color = if (showQuickWeedPopover) IncomeGreen else hudBg,
                    border = BorderStroke(1.5.dp, if (showQuickWeedPopover) Color(0xFF047857) else hudBorder),
                    shadowElevation = 7.dp,
                    modifier = Modifier.size(42.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Rounded.Eco,
                            contentDescription = "拔草",
                            tint = if (showQuickWeedPopover) Color.White else IncomeGreen,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                Surface(
                    onClick = { camera = EstateCameraState() },
                    shape = CircleShape,
                    color = hudBg,
                    border = BorderStroke(1.dp, hudBorder),
                    shadowElevation = 7.dp,
                    modifier = Modifier.size(42.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.MyLocation, contentDescription = "回到庄园中心", tint = hudInk, modifier = Modifier.size(19.dp))
                    }
                }
            }
        }

        // 6. Floating Animated Drag Ghost following the finger smoothly!
        val drag = activeDragTool
        if (drag != null) {
            val ghostSizePx = with(density) { 68.dp.toPx() }
            val liftPx = with(density) { 42.dp.toPx() }
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (dragFingerPos.x - ghostSizePx * 0.5f).roundToInt(),
                            (dragFingerPos.y - ghostSizePx * 0.5f - liftPx).roundToInt()
                        )
                    }
                    .size(68.dp),
                contentAlignment = Alignment.Center
            ) {
                when (drag) {
                    is ActiveDragTool.Seed -> {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color(0xFFFFFBEB),
                            border = BorderStroke(2.2.dp, Color(0xFF2B2320)),
                            shadowElevation = 10.dp
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                CelCropIcon(cropId = drag.crop.id, size = 34.dp)
                                Text(drag.crop.name, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF3E2414))
                            }
                        }
                    }
                    ActiveDragTool.WateringCan -> {
                        CelWateringCanIcon(size = 64.dp, isPouring = true)
                    }
                    ActiveDragTool.Sickle -> {
                        CelSickleIcon(size = 64.dp, isSwinging = true)
                    }
                }
            }
        }
    }

    // Low-frequency configuration modals (budget/wish/codex/custom weeding)
    when (configSheetBuilding) {
        FarmBuildingType.FARMHOUSE -> FarmhouseSheet(
            state = state,
            onSettleYesterday = { farmViewModel.settleYesterday() },
            onClaimZeroSpend = { farmViewModel.claimZeroSpend() },
            onSaveBudget = { budgetYuan, excluded, wishTitle, wishGoal ->
                farmViewModel.updateBudgetAndWish(budgetYuan, excluded, wishTitle, wishGoal)
            },
            onDismiss = { configSheetBuilding = null }
        )
        FarmBuildingType.BARN -> BarnInventorySheet(
            state = state,
            onSellAll = { farmViewModel.sellAllInventory() },
            onDismiss = { configSheetBuilding = null }
        )
        FarmBuildingType.WISH_TREE -> WishTreeSheet(
            state = state,
            onSaveWish = { budgetYuan, excluded, wishTitle, wishGoal ->
                farmViewModel.updateBudgetAndWish(budgetYuan, excluded, wishTitle, wishGoal)
            },
            onDismiss = { configSheetBuilding = null }
        )
        FarmBuildingType.WEED_WELL -> WeedingWellSheet(
            onRecordWeeding = { title, yuan ->
                farmViewModel.recordWeeding(title, yuan)
                val centerW = isoToWorld(7f, 7f)
                vfx.sendFarmerToBuilding(FarmBuildingType.WEED_WELL)
                vfx.spawnSplash(centerW.x, centerW.y, Color(0xFF10B981), 16)
            },
            onDismiss = { configSheetBuilding = null }
        )
        else -> Unit
    }
}
