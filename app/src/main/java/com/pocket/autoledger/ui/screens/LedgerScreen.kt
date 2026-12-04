package com.pocket.autoledger.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocket.autoledger.data.db.CategoryEntity
import com.pocket.autoledger.data.db.TransactionEntity
import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.farm.ui.FarmUiState
import com.pocket.autoledger.ui.BillTypeFilter
import com.pocket.autoledger.ui.MainViewModel
import com.pocket.autoledger.ui.components.GlassBrandLogo
import com.pocket.autoledger.ui.components.GlassSegmentedControl
import com.pocket.autoledger.ui.components.QuickRecordSheet
import com.pocket.autoledger.ui.theme.GlassAccent
import com.pocket.autoledger.ui.theme.GlassCardBg
import com.pocket.autoledger.ui.theme.GlassCardBorder
import com.pocket.autoledger.ui.theme.GlassPrimary
import com.pocket.autoledger.ui.theme.GlassPrimarySoft
import com.pocket.autoledger.ui.theme.GlassSkyBottom
import com.pocket.autoledger.ui.theme.GlassSkyTop
import com.pocket.autoledger.ui.theme.GlassStrokeSoft
import com.pocket.autoledger.ui.theme.IncomeGreen
import com.pocket.autoledger.ui.theme.InkPrimary
import com.pocket.autoledger.ui.theme.InkSecondary
import com.pocket.autoledger.ui.theme.TransferSlate
import com.pocket.autoledger.ui.theme.categoryIconForKey
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.YearMonth
import java.util.Date
import java.util.Locale

@Composable
fun LedgerScreen(
    viewModel: MainViewModel,
    farmState: FarmUiState? = null,
    farmEnabled: Boolean = true,
    onOpenFarm: () -> Unit = {},
    onNavigateToTab: (Int) -> Unit = {},
    onOpenQuickAdd: () -> Unit = {}
) {
    val selectedMonth by viewModel.selectedMonth.collectAsState()
    val summary by viewModel.monthlySummary.collectAsState()
    val monthlyTransactions by viewModel.monthlyTransactions.collectAsState()
    val transactions by viewModel.displayedTransactions.collectAsState()
    val ledgerFilter by viewModel.ledgerFilter.collectAsState()
    val categories by viewModel.categories.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val health by viewModel.permissionHealth.collectAsState()

    var showSearch by remember { mutableStateOf(false) }
    var editingTx by remember { mutableStateOf<TransactionEntity?>(null) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) viewModel.recognizeScreenshotUri(uri)
    }

    val categoryMap = remember(categories) { categories.associateBy { it.id } }
    val dayFmt = remember { SimpleDateFormat("MM月dd日 EEEE", Locale.CHINA) }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    val grouped = remember(transactions) {
        transactions.groupBy { dayFmt.format(Date(it.timestamp)) }
    }

    val elapsedDays = remember(selectedMonth) {
        val nowYm = YearMonth.now()
        when {
            selectedMonth == nowYm -> LocalDate.now().dayOfMonth.coerceAtLeast(1)
            selectedMonth.isBefore(nowYm) -> selectedMonth.lengthOfMonth()
            else -> 1
        }
    }
    val dailyAvgCents = summary.expenseCents / elapsedDays

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 122.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header: Brand Logo + Month Selector + Live Auto-Guard Pill + Search
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlassBrandLogo(size = 34.dp)
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = GlassCardBg,
                        border = BorderStroke(1.dp, GlassCardBorder)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 3.dp, vertical = 2.dp)
                        ) {
                            IconButton(onClick = { viewModel.prevMonth() }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Rounded.ChevronLeft, contentDescription = "上月", tint = InkPrimary, modifier = Modifier.size(18.dp))
                            }
                            Text(
                                text = "${selectedMonth.year}年${selectedMonth.monthValue}月",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = InkPrimary
                            )
                            IconButton(onClick = { viewModel.nextMonth() }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Rounded.ChevronRight, contentDescription = "下月", tint = InkPrimary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    val alive = health.accessibilityConnected
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = if (alive) Color(0xFFECFDF5) else GlassPrimarySoft,
                        border = BorderStroke(0.9.dp, if (alive) Color(0xFFA7F3D0) else GlassCardBorder),
                        modifier = Modifier.clickable { onNavigateToTab(2) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (alive) IncomeGreen else GlassPrimary)
                            )
                            Text(
                                text = if (alive) "自动守护中" else "去开启自动",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (alive) Color(0xFF047857) else GlassPrimary
                            )
                        }
                    }

                    Surface(
                        shape = CircleShape,
                        color = GlassCardBg,
                        border = BorderStroke(1.dp, GlassCardBorder),
                        modifier = Modifier
                            .size(34.dp)
                            .clickable {
                                showSearch = !showSearch
                                if (!showSearch) viewModel.setSearchQuery("")
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                if (showSearch) Icons.Rounded.Close else Icons.Rounded.Search,
                                contentDescription = "搜索",
                                modifier = Modifier.size(17.dp),
                                tint = InkPrimary
                            )
                        }
                    }
                }
            }
        }

        if (showSearch) {
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { viewModel.setSearchQuery(it) },
                    placeholder = { Text("搜索商户、分类或备注…") },
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Frosted Liquid-Glass Hero Card
        item {
            FrostedHeroCard(
                expenseCents = summary.expenseCents,
                incomeCents = summary.incomeCents,
                otherCents = summary.otherCents,
                balanceCents = summary.balanceCents,
                dailyAvgCents = dailyAvgCents,
                txCount = monthlyTransactions.size,
                onTapSummary = { onNavigateToTab(1) }
            )
        }

        // Frosted Harvest Estate Gateway Banner ("前往农场")
        if (farmEnabled && farmState != null) {
            item {
                FarmEntryBanner(
                    farmState = farmState,
                    onOpenFarm = onOpenFarm
                )
            }
        }

        // Dual Action Strip: Offline Screenshot OCR + Quick Record
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = GlassCardBg,
                    border = BorderStroke(1.dp, GlassCardBorder),
                    modifier = Modifier
                        .weight(1f)
                        .clickable { imagePicker.launch("image/*") }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Rounded.DocumentScanner, contentDescription = null, tint = GlassPrimary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("识图记账", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = InkPrimary)
                    }
                }

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = GlassPrimary,
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onOpenQuickAdd)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("快速记一笔", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
                    }
                }
            }
        }

        // 4-Way Silky Gliding Pill Filter Bar: 全部 / 收入 / 支出 / 其他
        item {
            GlassSegmentedControl(
                items = BillTypeFilter.entries,
                selectedItem = ledgerFilter,
                labelProvider = { it.label },
                activeColorProvider = { filter ->
                    when (filter) {
                        BillTypeFilter.INCOME -> IncomeGreen
                        BillTypeFilter.OTHER -> TransferSlate
                        else -> GlassPrimary
                    }
                },
                onSelect = { viewModel.setLedgerFilter(it) },
                height = 38.dp,
                fontSize = 12.sp
            )
        }

        if (transactions.isEmpty()) {
            item(key = "empty_ledger_${ledgerFilter.name}") {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = GlassCardBg),
                    border = BorderStroke(1.dp, GlassCardBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateItem()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 36.dp, horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        GlassBrandLogo(size = 52.dp)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = when {
                                searchQuery.isNotBlank() -> "没有找到匹配的账单"
                                ledgerFilter != BillTypeFilter.ALL -> "本月暂无「${ledgerFilter.label}」记录"
                                else -> "本月暂无账单记录"
                            },
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = InkPrimary
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            text = "点击底部中央「+」快速记一笔，或前往「自动」页开启微信/支付宝/京东/美团自动记账",
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                            color = InkSecondary,
                            lineHeight = 18.sp
                        )
                    }
                }
            }
        } else {
            grouped.forEach { (dayLabel, dayItems) ->
                val dayExpense = dayItems
                    .filter { it.type == TransactionType.EXPENSE.name }
                    .sumOf { it.amountCents }
                val dayIncome = dayItems
                    .filter { it.type == TransactionType.INCOME.name }
                    .sumOf { it.amountCents }
                val dayOther = dayItems
                    .filter { it.type == TransactionType.TRANSFER.name }
                    .sumOf { it.amountCents }

                item(key = "header_$dayLabel") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItem()
                            .padding(top = 4.dp, bottom = 1.dp, start = 4.dp, end = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(Icons.Rounded.CalendarToday, contentDescription = null, tint = InkSecondary, modifier = Modifier.size(12.dp))
                            Text(dayLabel, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = InkSecondary)
                        }
                        Text(
                            text = buildList {
                                if (dayExpense > 0) add("支 ¥${MoneyFormat.centsToYuanString(dayExpense)}")
                                if (dayIncome > 0) add("收 ¥${MoneyFormat.centsToYuanString(dayIncome)}")
                                if (dayOther > 0) add("他 ¥${MoneyFormat.centsToYuanString(dayOther)}")
                            }.joinToString(" · "),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = InkSecondary
                        )
                    }
                }

                items(dayItems, key = { it.id }) { tx ->
                    val cat = categoryMap[tx.categoryId]
                    TransactionRowCard(
                        tx = tx,
                        category = cat,
                        timeText = timeFmt.format(Date(tx.timestamp)),
                        onClick = { editingTx = tx },
                        modifier = Modifier.animateItem()
                    )
                }
            }
        }
    }

    editingTx?.let { tx ->
        QuickRecordSheet(
            initialTx = tx,
            categories = categories,
            onDismiss = { editingTx = null },
            onSave = { amountCents, type, cat, merchant, channel, method, note, ts ->
                viewModel.saveTransaction(tx.id, amountCents, type, cat, merchant, channel, method, note, ts)
                editingTx = null
            },
            onDelete = {
                viewModel.deleteTransaction(tx)
                editingTx = null
            }
        )
    }
}

@Composable
private fun FarmEntryBanner(
    farmState: FarmUiState,
    onOpenFarm: () -> Unit
) {
    val shape = RoundedCornerShape(22.dp)
    val subtitle = when {
        farmState.matureCount > 0 ->
            "${farmState.profile.coins} 丰收币 · ${farmState.profile.dew} 晨露 · ${farmState.matureCount} 块作物待收获"
        farmState.canSettleYesterday ->
            "${farmState.profile.coins} 丰收币 · 昨日省钱结余可领取"
        else ->
            "${farmState.profile.coins} 丰收币 · ${farmState.profile.dew} 晨露 · ${farmState.weather.label}"
    }

    Surface(
        shape = shape,
        color = Color.Transparent,
        border = BorderStroke(1.dp, GlassCardBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xE8ECFDF5), Color(0xEBFFFFFF), Color(0xE8E0F2FE))
                )
            )
            .clickable(onClick = onOpenFarm)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF34D399), IncomeGreen))),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Eco, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("丰收庄园", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = InkPrimary)
                        if (farmState.hasAttentionDot) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(IncomeGreen)
                            )
                        }
                    }
                    Text(subtitle, fontSize = 11.sp, color = InkSecondary, maxLines = 1)
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = IncomeGreen,
                shadowElevation = 3.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text("前往农场", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}

@Composable
private fun FrostedHeroCard(
    expenseCents: Long,
    incomeCents: Long,
    otherCents: Long,
    balanceCents: Long,
    dailyAvgCents: Long,
    txCount: Int,
    onTapSummary: () -> Unit
) {
    val shape = RoundedCornerShape(28.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 14.dp,
                shape = shape,
                ambientColor = GlassPrimary.copy(alpha = 0.14f),
                spotColor = GlassPrimary.copy(alpha = 0.14f)
            )
            .clip(shape)
            .background(Brush.linearGradient(listOf(GlassSkyTop, Color.White, GlassSkyBottom)))
    ) {
        Box(
            modifier = Modifier
                .size(160.dp)
                .align(Alignment.TopEnd)
                .offset(x = 36.dp, y = (-40).dp)
                .clip(CircleShape)
                .background(GlassPrimary.copy(alpha = 0.14f))
        )
        Box(
            modifier = Modifier
                .size(120.dp)
                .align(Alignment.BottomStart)
                .offset(x = (-30).dp, y = 30.dp)
                .clip(CircleShape)
                .background(GlassAccent.copy(alpha = 0.14f))
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.72f), Color.White.copy(alpha = 0.90f))
                    )
                )
                .border(
                    width = 1.2.dp,
                    brush = Brush.verticalGradient(listOf(Color.White, GlassPrimary.copy(alpha = 0.16f))),
                    shape = shape
                )
                .clickable(onClick = onTapSummary)
                .padding(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("本月总支出", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = InkSecondary)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = GlassPrimarySoft,
                    border = BorderStroke(0.6.dp, Color.White)
                ) {
                    Text(
                        text = "日均 ¥${MoneyFormat.centsToYuanString(dailyAvgCents)} · ${txCount}笔",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = GlassPrimary,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                text = "¥${MoneyFormat.centsToYuanString(expenseCents)}",
                fontSize = 35.sp,
                fontWeight = FontWeight.Bold,
                color = InkPrimary,
                letterSpacing = (-0.8).sp
            )

            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = 0.78f))
                        .border(0.8.dp, Color.White, RoundedCornerShape(16.dp))
                        .padding(horizontal = 11.dp, vertical = 10.dp)
                ) {
                    Text("本月收入", fontSize = 11.sp, color = InkSecondary)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "+¥${MoneyFormat.centsToYuanString(incomeCents)}",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = IncomeGreen,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = 0.78f))
                        .border(0.8.dp, Color.White, RoundedCornerShape(16.dp))
                        .padding(horizontal = 11.dp, vertical = 10.dp)
                ) {
                    Text("其他记录", fontSize = 11.sp, color = InkSecondary)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "¥${MoneyFormat.centsToYuanString(otherCents)}",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = TransferSlate,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = 0.78f))
                        .border(0.8.dp, Color.White, RoundedCornerShape(16.dp))
                        .padding(horizontal = 11.dp, vertical = 10.dp)
                ) {
                    Text("本月结余", fontSize = 11.sp, color = InkSecondary)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "¥${MoneyFormat.centsToYuanString(balanceCents)}",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = GlassPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun TransactionRowCard(
    tx: TransactionEntity,
    category: CategoryEntity?,
    timeText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val txType = TransactionType.fromName(tx.type)
    val channel = PaymentChannel.fromName(tx.paymentChannel)
    val isOcr = tx.captureSource == CaptureSource.OCR.name
    val isAuto = tx.captureSource != CaptureSource.MANUAL.name
    val iconColor = Color(category?.colorHex ?: 0xFF2563EB)

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = GlassCardBg),
        border = BorderStroke(0.9.dp, GlassCardBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(iconColor.copy(alpha = 0.12f))
                    .border(0.7.dp, iconColor.copy(alpha = 0.22f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = categoryIconForKey(category?.iconKey ?: "more_horiz"),
                    contentDescription = tx.categoryName,
                    tint = iconColor,
                    modifier = Modifier.size(22.dp)
                )
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = tx.merchant.ifBlank { tx.categoryName },
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        color = InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isAuto) {
                        Spacer(Modifier.width(5.dp))
                        Icon(
                            if (isOcr) Icons.Rounded.DocumentScanner else Icons.Rounded.AutoAwesome,
                            contentDescription = "自动记账",
                            tint = GlassPrimary,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = when (channel) {
                            PaymentChannel.WECHAT -> Color(0xFFDCFCE7)
                            PaymentChannel.ALIPAY -> Color(0xFFE0F2FE)
                            PaymentChannel.JD, PaymentChannel.PDD -> Color(0xFFFFE4E6)
                            PaymentChannel.TAOBAO, PaymentChannel.MEITUAN -> Color(0xFFFEF3C7)
                            PaymentChannel.DOUYIN -> Color(0xFFEDE9FE)
                            PaymentChannel.BANK, PaymentChannel.UNIONPAY -> Color(0xFFE0E7FF)
                            else -> GlassPrimarySoft
                        },
                        shape = RoundedCornerShape(7.dp)
                    ) {
                        Text(
                            text = channel.shortLabel,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = when (channel) {
                                PaymentChannel.WECHAT -> Color(0xFF15803D)
                                PaymentChannel.ALIPAY -> Color(0xFF0284C7)
                                PaymentChannel.JD, PaymentChannel.PDD -> Color(0xFFE11D48)
                                PaymentChannel.TAOBAO, PaymentChannel.MEITUAN -> Color(0xFFD97706)
                                PaymentChannel.DOUYIN -> Color(0xFF7C3AED)
                                PaymentChannel.BANK, PaymentChannel.UNIONPAY -> Color(0xFF4338CA)
                                else -> GlassPrimary
                            },
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                    Text(
                        text = buildString {
                            append(tx.categoryName)
                            if (tx.paymentMethod.isNotBlank()) append(" · ${tx.paymentMethod}")
                            append(" · $timeText")
                        },
                        fontSize = 11.sp,
                        color = InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (tx.note.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(Icons.Rounded.EditNote, contentDescription = null, tint = InkSecondary, modifier = Modifier.size(12.dp))
                        Text(tx.note, fontSize = 11.sp, color = InkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            Spacer(Modifier.width(8.dp))

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = MoneyFormat.centsToDisplay(tx.amountCents, txType),
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = when (txType) {
                        TransactionType.EXPENSE -> InkPrimary
                        TransactionType.INCOME -> IncomeGreen
                        TransactionType.TRANSFER -> TransferSlate
                    }
                )
                if (txType == TransactionType.TRANSFER) {
                    Text("其他 · 点此改", fontSize = 9.sp, color = GlassPrimary)
                }
            }
        }
    }
}
