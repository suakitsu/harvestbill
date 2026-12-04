package com.pocket.autoledger.farm.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.LocalFlorist
import androidx.compose.material.icons.rounded.Park
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Upgrade
import androidx.compose.material.icons.rounded.Warehouse
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.farm.engine.FarmGrowthRules
import com.pocket.autoledger.farm.engine.PlotGrowthState
import com.pocket.autoledger.farm.model.ContractStatus
import com.pocket.autoledger.farm.model.CropDef
import com.pocket.autoledger.farm.model.FarmCatalog
import com.pocket.autoledger.farm.model.FarmWeather
import com.pocket.autoledger.farm.model.PlotSoilType
import com.pocket.autoledger.farm.model.SpriteRect
import com.pocket.autoledger.ui.theme.ExpenseRed
import com.pocket.autoledger.ui.theme.GlassAccent
import com.pocket.autoledger.ui.theme.GlassCanvasBg
import com.pocket.autoledger.ui.theme.GlassCardBorder
import com.pocket.autoledger.ui.theme.GlassCardSolid
import com.pocket.autoledger.ui.theme.GlassPrimary
import com.pocket.autoledger.ui.theme.GlassPrimarySoft
import com.pocket.autoledger.ui.theme.IncomeGreen
import com.pocket.autoledger.ui.theme.InkPrimary
import com.pocket.autoledger.ui.theme.InkSecondary

@Composable
fun PixelSpriteIcon(
    bitmap: ImageBitmap,
    rect: SpriteRect,
    size: Dp = 36.dp,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(size)) {
        drawImage(
            image = bitmap,
            srcOffset = IntOffset(rect.x, rect.y),
            srcSize = IntSize(rect.w, rect.h),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(this.size.width.toInt().coerceAtLeast(1), this.size.height.toInt().coerceAtLeast(1)),
            filterQuality = FilterQuality.None
        )
    }
}

@Composable
private fun SheetHeaderRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    onDismiss: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(iconTint.copy(alpha = 0.13f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(22.dp))
            }
            Column {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = InkPrimary)
                Text(subtitle, fontSize = 12.sp, color = InkSecondary)
            }
        }
        IconButton(onClick = onDismiss) {
            Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = InkSecondary)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FarmhouseSheet(
    state: FarmUiState,
    onSettleYesterday: () -> Unit,
    onClaimZeroSpend: () -> Unit,
    onSaveBudget: (Double, Set<String>, String, Double) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var budgetInput by remember(state.profile.dailyBudgetCents) {
        mutableStateOf(MoneyFormat.centsToYuanString(state.profile.dailyBudgetCents))
    }
    var excluded by remember(state.profile.excludedCategoriesCsv) {
        mutableStateOf(state.profile.excludedCategorySet())
    }
    val excludableCategories = remember {
        listOf("居家水电", "医疗健康", "教育学习", "人情红包", "通讯网络", "交通出行")
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xF7FFFFFF),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SheetHeaderRow(
                icon = Icons.Rounded.Savings,
                iconTint = IncomeGreen,
                title = "农舍小屋 · 省钱中枢",
                subtitle = "省下的每一元日常预算，都能化作丰收币与心愿树养分",
                onDismiss = onDismiss
            )

            // Today budget card
            val today = state.todayBudget
            val spentRatio = if (today.budgetCents > 0L) {
                (today.eligibleSpentCents.toFloat() / today.budgetCents.toFloat()).coerceIn(0f, 1f)
            } else 0f
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = GlassCanvasBg,
                border = BorderStroke(1.dp, GlassCardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("今日日常支出", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkPrimary)
                        Text(
                            text = if (today.isOverspent) {
                                "超出 ¥${MoneyFormat.centsToYuanString(-today.remainingCents)}"
                            } else {
                                "结余 ¥${MoneyFormat.centsToYuanString(today.remainingCents)}"
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (today.isOverspent) ExpenseRed else IncomeGreen
                        )
                    }
                    LinearProgressIndicator(
                        progress = { spentRatio },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = if (today.isOverspent) ExpenseRed else IncomeGreen,
                        trackColor = Color.White
                    )
                    Text(
                        text = "已支出 ¥${MoneyFormat.centsToYuanString(today.eligibleSpentCents)} / 预算 ¥${MoneyFormat.centsToYuanString(today.budgetCents)} · 连续省钱 ${state.profile.streakDays} 天",
                        fontSize = 12.sp,
                        color = InkSecondary
                    )
                }
            }

            // Settlement & Zero-Spend action row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onSettleYesterday,
                    enabled = state.canSettleYesterday,
                    colors = ButtonDefaults.buttonColors(containerColor = IncomeGreen),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        if (state.canSettleYesterday) "领昨日结余" else "昨日已结算/无结余",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                OutlinedButton(
                    onClick = onClaimZeroSpend,
                    enabled = state.canClaimZeroSpendToday,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        if (state.canClaimZeroSpendToday) "今日零消费打卡" else "不可零消费打卡",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // Budget config
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("每日日常预算设置（元）", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = InkPrimary)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = budgetInput,
                        onValueChange = { budgetInput = it },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            val yuan = budgetInput.toDoubleOrNull() ?: 80.0
                            onSaveBudget(
                                yuan,
                                excluded,
                                state.profile.wishTitle,
                                state.profile.wishGoalCents / 100.0
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("保存", fontWeight = FontWeight.Bold)
                    }
                }
                Text("排除刚性必要支出分类（不计入超支扣减）：", fontSize = 12.sp, color = InkSecondary)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    excludableCategories.forEach { cat ->
                        val checked = cat in excluded
                        FilterChip(
                            selected = checked,
                            onClick = {
                                excluded = if (checked) excluded - cat else excluded + cat
                            },
                            label = { Text(cat, fontSize = 12.sp) }
                        )
                    }
                }
            }

            if (state.savingRecords.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("近期省钱丰收流水", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = InkPrimary)
                    state.savingRecords.take(5).forEach { rec ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(GlassCanvasBg)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(rec.title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = InkPrimary)
                                Text(rec.dateKey, fontSize = 11.sp, color = InkSecondary)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = "省 ¥${MoneyFormat.centsToYuanString(rec.savedCents)}",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = IncomeGreen
                                )
                                Text("+${rec.coinsAwarded} 丰收币", fontSize = 11.sp, color = Color(0xFFD97706))
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarketSeedSheet(
    state: FarmUiState,
    targetPlotIndex: Int?,
    cropsBitmap: ImageBitmap,
    onPlant: (Int, String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val resolvedPlot = targetPlotIndex ?: state.emptyPlotIndex

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xF7FFFFFF),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SheetHeaderRow(
                icon = Icons.Rounded.Storefront,
                iconTint = GlassPrimary,
                title = "种子集市" + if (resolvedPlot != null) " · 种入 ${resolvedPlot + 1} 号地" else "（农田已满）",
                subtitle = "现有 ${state.profile.coins} 丰收币 · 省钱契约作物达标收获 2.2~2.4 倍金品",
                onDismiss = onDismiss
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp),
                contentPadding = PaddingValues(bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                items(FarmCatalog.crops, key = { it.id }) { crop ->
                    val canBuy = resolvedPlot != null && state.profile.coins >= crop.seedCostCoins
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = GlassCardSolid,
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (crop.isContract) IncomeGreen.copy(alpha = 0.35f) else GlassCardBorder
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(GlassCanvasBg),
                                contentAlignment = Alignment.Center
                            ) {
                                PixelSpriteIcon(bitmap = cropsBitmap, rect = crop.iconRect, size = 36.dp)
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(crop.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = InkPrimary)
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (crop.isContract) Color(0xFFECFDF5) else GlassPrimarySoft
                                    ) {
                                        Text(
                                            text = crop.tag,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (crop.isContract) Color(0xFF047857) else GlassPrimary,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(crop.description, fontSize = 11.sp, color = InkSecondary, lineHeight = 15.sp)
                                Text(
                                    text = "${crop.growDurationMinutes / 60}小时成熟 · 售 ${crop.sellBaseCoins}币起",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color(0xFFD97706)
                                )
                            }
                            Button(
                                onClick = {
                                    if (resolvedPlot != null) {
                                        onPlant(resolvedPlot, crop.id)
                                        onDismiss()
                                    }
                                },
                                enabled = canBuy,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary)
                            ) {
                                Text(
                                    text = if (resolvedPlot == null) "已满" else "${crop.seedCostCoins} 币",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BarnInventorySheet(
    state: FarmUiState,
    cropsBitmap: ImageBitmap,
    onSellAll: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val inStock = remember(state.inventory) { state.inventory.filter { it.quantity > 0 } }
    val estimatedCoins = remember(inStock, state.weather) {
        inStock.sumOf { item ->
            val crop = FarmCatalog.findCrop(item.cropId) ?: return@sumOf 0
            FarmGrowthRules.computeSellPrice(crop, item.isGolden, item.quantity, state.weather)
        }
    }
    val codexByCrop = remember(state.inventory) {
        state.inventory.groupBy { it.cropId }.mapValues { (_, list) -> list.sumOf { it.totalHarvested } }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xF7FFFFFF),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SheetHeaderRow(
                icon = Icons.Rounded.Warehouse,
                iconTint = Color(0xFFD97706),
                title = "丰收粮仓 & 植物志",
                subtitle = "累计收获 ${state.profile.totalHarvestCount} 次 · 当前天气：${state.weather.label} (${state.weather.bonusLabel})",
                onDismiss = onDismiss
            )

            // Current inventory to sell
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = GlassCanvasBg,
                border = BorderStroke(1.dp, GlassCardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("待售收获 (${state.inventoryItemCount})", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = InkPrimary)
                        if (state.weather == FarmWeather.RAINBOW) {
                            Text("彩虹加成 +30%！", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD97706))
                        }
                    }
                    if (inStock.isEmpty()) {
                        Text("粮仓空空如也，去庄园收割成熟作物吧。", fontSize = 12.sp, color = InkSecondary)
                    } else {
                        inStock.forEach { item ->
                            val crop = FarmCatalog.findCrop(item.cropId) ?: return@forEach
                            val price = FarmGrowthRules.computeSellPrice(crop, item.isGolden, item.quantity, state.weather)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                PixelSpriteIcon(bitmap = cropsBitmap, rect = crop.iconRect, size = 30.dp)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = (if (item.isGolden) "金品 · " else "") + crop.name,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (item.isGolden) Color(0xFFB45309) else InkPrimary
                                    )
                                    Text("库存 ×${item.quantity}", fontSize = 11.sp, color = InkSecondary)
                                }
                                Text("+$price 币", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD97706))
                            }
                        }
                        Button(
                            onClick = {
                                onSellAll()
                                onDismiss()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = IncomeGreen),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("全部售出 (+$estimatedCoins 丰收币)", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Codex section
            Text("丰收植物志（${codexByCrop.count { it.value > 0 }} / ${FarmCatalog.crops.size} 已点亮）", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = InkPrimary)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FarmCatalog.crops.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pair.forEach { crop ->
                            val count = codexByCrop[crop.id] ?: 0
                            val unlocked = count > 0
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (unlocked) GlassCardSolid else GlassCanvasBg.copy(alpha = 0.7f),
                                border = BorderStroke(1.dp, if (unlocked) GlassCardBorder else Color(0xFFDCE7F5)),
                                modifier = Modifier.weight(1f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    PixelSpriteIcon(bitmap = cropsBitmap, rect = crop.iconRect, size = 30.dp)
                                    Column {
                                        Text(crop.name, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (unlocked) InkPrimary else InkSecondary)
                                        Text(
                                            if (unlocked) "已收获 ×$count" else "未点亮",
                                            fontSize = 11.sp,
                                            color = if (unlocked) IncomeGreen else InkSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WishTreeSheet(
    state: FarmUiState,
    treesBitmap: ImageBitmap,
    onSaveWish: (Double, Set<String>, String, Double) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var wishTitle by remember(state.profile.wishTitle) { mutableStateOf(state.profile.wishTitle) }
    var wishGoalInput by remember(state.profile.wishGoalCents) {
        mutableStateOf(MoneyFormat.centsToYuanString(state.profile.wishGoalCents))
    }
    val stage = state.wishTreeStage
    val ratio = (state.profile.savedTotalCents.toFloat() / state.profile.wishGoalCents.coerceAtLeast(100L).toFloat()).coerceIn(0f, 1f)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xF7FFFFFF),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SheetHeaderRow(
                icon = Icons.Rounded.Park,
                iconTint = IncomeGreen,
                title = "心愿果树 · ${FarmCatalog.wishTreeStageTitle(stage)}",
                subtitle = "每次预算结余与拔草省钱，都会让这棵果树长高、开花、结满金橘",
                onDismiss = onDismiss
            )

            Surface(
                shape = RoundedCornerShape(22.dp),
                color = GlassCanvasBg,
                border = BorderStroke(1.dp, GlassCardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Canvas(modifier = Modifier.size(width = 78.dp, height = 104.dp)) {
                        val rect = FarmCatalog.wishTreeRects[stage.coerceIn(0, 4)]
                        drawImage(
                            image = treesBitmap,
                            srcOffset = IntOffset(rect.x, rect.y),
                            srcSize = IntSize(rect.w, rect.h),
                            dstOffset = IntOffset.Zero,
                            dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                            filterQuality = FilterQuality.None
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(state.profile.wishTitle, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = InkPrimary)
                        Text(
                            text = "已攒 ¥${MoneyFormat.centsToYuanString(state.profile.savedTotalCents)} / 目标 ¥${MoneyFormat.centsToYuanString(state.profile.wishGoalCents)}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = IncomeGreen
                        )
                        LinearProgressIndicator(
                            progress = { ratio },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = IncomeGreen,
                            trackColor = Color.White
                        )
                        Text("当前进度 ${(ratio * 100).toInt()}%（5 阶段动态生长）", fontSize = 11.sp, color = InkSecondary)
                    }
                }
            }

            OutlinedTextField(
                value = wishTitle,
                onValueChange = { wishTitle = it },
                label = { Text("心愿目标名称") },
                placeholder = { Text("例如：换新相机、海边旅行基金") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = wishGoalInput,
                onValueChange = { wishGoalInput = it },
                label = { Text("目标金额（元）") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    val goalYuan = wishGoalInput.toDoubleOrNull() ?: 3000.0
                    onSaveWish(
                        state.profile.dailyBudgetCents / 100.0,
                        state.profile.excludedCategorySet(),
                        wishTitle,
                        goalYuan
                    )
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(containerColor = IncomeGreen),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("更新心愿果树目标", fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WeedingWellSheet(
    onRecordWeeding: (String, Double) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var itemText by remember { mutableStateOf("忍住没点下午茶奶茶") }
    var amountText by remember { mutableStateOf("24") }
    val presets = remember {
        listOf(
            "忍住没点奶茶" to "24",
            "自己做饭省外卖" to "28",
            "清空购物车冲动" to "68",
            "地铁代替打车" to "20"
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xF7FFFFFF),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SheetHeaderRow(
                icon = Icons.Rounded.LocalFlorist,
                iconTint = Color(0xFF0EA5E9),
                title = "溪畔许愿井 · 拔草树洞",
                subtitle = "把忍住没买的钱投入井中，立即获得 +15 丰收币与全田 1 小时营养液加速（每日限 2 次）",
                onDismiss = onDismiss
            )

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                presets.forEach { (label, amt) ->
                    FilterChip(
                        selected = itemText == label && amountText == amt,
                        onClick = {
                            itemText = label
                            amountText = amt
                        },
                        label = { Text("$label ¥$amt", fontSize = 12.sp) }
                    )
                }
            }

            OutlinedTextField(
                value = itemText,
                onValueChange = { itemText = it },
                label = { Text("刚才忍住没买什么？") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = amountText,
                onValueChange = { amountText = it },
                label = { Text("省下金额（元）") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    val yuan = amountText.toDoubleOrNull() ?: 0.0
                    if (yuan > 0.0) {
                        onRecordWeeding(itemText, yuan)
                        onDismiss()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = IncomeGreen),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("确认拔草 · 浇灌全田 (+15 币)", fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlotDetailSheet(
    plotState: PlotGrowthState,
    coins: Int,
    dew: Int,
    cropsBitmap: ImageBitmap,
    onWater: () -> Unit,
    onHarvest: () -> Unit,
    onUpgradeSoil: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val crop = plotState.crop ?: return
    val soil = PlotSoilType.fromName(plotState.plot.soilType)
    val nextUpgradeCost = when (soil) {
        PlotSoilType.NORMAL -> FarmGrowthRules.FERTILE_UPGRADE_COST
        PlotSoilType.FERTILE -> FarmGrowthRules.GREENHOUSE_UPGRADE_COST
        PlotSoilType.GREENHOUSE -> null
    }
    val nextSoilLabel = when (soil) {
        PlotSoilType.NORMAL -> "升级肥沃黑土"
        PlotSoilType.FERTILE -> "建造毛玻璃温室"
        PlotSoilType.GREENHOUSE -> "已建成毛玻璃温室"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xF7FFFFFF),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(GlassCanvasBg),
                        contentAlignment = Alignment.Center
                    ) {
                        PixelSpriteIcon(bitmap = cropsBitmap, rect = crop.iconRect, size = 38.dp)
                    }
                    Column {
                        Text("${plotState.plot.plotIndex + 1} 号田 · ${crop.name}", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = InkPrimary)
                        Text("${soil.label} · ${plotState.effectiveContractStatus.label}", fontSize = 12.sp, color = InkSecondary)
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = InkSecondary)
                }
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = GlassCanvasBg,
                border = BorderStroke(1.dp, GlassCardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            if (plotState.isMature) "已成熟，点击立即收获！" else "预计还需约 ${plotState.remainingMinutes} 分钟",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (plotState.isMature) IncomeGreen else InkPrimary
                        )
                        Text("${(plotState.progress * 100).toInt()}%", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = GlassPrimary)
                    }
                    LinearProgressIndicator(
                        progress = { plotState.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = if (plotState.isMature) IncomeGreen else GlassPrimary,
                        trackColor = Color.White
                    )
                    if (crop.isContract) {
                        val limitYuan = MoneyFormat.centsToYuanString(crop.contractLimitCents)
                        val spentYuan = MoneyFormat.centsToYuanString(plotState.plot.contractSpentCents)
                        Text(
                            text = "省钱契约监测（${crop.contractCategories.joinToString("/")}）：已支出 ¥$spentYuan / 限额 ¥$limitYuan",
                            fontSize = 12.sp,
                            color = when (plotState.effectiveContractStatus) {
                                ContractStatus.DOWNGRADED -> Color(0xFFD97706)
                                ContractStatus.GOLDEN -> IncomeGreen
                                else -> GlassPrimary
                            }
                        )
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (plotState.isMature) {
                    Button(
                        onClick = {
                            onHarvest()
                            onDismiss()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = IncomeGreen),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("立即收获入仓", fontWeight = FontWeight.Bold)
                    }
                } else {
                    Button(
                        onClick = {
                            onWater()
                            onDismiss()
                        },
                        enabled = dew > 0,
                        colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.WaterDrop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("浇水加速 (-1晨露)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }

                OutlinedButton(
                    onClick = {
                        onUpgradeSoil()
                        onDismiss()
                    },
                    enabled = nextUpgradeCost != null && coins >= nextUpgradeCost,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Upgrade, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (nextUpgradeCost != null) "$nextSoilLabel ($nextUpgradeCost 币)" else nextSoilLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
        }
    }
}
