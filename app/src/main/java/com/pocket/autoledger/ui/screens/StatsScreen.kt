package com.pocket.autoledger.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocket.autoledger.data.db.CategoryEntity
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.ui.BillTypeFilter
import com.pocket.autoledger.ui.MainViewModel
import com.pocket.autoledger.ui.components.GlassBrandLogo
import com.pocket.autoledger.ui.components.GlassSegmentedControl
import com.pocket.autoledger.ui.theme.GlassCardBg
import com.pocket.autoledger.ui.theme.GlassCardBorder
import com.pocket.autoledger.ui.theme.GlassPrimary
import com.pocket.autoledger.ui.theme.GlassPrimarySoft
import com.pocket.autoledger.ui.theme.GlassStrokeSoft
import com.pocket.autoledger.ui.theme.IncomeGreen
import com.pocket.autoledger.ui.theme.InkPrimary
import com.pocket.autoledger.ui.theme.InkSecondary
import com.pocket.autoledger.ui.theme.TransferSlate
import java.time.Instant
import java.time.ZoneId
private data class StatsTotal(
    val type: String, val categoryId: Long, val categoryName: String,
    val totalCents: Long, val count: Int
)
@Composable
fun StatsScreen(viewModel: MainViewModel) {
    val snap by viewModel.monthSnapshot.collectAsStateWithLifecycle()
    val (selectedMonth, transactions, summary) = snap
    val statsFilter by viewModel.statsFilter.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    var highlightedCategoryId by remember(selectedMonth, statsFilter) {
        mutableStateOf<Pair<String, Long>?>(null)
    }
    val categoryMap = remember(categories) { categories.associateBy { it.id } }

    val filteredTransactions = remember(transactions, statsFilter) {
        val targetType = statsFilter.txType?.name
        if (targetType == null) transactions else transactions.filter { it.type == targetType }
    }
val totals = remember(filteredTransactions) {
    filteredTransactions.groupBy { it.type to it.categoryId }.map { (key, rows) ->
        StatsTotal(key.first, key.second, rows.first().categoryName, rows.sumOf { it.amountCents }, rows.size)
    }.sortedByDescending { it.totalCents }
}
val grandTotal = remember(totals) { totals.sumOf { it.totalCents } }
    val dailyTotals = remember(filteredTransactions, selectedMonth) {
        val daysInMonth = selectedMonth.lengthOfMonth()
        val arr = LongArray(daysInMonth)
        val zone = ZoneId.systemDefault()
        filteredTransactions.forEach { tx ->
            val day = Instant.ofEpochMilli(tx.timestamp).atZone(zone).dayOfMonth
            if (day in 1..daysInMonth) arr[day - 1] += tx.amountCents
        }
        arr.toList()
    }

    val accentColor by animateColorAsState(
        targetValue = when (statsFilter) {
            BillTypeFilter.ALL -> GlassPrimary
            BillTypeFilter.INCOME -> IncomeGreen
            BillTypeFilter.EXPENSE -> GlassPrimary
            BillTypeFilter.OTHER -> TransferSlate
        },
        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
        label = "stats_accent_color"
    )

    // Smooth GPU sweep/growth reveal whenever user switches filter or month
    val chartReveal = remember { Animatable(0f) }
    LaunchedEffect(statsFilter, selectedMonth, grandTotal) {
        chartReveal.snapTo(0.08f)
        chartReveal.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing)
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 122.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header: Month Selector + Monthly Total Count
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = GlassCardBg,
                    border = BorderStroke(1.dp, GlassCardBorder)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        IconButton(onClick = { viewModel.prevMonth() }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Rounded.ChevronLeft, contentDescription = "上月", tint = InkPrimary, modifier = Modifier.size(18.dp))
                        }
                        Text(
                            text = "${selectedMonth.year}年${selectedMonth.monthValue}月",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = InkPrimary
                        )
                        IconButton(onClick = { viewModel.nextMonth() }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Rounded.ChevronRight, contentDescription = "下月", tint = InkPrimary, modifier = Modifier.size(18.dp))
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = GlassPrimarySoft,
                    border = BorderStroke(0.8.dp, GlassCardBorder)
                ) {
                    Text(
                        text = "${statsFilter.label} · ${filteredTransactions.size}笔",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = GlassPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // 4-way Silky Gliding Pill Switcher: 全部 / 收入 / 支出 / 其他
        item {
            GlassSegmentedControl(
                items = BillTypeFilter.entries,
                selectedItem = statsFilter,
                labelProvider = { it.label },
                activeColorProvider = { filter ->
                    when (filter) {
                        BillTypeFilter.INCOME -> IncomeGreen
                        BillTypeFilter.OTHER -> TransferSlate
                        else -> GlassPrimary
                    }
                },
                onSelect = { viewModel.setStatsFilter(it) },
                height = 40.dp,
                fontSize = 13.sp
            )
        }

        // Responsive KPI Summary: 4-column row on foldables/tablets (>=600dp), 2x2 grid on phones
        item {
            val isWideScreen = LocalConfiguration.current.screenWidthDp >= 600
            if (isWideScreen) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KpiMiniCard(
                        title = "总支出",
                        value = "¥${MoneyFormat.centsToYuanString(summary.expenseCents)}",
                        valueColor = InkPrimary,
                        highlighted = statsFilter == BillTypeFilter.EXPENSE,
                        onClick = { viewModel.setStatsFilter(BillTypeFilter.EXPENSE) },
                        modifier = Modifier.weight(1f)
                    )
                    KpiMiniCard(
                        title = "总收入",
                        value = "+¥${MoneyFormat.centsToYuanString(summary.incomeCents)}",
                        valueColor = IncomeGreen,
                        highlighted = statsFilter == BillTypeFilter.INCOME,
                        onClick = { viewModel.setStatsFilter(BillTypeFilter.INCOME) },
                        modifier = Modifier.weight(1f)
                    )
                    KpiMiniCard(
                        title = "其他记录",
                        value = "¥${MoneyFormat.centsToYuanString(summary.otherCents)}",
                        valueColor = TransferSlate,
                        highlighted = statsFilter == BillTypeFilter.OTHER,
                        onClick = { viewModel.setStatsFilter(BillTypeFilter.OTHER) },
                        modifier = Modifier.weight(1f)
                    )
                    KpiMiniCard(
                        title = "月结余",
                        value = "¥${MoneyFormat.centsToYuanString(summary.balanceCents)}",
                        valueColor = GlassPrimary,
                        highlighted = statsFilter == BillTypeFilter.ALL,
                        onClick = { viewModel.setStatsFilter(BillTypeFilter.ALL) },
                        modifier = Modifier.weight(1f)
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KpiMiniCard(
                            title = "总支出",
                            value = "¥${MoneyFormat.centsToYuanString(summary.expenseCents)}",
                            valueColor = InkPrimary,
                            highlighted = statsFilter == BillTypeFilter.EXPENSE,
                            onClick = { viewModel.setStatsFilter(BillTypeFilter.EXPENSE) },
                            modifier = Modifier.weight(1f)
                        )
                        KpiMiniCard(
                            title = "总收入",
                            value = "+¥${MoneyFormat.centsToYuanString(summary.incomeCents)}",
                            valueColor = IncomeGreen,
                            highlighted = statsFilter == BillTypeFilter.INCOME,
                            onClick = { viewModel.setStatsFilter(BillTypeFilter.INCOME) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KpiMiniCard(
                            title = "其他记录",
                            value = "¥${MoneyFormat.centsToYuanString(summary.otherCents)}",
                            valueColor = TransferSlate,
                            highlighted = statsFilter == BillTypeFilter.OTHER,
                            onClick = { viewModel.setStatsFilter(BillTypeFilter.OTHER) },
                            modifier = Modifier.weight(1f)
                        )
                        KpiMiniCard(
                            title = "月结余",
                            value = "¥${MoneyFormat.centsToYuanString(summary.balanceCents)}",
                            valueColor = GlassPrimary,
                            highlighted = statsFilter == BillTypeFilter.ALL,
                            onClick = { viewModel.setStatsFilter(BillTypeFilter.ALL) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Donut Structure Card
        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = GlassCardBg),
                border = BorderStroke(1.dp, GlassCardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${statsFilter.label}分类结构", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = InkPrimary)
                        if (highlightedCategoryId != null) {
                            Text(
                                text = "显示全部",
                                fontSize = 12.sp,
                                color = GlassPrimary,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { highlightedCategoryId = null }
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    if (grandTotal <= 0L) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            GlassBrandLogo(size = 48.dp)
                            Spacer(Modifier.height(8.dp))
                            Text("本月暂无${statsFilter.label}数据", fontSize = 13.sp, color = InkSecondary)
                        }
                    } else {
                        val focused = totals.firstOrNull { (it.type to it.categoryId) == highlightedCategoryId }
                        val centerLabel = focused?.categoryName ?: when (statsFilter) {
                            BillTypeFilter.ALL -> "全部流水"
                            BillTypeFilter.INCOME -> "总收入"
                            BillTypeFilter.EXPENSE -> "总支出"
                            BillTypeFilter.OTHER -> "其他合计"
                        }
                        val centerColor by animateColorAsState(
                            targetValue = when (focused?.let { TransactionType.fromName(it.type) }) {
                                TransactionType.INCOME -> IncomeGreen
                                TransactionType.TRANSFER -> TransferSlate
                                TransactionType.EXPENSE -> InkPrimary
                                null -> when (statsFilter) {
                                    BillTypeFilter.INCOME -> IncomeGreen
                                    BillTypeFilter.OTHER -> TransferSlate
                                    BillTypeFilter.ALL -> GlassPrimary
                                    BillTypeFilter.EXPENSE -> InkPrimary
                                }
                            },
                            animationSpec = tween(220, easing = FastOutSlowInEasing),
                            label = "donut_center_color"
                        )
                        Box(modifier = Modifier.size(196.dp), contentAlignment = Alignment.Center) {
                            DonutChart(
                                totals = totals,
                                categoryMap = categoryMap,
                                grandTotal = grandTotal,
                                highlightedCategoryId = highlightedCategoryId,
                                sweepProgress = chartReveal.value,
                                modifier = Modifier.fillMaxSize()
                            )
                            AnimatedContent(
                                targetState = centerLabel to (focused?.totalCents ?: grandTotal),
                                transitionSpec = {
                                    (fadeIn(tween(200)) + scaleIn(tween(200), initialScale = 0.94f)) togetherWith
                                        fadeOut(tween(130))
                                },
                                label = "donut_center_value"
                            ) { (labelText, centsVal) ->
                                Column(modifier = Modifier.width(110.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(labelText, fontSize = 12.sp, color = InkSecondary)
                                    Spacer(Modifier.height(2.dp))
                                    FitMoney(
                                        text = "¥${MoneyFormat.centsToYuanString(centsVal)}",
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = centerColor
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Daily Trend Card
        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = GlassCardBg),
                border = BorderStroke(1.dp, GlassCardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
                    Text(
                        text = if (statsFilter == BillTypeFilter.ALL) "每日流水趋势" else "每日${statsFilter.label}趋势",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = InkPrimary
                    )
                    Spacer(Modifier.height(14.dp))
                    DailyBarChart(
                        dailyCents = dailyTotals,
                        barColor = accentColor,
                        growthProgress = chartReveal.value,
                        modifier = Modifier.fillMaxWidth().height(128.dp)
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("1日", fontSize = 10.sp, color = InkSecondary)
                        Text("15日", fontSize = 10.sp, color = InkSecondary)
                        Text("${dailyTotals.size}日", fontSize = 10.sp, color = InkSecondary)
                    }
                }
            }
        }

        // Category Ranking List
        if (totals.isNotEmpty()) {
            item {
                Text(
                    text = "分类排行（点击高亮环形图）",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = InkSecondary,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp)
                )
            }
            items(totals, key = { "${it.type}_${it.categoryId}" }) { item ->
                val cat = categoryMap[item.categoryId]
                val txType = TransactionType.fromName(item.type)
                val color = Color(cat?.colorHex ?: 0xFF2563EB)
                val ratio = if (grandTotal > 0L) item.totalCents.toFloat() / grandTotal.toFloat() else 0f
                val animatedRatio by animateFloatAsState(
                    targetValue = ratio.coerceIn(0f, 1f),
                    animationSpec = tween(durationMillis = 340, easing = FastOutSlowInEasing),
                    label = "rank_bar_ratio"
                )
                val pct = String.format("%.1f%%", ratio * 100f)
                val isSelected = highlightedCategoryId == (item.type to item.categoryId)
                val cardBg by animateColorAsState(
                    targetValue = if (isSelected) GlassPrimarySoft else GlassCardBg,
                    animationSpec = tween(200),
                    label = "rank_card_bg"
                )
                val cardBorder by animateColorAsState(
                    targetValue = if (isSelected) GlassPrimary else GlassCardBorder,
                    animationSpec = tween(200),
                    label = "rank_card_border"
                )

                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = cardBg),
                    border = BorderStroke(if (isSelected) 1.3.dp else 0.9.dp, cardBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateItem()
                        .clickable { highlightedCategoryId = if (isSelected) null else (item.type to item.categoryId) }
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = item.categoryName,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = InkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (statsFilter == BillTypeFilter.ALL) {
                                Spacer(Modifier.width(6.dp))
                                val (tagBg, tagFg) = when (txType) {
                                    TransactionType.INCOME -> Color(0xFFECFDF5) to IncomeGreen
                                    TransactionType.TRANSFER -> Color(0xFFF1F5F9) to TransferSlate
                                    TransactionType.EXPENSE -> GlassPrimarySoft to GlassPrimary
                                }
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = tagBg
                                ) {
                                    Text(
                                        text = txType.label,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = tagFg,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.width(6.dp))
                            Text("${item.count}笔 · $pct", fontSize = 12.sp, color = InkSecondary, modifier = Modifier.weight(1f))
                            FitMoney(
                                text = MoneyFormat.centsToDisplay(item.totalCents, txType),
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = when (txType) {
                                    TransactionType.INCOME -> IncomeGreen
                                    TransactionType.TRANSFER -> TransferSlate
                                    TransactionType.EXPENSE -> InkPrimary
                                }
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { animatedRatio },
                            color = color,
                            trackColor = color.copy(alpha = 0.14f),
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KpiMiniCard(
    title: String,
    value: String,
    valueColor: Color,
    highlighted: Boolean = false,
    onClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val bgColor by animateColorAsState(
        targetValue = if (highlighted) GlassPrimarySoft else GlassCardBg,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "kpi_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (highlighted) GlassPrimary.copy(alpha = 0.45f) else GlassCardBorder,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "kpi_border"
    )
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = bgColor,
        border = BorderStroke(if (highlighted) 1.2.dp else 1.dp, borderColor),
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(title, fontSize = 11.sp, color = InkSecondary)
            Spacer(Modifier.height(4.dp))
            FitMoney(
                text = value,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DonutChart(
    totals: List<StatsTotal>,
    categoryMap: Map<Long, CategoryEntity>,
    grandTotal: Long,
    highlightedCategoryId: Pair<String, Long>?,
    sweepProgress: Float = 1f,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.padding(12.dp)) {
        val baseStroke = 26.dp.toPx()
        val diameter = size.minDimension - baseStroke - 8.dp.toPx()
        val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
        val arcSize = Size(diameter, diameter)

        var startAngle = -90f
        totals.forEach { item ->
            val sweep = (item.totalCents.toFloat() / grandTotal.toFloat()) * 360f * sweepProgress
            val baseColor = Color(categoryMap[item.categoryId]?.colorHex ?: 0xFF2563EB)
            val isHighlighted = highlightedCategoryId == null || highlightedCategoryId == (item.type to item.categoryId)
            drawArc(
                color = if (isHighlighted) baseColor else baseColor.copy(alpha = 0.22f),
                startAngle = startAngle,
                sweepAngle = (sweep - 2f).coerceAtLeast(1f),
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(
                    width = if (highlightedCategoryId == (item.type to item.categoryId)) baseStroke + 5.dp.toPx() else baseStroke,
                    cap = StrokeCap.Butt
                )
            )
            startAngle += sweep
        }
    }
}

@Composable
private fun DailyBarChart(
    dailyCents: List<Long>,
    barColor: Color,
    growthProgress: Float = 1f,
    modifier: Modifier = Modifier
) {
    val maxVal = (dailyCents.maxOrNull() ?: 0L).coerceAtLeast(100L)
    Canvas(modifier = modifier) {
        val count = dailyCents.size.coerceAtLeast(1)
        val slotWidth = size.width / count
        val barWidth = (slotWidth * 0.62f).coerceAtLeast(2.dp.toPx())
        dailyCents.forEachIndexed { index, cents ->
            val ratio = (cents.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f) * growthProgress
            val barHeight = (size.height * ratio).coerceAtLeast(if (cents > 0) 5.dp.toPx() else 2.dp.toPx())
            val x = index * slotWidth + (slotWidth - barWidth) / 2f
            val y = size.height - barHeight
            drawRoundRect(
                color = if (cents > 0) barColor else GlassStrokeSoft,
                topLeft = Offset(x, y),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(6f, 6f)
            )
        }
    }
}
