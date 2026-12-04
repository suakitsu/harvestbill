package com.pocket.autoledger.farm.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Agriculture
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.MonetizationOn
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocket.autoledger.data.model.MoneyFormat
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
    val vfx = remember { WorldVfxController() }

    var camera by remember { mutableStateOf(EstateCameraState()) }
    var toolMode by remember { mutableStateOf(FarmToolMode.HAND) }
    var selectedSeedId by remember { mutableStateOf(FarmCatalog.crops.first().id) }
    var showSeedTray by remember { mutableStateOf(false) }
    var showQuickWeedPopover by remember { mutableStateOf(false) }
    var pendingSeedPlotIndex by remember { mutableStateOf<Int?>(null) }

    // Only low-frequency configuration modals (budget/wish/codex) use sheets
    var configSheetBuilding by remember { mutableStateOf<FarmBuildingType?>(null) }
    // Default to bright sunlit daytime so the vibrant storybook colors shine immediately (user can toggle glowing Night Mode!)
    var isNightOverride by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        farmViewModel.refreshBudgets()
    }

    LaunchedEffect(feedback) {
        if (!feedback.isNullOrBlank()) {
            delay(2500L)
            farmViewModel.consumeFeedback()
        }
    }

    val hudBg = if (isNightOverride) Color(0xB80F172A) else Color(0xDCFFFFFF)
    val hudBorder = if (isNightOverride) Color(0x4494A3B8) else GlassCardBorder
    val hudInk = if (isNightOverride) Color(0xFFF8FAFC) else InkPrimary

    Box(modifier = Modifier.fillMaxSize()) {
        // Full-Screen Living 3/4 Stardew-Style World Map
        FarmEstateCanvas(
            state = state,
            atlas = atlas,
            camera = camera,
            toolMode = toolMode,
            selectedSeedId = selectedSeedId,
            vfx = vfx,
            onCameraChange = { camera = it },
            onPlotInteracted = { ps, worldPos ->
                showQuickWeedPopover = false
                if (!ps.isUnlocked) return@FarmEstateCanvas
                when (toolMode) {
                    FarmToolMode.WATER -> {
                        if (ps.crop != null && !ps.isMature && state.profile.dew > 0) {
                            farmViewModel.waterPlot(ps.plot.plotIndex)
                            vfx.spawnSplash(worldPos.x, worldPos.y, Color(0xFF38BDF8), 10)
                            vfx.spawnCallout(worldPos.x, worldPos.y - 16f, "+1.5h 润土", android.graphics.Color.rgb(2, 132, 199))
                        }
                    }
                    FarmToolMode.HARVEST -> {
                        val crop = ps.crop
                        if (crop != null && ps.isMature) {
                            farmViewModel.harvestPlot(ps.plot.plotIndex)
                            vfx.spawnFlyingCropToBarn(worldPos.x, worldPos.y, crop)
                            vfx.spawnSplash(worldPos.x, worldPos.y, Color(0xFFF59E0B), 10)
                            vfx.spawnCallout(worldPos.x, worldPos.y - 18f, "收获 ${crop.name}", android.graphics.Color.rgb(180, 83, 9))
                        }
                    }
                    FarmToolMode.SEED -> {
                        if (ps.crop == null) {
                            val seed = FarmCatalog.findCrop(selectedSeedId)
                            if (seed != null && state.profile.coins >= seed.seedCostCoins) {
                                farmViewModel.plantCrop(ps.plot.plotIndex, seed.id)
                                vfx.spawnSplash(worldPos.x, worldPos.y, Color(0xFF10B981), 9)
                                vfx.spawnCallout(worldPos.x, worldPos.y - 16f, "种下 ${seed.name}", android.graphics.Color.rgb(4, 120, 87))
                            }
                        }
                    }
                    FarmToolMode.HAND -> {
                        val crop = ps.crop
                        when {
                            crop == null -> {
                                // Open compact in-world floating seed tray right above hotbar (no giant drawer!)
                                pendingSeedPlotIndex = ps.plot.plotIndex
                                showSeedTray = true
                            }
                            ps.isMature -> {
                                // Direct 1-tap in-world harvest with flying crop animation!
                                farmViewModel.harvestPlot(ps.plot.plotIndex)
                                vfx.spawnFlyingCropToBarn(worldPos.x, worldPos.y, crop)
                                vfx.spawnSplash(worldPos.x, worldPos.y, Color(0xFFF59E0B), 12)
                                vfx.spawnCallout(worldPos.x, worldPos.y - 18f, "收获 ${crop.name}", android.graphics.Color.rgb(180, 83, 9))
                            }
                            else -> {
                                // Direct 1-tap in-world watering!
                                if (state.profile.dew > 0) {
                                    farmViewModel.waterPlot(ps.plot.plotIndex)
                                    vfx.spawnSplash(worldPos.x, worldPos.y, Color(0xFF38BDF8), 11)
                                    vfx.spawnCallout(worldPos.x, worldPos.y - 16f, "${crop.name} +1.5h", android.graphics.Color.rgb(2, 132, 199))
                                } else {
                                    vfx.spawnCallout(worldPos.x, worldPos.y - 16f, "还需 ${ps.remainingMinutes}分", android.graphics.Color.rgb(71, 85, 105))
                                }
                            }
                        }
                    }
                }
            },
            onBuildingTapped = { building, worldPos ->
                showSeedTray = false
                when (building) {
                    FarmBuildingType.FARMHOUSE -> {
                        // Direct in-world claim if yesterday's saving surplus or zero-spend is ready!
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
                            else -> {
                                configSheetBuilding = FarmBuildingType.FARMHOUSE
                            }
                        }
                    }
                    FarmBuildingType.BARN -> {
                        // Direct 1-tap in-world sell if inventory has crops!
                        if (state.inventoryItemCount > 0) {
                            farmViewModel.sellAllInventory()
                            vfx.spawnSplash(worldPos.x, worldPos.y + 44f, Color(0xFFF59E0B), 18)
                            vfx.spawnCallout(worldPos.x, worldPos.y + 18f, "粮仓售出丰收币!", android.graphics.Color.rgb(180, 83, 9))
                        } else {
                            configSheetBuilding = FarmBuildingType.BARN
                        }
                    }
                    FarmBuildingType.MARKET -> {
                        // Switch directly into in-world Seed Tray (no modal drawer!)
                        pendingSeedPlotIndex = state.emptyPlotIndex
                        toolMode = FarmToolMode.SEED
                        showSeedTray = true
                    }
                    FarmBuildingType.WEED_WELL -> {
                        // Open compact in-world Quick-Weed Popover right above the bottom bar!
                        showQuickWeedPopover = true
                    }
                    FarmBuildingType.WISH_TREE -> {
                        val stageTitle = FarmCatalog.wishTreeStageTitle(state.wishTreeStage)
                        vfx.spawnSplash(worldPos.x, worldPos.y + 48f, Color(0xFF10B981), 12)
                        vfx.spawnCallout(worldPos.x, worldPos.y + 20f, "$stageTitle · 已省¥${MoneyFormat.centsToYuanString(state.profile.savedTotalCents)}", android.graphics.Color.rgb(4, 120, 87))
                        configSheetBuilding = FarmBuildingType.WISH_TREE
                    }
                }
            },
            isNightMode = isNightOverride,
            modifier = Modifier.fillMaxSize()
        )

        // Ultra-Minimal Top HUD (Only 2 slim corner pills so 90% of screen is pure living world!)
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Back + Compact Budget Pill
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = hudBg,
                    border = BorderStroke(1.dp, hudBorder),
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .size(36.dp)
                        .clickable(onClick = onBackToLedger)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回账单", tint = hudInk, modifier = Modifier.size(18.dp))
                    }
                }

                val today = state.todayBudget
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = hudBg,
                    border = BorderStroke(1.dp, hudBorder),
                    shadowElevation = 6.dp,
                    modifier = Modifier.clickable { configSheetBuilding = FarmBuildingType.FARMHOUSE }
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

            // Right: Coins + Dew + Day/Night Toggle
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
                    shape = CircleShape,
                    color = hudBg,
                    border = BorderStroke(1.dp, hudBorder),
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .size(36.dp)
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

        // Bottom Area: In-World Floating Seed Tray / Quick-Weed Popover + Stardew Tool Hotbar
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Subtle floating feedback toast
            AnimatedVisibility(visible = !feedback.isNullOrBlank(), enter = fadeIn(), exit = fadeOut()) {
                Surface(shape = RoundedCornerShape(18.dp), color = Color(0xE60F172A)) {
                    Text(
                        text = feedback.orEmpty(),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }

            // In-World Compact Seed Tray (replaces bulky bottom sheet!)
            AnimatedVisibility(
                visible = showSeedTray || toolMode == FarmToolMode.SEED,
                enter = slideInVertically { it / 2 } + fadeIn(),
                exit = slideOutVertically { it / 2 } + fadeOut()
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = hudBg,
                    border = BorderStroke(1.dp, hudBorder),
                    shadowElevation = 10.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val selectedCrop = FarmCatalog.findCrop(selectedSeedId)
                            Text(
                                text = if (pendingSeedPlotIndex != null) {
                                    "点选种子直接种入 ${pendingSeedPlotIndex!! + 1} 号地"
                                } else {
                                    "已选「${selectedCrop?.name.orEmpty()}」· 在空地上滑动连片播种"
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = hudInk
                            )
                            Text(
                                text = "收起",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = GlassPrimary,
                                modifier = Modifier.clickable {
                                    showSeedTray = false
                                    pendingSeedPlotIndex = null
                                    if (toolMode == FarmToolMode.SEED) toolMode = FarmToolMode.HAND
                                }
                            )
                        }
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FarmCatalog.crops.forEach { crop ->
                                val chosen = crop.id == selectedSeedId
                                val canAfford = state.profile.coins >= crop.seedCostCoins
                                Column(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (chosen) GlassPrimary.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.65f))
                                        .border(
                                            width = if (chosen) 1.5.dp else 0.8.dp,
                                            color = if (chosen) GlassPrimary else if (crop.isContract) IncomeGreen.copy(alpha = 0.55f) else Color(0xFFDCE7F5),
                                            shape = RoundedCornerShape(14.dp)
                                        )
                                        .clickable(enabled = canAfford) {
                                            selectedSeedId = crop.id
                                            val targetIdx = pendingSeedPlotIndex
                                            if (targetIdx != null) {
                                                farmViewModel.plantCrop(targetIdx, crop.id)
                                                val dim = FarmAssetAtlas.FARM_GRID_DIM
                                                val gc = FarmAssetAtlas.FARM_START_COL + (targetIdx % dim)
                                                val gr = FarmAssetAtlas.FARM_START_ROW + (targetIdx / dim)
                                                val wp = isoToWorld(gc.toFloat(), gr.toFloat())
                                                vfx.spawnSplash(wp.x, wp.y, Color(0xFF10B981), 10)
                                                vfx.spawnCallout(wp.x, wp.y - 36f, "种下 ${crop.name}", android.graphics.Color.rgb(4, 120, 87))
                                                pendingSeedPlotIndex = null
                                                showSeedTray = false
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    CelCropIcon(cropId = crop.id, size = 30.dp)
                                    Text(crop.name, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = InkPrimary)
                                    Text(
                                        text = "${crop.seedCostCoins}币" + if (crop.isContract) "·契约" else "",
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (crop.isContract) Color(0xFF047857) else Color(0xFFD97706)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // In-World Quick-Weed Floating Popover (1-tap money-saving without full drawer!)
            AnimatedVisibility(
                visible = showQuickWeedPopover,
                enter = slideInVertically { it / 2 } + fadeIn(),
                exit = slideOutVertically { it / 2 } + fadeOut()
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = hudBg,
                    border = BorderStroke(1.dp, hudBorder),
                    shadowElevation = 10.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("许愿井拔草 · 忍住没买直接化作全田营养液", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = hudInk)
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
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color(0xFFECFDF5),
                                    border = BorderStroke(1.dp, IncomeGreen.copy(alpha = 0.4f)),
                                    modifier = Modifier.clickable {
                                        farmViewModel.recordWeeding(label, yuan)
                                        showQuickWeedPopover = false
                                        // Emerald nutrient wave across central farm!
                                        val centerW = isoToWorld(7f, 7f)
                                        vfx.spawnSplash(centerW.x, centerW.y, Color(0xFF10B981), 18)
                                        vfx.spawnCallout(centerW.x, centerW.y - 60f, "拔草省¥${yuan.toInt()} · 全田+1h!", android.graphics.Color.rgb(4, 120, 87))
                                    }
                                ) {
                                    Text(
                                        text = "$label ¥${yuan.toInt()}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF047857),
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Stardew-style Sleek Tool Hotbar (Hand Pan / Swipe-Water / Swipe-Harvest / Swipe-Seed / Quick Weed / Recenter)
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = hudBg,
                border = BorderStroke(1.dp, hudBorder),
                shadowElevation = 10.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HotbarToolChip(
                        icon = Icons.Rounded.PanTool,
                        label = "漫游",
                        active = toolMode == FarmToolMode.HAND,
                        activeColor = GlassPrimary,
                        inactiveColor = hudInk,
                        onClick = {
                            toolMode = FarmToolMode.HAND
                            showSeedTray = false
                            pendingSeedPlotIndex = null
                        },
                        modifier = Modifier.weight(1f)
                    )
                    HotbarToolChip(
                        icon = Icons.Rounded.WaterDrop,
                        label = "划浇",
                        active = toolMode == FarmToolMode.WATER,
                        activeColor = Color(0xFF0284C7),
                        inactiveColor = hudInk,
                        onClick = {
                            toolMode = if (toolMode == FarmToolMode.WATER) FarmToolMode.HAND else FarmToolMode.WATER
                            showSeedTray = false
                            showQuickWeedPopover = false
                        },
                        modifier = Modifier.weight(1f)
                    )
                    HotbarToolChip(
                        icon = Icons.Rounded.Agriculture,
                        label = if (state.matureCount > 0) "划收(${state.matureCount})" else "划收",
                        active = toolMode == FarmToolMode.HARVEST,
                        activeColor = IncomeGreen,
                        inactiveColor = hudInk,
                        onClick = {
                            toolMode = if (toolMode == FarmToolMode.HARVEST) FarmToolMode.HAND else FarmToolMode.HARVEST
                            showSeedTray = false
                            showQuickWeedPopover = false
                        },
                        modifier = Modifier.weight(1f)
                    )
                    HotbarToolChip(
                        icon = Icons.Rounded.Eco,
                        label = "播种",
                        active = toolMode == FarmToolMode.SEED || showSeedTray,
                        activeColor = Color(0xFFD97706),
                        inactiveColor = hudInk,
                        onClick = {
                            if (toolMode == FarmToolMode.SEED) {
                                toolMode = FarmToolMode.HAND
                                showSeedTray = false
                            } else {
                                toolMode = FarmToolMode.SEED
                                pendingSeedPlotIndex = null
                                showSeedTray = true
                                showQuickWeedPopover = false
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        shape = CircleShape,
                        color = if (showQuickWeedPopover) IncomeGreen else Color(0xFFECFDF5),
                        modifier = Modifier
                            .size(38.dp)
                            .clickable {
                                showQuickWeedPopover = !showQuickWeedPopover
                                showSeedTray = false
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.Spa,
                                contentDescription = "拔草",
                                tint = if (showQuickWeedPopover) Color.White else IncomeGreen,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = if (isNightOverride) Color(0x28FFFFFF) else Color(0xFFF1F5F9),
                        modifier = Modifier
                            .size(38.dp)
                            .clickable { camera = EstateCameraState() }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.CenterFocusStrong, contentDescription = "居中", tint = hudInk, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }

    // Only low-frequency configuration modals (budget config, codex, custom weeding, wish goal)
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
                vfx.spawnSplash(centerW.x, centerW.y, Color(0xFF10B981), 16)
            },
            onDismiss = { configSheetBuilding = null }
        )
        else -> Unit
    }
}

@Composable
private fun HotbarToolChip(
    icon: ImageVector,
    label: String,
    active: Boolean,
    activeColor: Color,
    inactiveColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (active) activeColor else Color.Transparent
    val fg = if (active) Color.White else inactiveColor
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = fg, maxLines = 1)
        }
    }
}
