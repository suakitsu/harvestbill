package com.pocket.autoledger.ui.screens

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
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocket.autoledger.data.db.CategoryEntity
import com.pocket.autoledger.data.db.CategoryTotal
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.ui.MainViewModel
import com.pocket.autoledger.ui.components.GlassBrandLogo
import com.pocket.autoledger.ui.theme.GlassCardBg
import com.pocket.autoledger.ui.theme.GlassCardBorder
import com.pocket.autoledger.ui.theme.GlassPrimary
import com.pocket.autoledger.ui.theme.GlassPrimarySoft
import com.pocket.autoledger.ui.theme.GlassStrokeSoft
import com.pocket.autoledger.ui.theme.IncomeGreen
import com.pocket.autoledger.ui.theme.InkPrimary
import com.pocket.autoledger.ui.theme.InkSecondary
import java.time.Instant
import java.time.ZoneId

@Composable
fun StatsScreen(viewModel: MainViewModel) {
    val selectedMonth by viewModel.selectedMonth.collectAsState()
    val statsType by viewModel.statsType.collectAsState()
    val summary by viewModel.monthlySummary.collectAsState()
    val totals by viewModel.categoryTotals.collectAsState()
    val categories by viewModel.categories.collectAsState()
    val transactions by viewModel.monthlyTransactions.collectAsState()

    var highlightedCategoryId by remember(selectedMonth, statsType) { mutableStateOf<Long?>(null) }

    val categoryMap = remember(categories) { categories.associateBy { it.id } }
    val grandTotal = remember(totals) { totals.sumOf { it.totalCents } }

    val dailyTotals = remember(transactions, statsType, selectedMonth) {
        val daysInMonth = selectedMonth.lengthOfMonth()
        val arr = LongArray(daysInMonth)
        val zone = ZoneId.systemDefault()
        transactions.filter { it.type == statsType.name }.forEach { tx ->
            val day = Instant.ofEpochMilli(tx.timestamp).atZone(zone).dayOfMonth
            if (day in 1..daysInMonth) arr[day - 1] += tx.amountCents
        }
        arr.toList()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 122.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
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
                    color = GlassCardBg,
                    border = BorderStroke(1.dp, GlassCardBorder)
                ) {
                    Row(modifier = Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        listOf(TransactionType.EXPENSE to "支出", TransactionType.INCOME to "收入").forEach { (t, label) ->
                            val active = statsType == t
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(if (active) GlassPrimary else Color.Transparent)
                                    .clickable { viewModel.setStatsType(t) }
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 12.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = if (active) Color.White else InkSecondary
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KpiMiniCard("总支出", "¥${MoneyFormat.centsToYuanString(summary.expenseCents)}", InkPrimary, Modifier.weight(1f))
                KpiMiniCard("总收入", "¥${MoneyFormat.centsToYuanString(summary.incomeCents)}", IncomeGreen, Modifier.weight(1f))
                KpiMiniCard("月结余", "¥${MoneyFormat.centsToYuanString(summary.balanceCents)}", GlassPrimary, Modifier.weight(1f))
            }
        }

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
                        Text("${statsType.label}分类结构", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = InkPrimary)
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
                            Text("本月暂无${statsType.label}数据", fontSize = 13.sp, color = InkSecondary)
                        }
                    } else {
                        val focused = totals.firstOrNull { it.categoryId == highlightedCategoryId }
                        Box(modifier = Modifier.size(196.dp), contentAlignment = Alignment.Center) {
                            DonutChart(
                                totals = totals,
                                categoryMap = categoryMap,
                                grandTotal = grandTotal,
                                highlightedCategoryId = highlightedCategoryId,
                                modifier = Modifier.fillMaxSize()
                            )
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(focused?.categoryName ?: "总${statsType.label}", fontSize = 12.sp, color = InkSecondary)
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "¥${MoneyFormat.centsToYuanString(focused?.totalCents ?: grandTotal)}",
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (statsType == TransactionType.EXPENSE) InkPrimary else IncomeGreen
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = GlassCardBg),
                border = BorderStroke(1.dp, GlassCardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
                    Text("每日${statsType.label}趋势", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = InkPrimary)
                    Spacer(Modifier.height(14.dp))
                    DailyBarChart(
                        dailyCents = dailyTotals,
                        barColor = if (statsType == TransactionType.EXPENSE) GlassPrimary else IncomeGreen,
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
            items(totals, key = { it.categoryId }) { item ->
                val cat = categoryMap[item.categoryId]
                val color = Color(cat?.colorHex ?: 0xFF2563EB)
                val ratio = if (grandTotal > 0L) item.totalCents.toFloat() / grandTotal.toFloat() else 0f
                val pct = String.format("%.1f%%", ratio * 100f)
                val isSelected = highlightedCategoryId == item.categoryId

                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = if (isSelected) GlassPrimarySoft else GlassCardBg),
                    border = BorderStroke(if (isSelected) 1.3.dp else 0.9.dp, if (isSelected) GlassPrimary else GlassCardBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { highlightedCategoryId = if (isSelected) null else item.categoryId }
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                            Spacer(Modifier.width(8.dp))
                            Text(item.categoryName, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = InkPrimary)
                            Spacer(Modifier.width(6.dp))
                            Text("${item.count}笔 · $pct", fontSize = 12.sp, color = InkSecondary, modifier = Modifier.weight(1f))
                            Text("¥${MoneyFormat.centsToYuanString(item.totalCents)}", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = InkPrimary)
                        }
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { ratio.coerceIn(0f, 1f) },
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
private fun KpiMiniCard(title: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = GlassCardBg,
        border = BorderStroke(1.dp, GlassCardBorder),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
            Text(title, fontSize = 11.sp, color = InkSecondary)
            Spacer(Modifier.height(4.dp))
            Text(value, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = valueColor, maxLines = 1)
        }
    }
}

@Composable
private fun DonutChart(
    totals: List<CategoryTotal>,
    categoryMap: Map<Long, CategoryEntity>,
    grandTotal: Long,
    highlightedCategoryId: Long?,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.padding(12.dp)) {
        val baseStroke = 26.dp.toPx()
        val diameter = size.minDimension - baseStroke - 8.dp.toPx()
        val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
        val arcSize = Size(diameter, diameter)

        var startAngle = -90f
        totals.forEach { item ->
            val sweep = (item.totalCents.toFloat() / grandTotal.toFloat()) * 360f
            val baseColor = Color(categoryMap[item.categoryId]?.colorHex ?: 0xFF2563EB)
            val isHighlighted = highlightedCategoryId == null || highlightedCategoryId == item.categoryId
            drawArc(
                color = if (isHighlighted) baseColor else baseColor.copy(alpha = 0.22f),
                startAngle = startAngle,
                sweepAngle = (sweep - 2f).coerceAtLeast(1f),
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(
                    width = if (highlightedCategoryId == item.categoryId) baseStroke + 5.dp.toPx() else baseStroke,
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
    modifier: Modifier = Modifier
) {
    val maxVal = (dailyCents.maxOrNull() ?: 0L).coerceAtLeast(100L)
    Canvas(modifier = modifier) {
        val count = dailyCents.size.coerceAtLeast(1)
        val slotWidth = size.width / count
        val barWidth = (slotWidth * 0.62f).coerceAtLeast(2.dp.toPx())
        dailyCents.forEachIndexed { index, cents ->
            val ratio = (cents.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f)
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
