package com.pocket.autoledger.ui.screens

import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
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
import com.pocket.autoledger.ui.theme.ExpenseRed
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
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.YearMonth
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
@Composable
internal fun FitMoney(
    text: String, fontSize: androidx.compose.ui.unit.TextUnit,
    fontWeight: FontWeight, color: Color, modifier: Modifier = Modifier,
    letterSpacing: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    maxLines: Int = 1, overflow: TextOverflow = TextOverflow.Clip
) {
    // Fast path: typical amounts (<= 10 chars) skip SubcomposeLayout + TextMeasurer completely for 120Hz scrolling!
    if (text.length <= 10) {
        Text(
            text = text,
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight,
            letterSpacing = letterSpacing,
            maxLines = maxLines,
            softWrap = false,
            overflow = overflow,
            modifier = modifier
        )
        return
    }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val style = androidx.compose.material3.LocalTextStyle.current.copy(
        fontSize = fontSize, fontWeight = fontWeight, letterSpacing = letterSpacing)
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val natural = measurer.measure(text, style = style, softWrap = false).size.width.coerceAtLeast(1)
        val ratio = (constraints.maxWidth.toFloat() / natural).coerceIn(0.01f, 1f)
        Text(text, color = color, style = style.copy(fontSize = fontSize * ratio),
            maxLines = maxLines, softWrap = false, overflow = overflow)
    }
}
@Composable
fun LedgerScreen(
    viewModel: MainViewModel,
    farmState: FarmUiState? = null,
    farmEnabled: Boolean = true,
    onOpenFarm: () -> Unit = {},
    onNavigateToTab: (Int) -> Unit = {},
    onOpenQuickAdd: () -> Unit = {},
    onOpenVoiceAi: () -> Unit = {},
    onOpenBookManager: () -> Unit = {},
    showHeaderAiShortcut: Boolean = false
) {
    val snap by viewModel.monthSnapshot.collectAsStateWithLifecycle()
    val (selectedMonth, monthlyTransactions, summary) = snap
    val activeBook by viewModel.activeBook.collectAsStateWithLifecycle()
    val isSyncingBook by viewModel.isSyncingBook.collectAsStateWithLifecycle()
    val searchRows by viewModel.displayedTransactions.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val ledgerFilter by viewModel.ledgerFilter.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val health by viewModel.permissionHealth.collectAsStateWithLifecycle()
val transactions = remember(searchRows, monthlyTransactions, searchQuery, ledgerFilter) {
    if (searchQuery.isNotBlank()) searchRows else monthlyTransactions.filter {
        ledgerFilter.txType == null || it.type == ledgerFilter.txType?.name
    }
}
    var showSearch by remember { mutableStateOf(false) }
    var editingTx by remember { mutableStateOf<TransactionEntity?>(null) }
    var openedSwipeTxId by remember { mutableStateOf<Long?>(null) }
    var longPressMenuTxId by remember { mutableStateOf<Long?>(null) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) viewModel.recognizeScreenshotUri(uri)
    }

    val categoryMap = remember(categories) { categories.associateBy { it.id } }
    val dayFmt = remember { SimpleDateFormat("yyyy年MM月dd日 EEEE", Locale.CHINA) }
    val pinnedFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA) }
    val subtotalSource = if (searchQuery.isBlank()) monthlyTransactions else searchRows
    val daySubtotalTextByLabel = remember(subtotalSource) {
        val byDay = subtotalSource.groupBy { dayFmt.format(Date(it.timestamp)) }
        byDay.mapValues { (_, rows) ->
            var exp = 0L
            var inc = 0L
            var oth = 0L
            for (r in rows) {
                when (r.type) {
                    TransactionType.EXPENSE.name -> exp += r.amountCents
                    TransactionType.INCOME.name -> inc += r.amountCents
                    TransactionType.TRANSFER.name -> oth += r.amountCents
                }
            }
            buildList {
                if (exp > 0) add("支 ¥${MoneyFormat.centsToYuanString(exp)}")
                if (inc > 0) add("收 ¥${MoneyFormat.centsToYuanString(inc)}")
                if (oth > 0) add("他 ¥${MoneyFormat.centsToYuanString(oth)}")
            }.joinToString(" · ")
        }
    }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    val pinnedItems = remember(transactions) {
        transactions.filter { it.isPinned }
    }
    val grouped = remember(transactions) {
        transactions.filterNot { it.isPinned }.groupBy { dayFmt.format(Date(it.timestamp)) }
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f, fill = false)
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
                                color = InkPrimary,
                                maxLines = 1,
                                softWrap = false
                            )
                            IconButton(onClick = { viewModel.nextMonth() }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Rounded.ChevronRight, contentDescription = "下月", tint = InkPrimary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                Spacer(Modifier.width(6.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val missingMust = countMissingRequiredAutoPermissions(settings, health)
                    val allReady = settings.autoLedgerEnabled && missingMust == 0
                    val pillBg = when {
                        !settings.autoLedgerEnabled -> Color(0xFFF1F5F9)
                        allReady -> Color(0xFFECFDF5)
                        else -> Color(0xFFFFFBEB)
                    }
                    val pillBorder = when {
                        !settings.autoLedgerEnabled -> Color(0xFFCBD5E1)
                        allReady -> Color(0xFFA7F3D0)
                        else -> Color(0xFFFDE68A)
                    }
                    val pillInk = when {
                        !settings.autoLedgerEnabled -> InkSecondary
                        allReady -> Color(0xFF047857)
                        else -> Color(0xFFB45309)
                    }
                    val dotColor = when {
                        !settings.autoLedgerEnabled -> InkSecondary
                        allReady -> IncomeGreen
                        else -> Color(0xFFD97706)
                    }
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = pillBg,
                        border = BorderStroke(0.9.dp, pillBorder),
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
                                    .background(dotColor)
                            )
                            Text(
                                text = when {
                                    !settings.autoLedgerEnabled -> "已暂停"
                                    allReady -> "无感守护中"
                                    else -> "缺 $missingMust 项必开"
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = pillInk,
                                maxLines = 1,
                                softWrap = false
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

        // Active Ledger Book Switcher & Shared WebDAV Sync Bar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (activeBook.isShared) GlassPrimarySoft else GlassCardBg,
                    border = BorderStroke(
                        width = 0.9.dp,
                        color = if (activeBook.isShared) GlassPrimary.copy(alpha = 0.35f) else GlassCardBorder
                    ),
                    modifier = Modifier.clickable(onClick = onOpenBookManager)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (activeBook.isShared) Icons.Rounded.Group else Icons.Rounded.Person,
                            contentDescription = "切换账本",
                            tint = if (activeBook.isShared) GlassPrimary else InkPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = activeBook.name,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (activeBook.isShared) GlassPrimary else InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (activeBook.isShared) {
                            Text(
                                text = "· 共享",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = GlassPrimary.copy(alpha = 0.85f),
                                maxLines = 1
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            tint = if (activeBook.isShared) GlassPrimary else InkSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                if (activeBook.isShared) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = GlassCardBg,
                        border = BorderStroke(0.9.dp, GlassCardBorder),
                        modifier = Modifier.clickable(enabled = !isSyncingBook) {
                            viewModel.syncSharedBook(activeBook.bookId, silent = false)
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (isSyncingBook) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 1.8.dp,
                                    color = GlassPrimary
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Sync,
                                    contentDescription = "立即同步",
                                    tint = GlassPrimary,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            Text(
                                text = if (isSyncingBook) "同步中…" else "立即同步",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = GlassPrimary
                            )
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = GlassCardBg,
                        border = BorderStroke(0.9.dp, GlassCardBorder),
                        modifier = Modifier.clickable(onClick = onOpenBookManager)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Group,
                                contentDescription = null,
                                tint = InkSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "多人共享",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = InkSecondary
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

        // Frosted Harvest Estate Gateway Banner ("前往农场") — preserved untouched
        if (farmEnabled && farmState != null) {
            item {
                FarmEntryBanner(
                    farmState = farmState,
                    onOpenFarm = onOpenFarm
                )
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
            // Pinned section at top of bill list
            if (pinnedItems.isNotEmpty()) {
                item(key = "header_pinned") {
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
                            Icon(Icons.Rounded.PushPin, contentDescription = null, tint = GlassPrimary, modifier = Modifier.size(13.dp))
                            Text("已置顶 (${pinnedItems.size})", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = GlassPrimary)
                        }
                        Text("左滑或长按可操作", fontSize = 11.sp, color = InkSecondary)
                    }
                }

                items(pinnedItems, key = { "pin_${it.id}" }, contentType = { "tx_row" }) { tx ->
                    val cat = categoryMap[tx.categoryId]
                    val timeStr = remember(tx.timestamp) { pinnedFmt.format(Date(tx.timestamp)) }
                    SwipeableTransactionCard(
                        tx = tx,
                        category = cat,
                        timeText = timeStr,
                        isOpened = openedSwipeTxId == tx.id,
                        showTopMenu = longPressMenuTxId == tx.id,
                        onOpenChange = { open ->
                            if (open) longPressMenuTxId = null
                            openedSwipeTxId = if (open) tx.id else if (openedSwipeTxId == tx.id) null else openedSwipeTxId
                        },
                        onTopMenuOpen = {
                            openedSwipeTxId = null
                            longPressMenuTxId = tx.id
                        },
                        onTopMenuDismiss = {
                            if (longPressMenuTxId == tx.id) longPressMenuTxId = null
                        },
                        onEdit = {
                            openedSwipeTxId = null
                            longPressMenuTxId = null
                            editingTx = tx
                        },
                        onTogglePin = {
                            openedSwipeTxId = null
                            longPressMenuTxId = null
                            viewModel.togglePinTransaction(tx)
                        },
                        onDelete = {
                            openedSwipeTxId = null
                            longPressMenuTxId = null
                            viewModel.deleteTransaction(tx)
                        }
                    )
                }
            }

            grouped.forEach { (dayLabel, dayItems) ->
                val daySubtotalText = daySubtotalTextByLabel[dayLabel].orEmpty()

                item(key = "header_$dayLabel", contentType = "day_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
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
                            text = daySubtotalText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = InkSecondary
                        )
                    }
                }

                items(dayItems, key = { it.id }, contentType = { "tx_row" }) { tx ->
                    val cat = categoryMap[tx.categoryId]
                    val timeStr = remember(tx.timestamp) { timeFmt.format(Date(tx.timestamp)) }
                    SwipeableTransactionCard(
                        tx = tx,
                        category = cat,
                        timeText = timeStr,
                        isOpened = openedSwipeTxId == tx.id,
                        showTopMenu = longPressMenuTxId == tx.id,
                        onOpenChange = { open ->
                            if (open) longPressMenuTxId = null
                            openedSwipeTxId = if (open) tx.id else if (openedSwipeTxId == tx.id) null else openedSwipeTxId
                        },
                        onTopMenuOpen = {
                            openedSwipeTxId = null
                            longPressMenuTxId = tx.id
                        },
                        onTopMenuDismiss = {
                            if (longPressMenuTxId == tx.id) longPressMenuTxId = null
                        },
                        onEdit = {
                            openedSwipeTxId = null
                            longPressMenuTxId = null
                            editingTx = tx
                        },
                        onTogglePin = {
                            openedSwipeTxId = null
                            longPressMenuTxId = null
                            viewModel.togglePinTransaction(tx)
                        },
                        onDelete = {
                            openedSwipeTxId = null
                            longPressMenuTxId = null
                            viewModel.deleteTransaction(tx)
                        }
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
    val boxModifier = Modifier
        .fillMaxWidth()
        .shadow(
            elevation = 6.dp,
            shape = shape,
            ambientColor = GlassPrimary.copy(alpha = 0.12f),
            spotColor = GlassPrimary.copy(alpha = 0.12f)
        )
        .clip(shape)
        .background(Brush.linearGradient(listOf(GlassSkyTop, Color.White, GlassSkyBottom)))
    Box(modifier = boxModifier) {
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
            FitMoney(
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
                    FitMoney(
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
                    FitMoney(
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
                    FitMoney(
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
private fun SwipeableTransactionCard(
    tx: TransactionEntity,
    category: CategoryEntity?,
    timeText: String,
    isOpened: Boolean,
    showTopMenu: Boolean,
    onOpenChange: (Boolean) -> Unit,
    onTopMenuOpen: () -> Unit,
    onTopMenuDismiss: () -> Unit,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val revealWidthDp = 186.dp
    val revealWidthPx = with(density) { revealWidthDp.toPx() }
    val offsetX = remember(tx.id) { Animatable(0f) }
    var isHolding by remember(tx.id) { mutableStateOf(false) }
    var menuOpenedAtMs by remember(tx.id) { mutableLongStateOf(0L) }
    val currentOnTopMenuOpen by rememberUpdatedState(onTopMenuOpen)
    val currentIsOpened by rememberUpdatedState(isOpened)

    val holdScale by animateFloatAsState(
        targetValue = if (isHolding) 0.985f else 1f,
        animationSpec = spring(dampingRatio = 1.0f, stiffness = 420f),
        label = "hold_scale"
    )

    LaunchedEffect(showTopMenu) {
        if (showTopMenu) {
            menuOpenedAtMs = SystemClock.uptimeMillis()
        }
    }

    LaunchedEffect(isOpened) {
        val target = if (isOpened) -revealWidthPx else 0f
        if (offsetX.value != target) {
            offsetX.animateTo(
                targetValue = target,
                animationSpec = spring(dampingRatio = 1.0f, stiffness = 420f)
            )
        }
    }

    Box(
        modifier = modifier.fillMaxWidth()
    ) {
        // Floating frosted 3-option capsule directly above the card on >= 1s long press
        if (showTopMenu) {
            val popupOffsetY = -with(density) { 54.dp.roundToPx() }
            Popup(
                alignment = Alignment.TopCenter,
                offset = IntOffset(0, popupOffsetY),
                onDismissRequest = {
                    // Ignore spurious ACTION_OUTSIDE fired while the triggering finger is still pressed
                    if (SystemClock.uptimeMillis() - menuOpenedAtMs > 350L) {
                        onTopMenuDismiss()
                    }
                },
                properties = PopupProperties(
                    focusable = true,
                    dismissOnBackPress = true,
                    dismissOnClickOutside = true,
                    clippingEnabled = false
                )
            ) {
                val popAnim = remember { Animatable(0f) }
                LaunchedEffect(Unit) {
                    popAnim.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(dampingRatio = 1.0f, stiffness = 520f)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color(0xFCFFFFFF),
                    border = BorderStroke(1.dp, Color(0xFFDCE7F5)),
                    shadowElevation = 12.dp,
                    modifier = Modifier.graphicsLayer {
                        alpha = popAnim.value.coerceIn(0f, 1f)
                        val s = 0.88f + 0.12f * popAnim.value
                        scaleX = s
                        scaleY = s
                        translationY = (1f - popAnim.value) * with(density) { 8.dp.toPx() }
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        TopPopupActionItem(
                            icon = Icons.Rounded.Edit,
                            label = "编辑",
                            tint = GlassPrimary,
                            onClick = onEdit
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(18.dp)
                                .background(GlassStrokeSoft)
                        )
                        TopPopupActionItem(
                            icon = Icons.Rounded.PushPin,
                            label = if (tx.isPinned) "取消置顶" else "置顶",
                            tint = if (tx.isPinned) Color(0xFFD97706) else Color(0xFF0284C7),
                            onClick = onTogglePin
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(18.dp)
                                .background(GlassStrokeSoft)
                        )
                        TopPopupActionItem(
                            icon = Icons.Rounded.DeleteOutline,
                            label = "删除",
                            tint = ExpenseRed,
                            onClick = onDelete
                        )
                    }
                }
            }
        }

        // Lazy-compose right-side 3 action buttons ONLY when card is actively swiped/opened!
        // Cuts per-row Composable nodes in HALF during normal vertical scrolling.
        val showSwipeActions by remember(tx.id) {
            derivedStateOf { currentIsOpened || offsetX.value < -1f }
        }
        if (showSwipeActions) {
            Box(
                modifier = Modifier.matchParentSize(),
                contentAlignment = Alignment.CenterEnd
            ) {
                Row(
                    modifier = Modifier
                        .width(revealWidthDp)
                        .fillMaxHeight()
                        .padding(start = 8.dp)
                        .graphicsLayer {
                            val progress = (-offsetX.value / revealWidthPx).coerceIn(0f, 1f)
                            alpha = (progress * 1.25f).coerceIn(0f, 1f)
                            val scale = 0.90f + 0.10f * progress
                            scaleX = scale
                            scaleY = scale
                        },
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SwipeActionTile(
                        icon = Icons.Rounded.Edit,
                        label = "编辑",
                        containerColor = GlassPrimary,
                        onClick = onEdit,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                    SwipeActionTile(
                        icon = Icons.Rounded.PushPin,
                        label = if (tx.isPinned) "取消" else "置顶",
                        containerColor = if (tx.isPinned) Color(0xFFD97706) else Color(0xFF0284C7),
                        onClick = onTogglePin,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                    SwipeActionTile(
                        icon = Icons.Rounded.DeleteOutline,
                        label = "删除",
                        containerColor = ExpenseRed,
                        onClick = onDelete,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                }
            }
        }

        // Foreground bill card:
        // - Must use lambda Modifier.offset { IntOffset(...) } so the card's touch hit-box actually moves
        //   left and exposes the 3 right-side buttons (编辑 / 置顶 / 删除) for direct clicks!
        // - Single tap: ignored when closed; closes smoothly when swiped open.
        // - Hold >= 1 second (only when NOT swiped open): blooms floating 3-option capsule above the card.
        TransactionRowCard(
            tx = tx,
            category = category,
            timeText = timeText,
            modifier = Modifier
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .pointerInput(tx.id) {
                    awaitEachGesture {
                        val down = awaitFirstDown(
                            requireUnconsumed = false,
                            pass = PointerEventPass.Initial
                        )
                        // Never start long-press timer when row is swiped open (prevents conflict with swipe actions)
                        if (currentIsOpened || offsetX.value < -4f) return@awaitEachGesture

                        val startPos = down.position
                        val slop = viewConfiguration.touchSlop * 1.5f

                        // Wait 140ms before setting isHolding=true so normal scroll touches NEVER trigger spring recomposition!
                        val movedBeforeHold = withTimeoutOrNull(140L) {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id }
                                if (change == null || !change.pressed) return@withTimeoutOrNull true
                                if (currentIsOpened || offsetX.value < -4f) return@withTimeoutOrNull true
                                if ((change.position - startPos).getDistance() > slop) return@withTimeoutOrNull true
                            }
                        }
                        if (movedBeforeHold == true) return@awaitEachGesture

                        isHolding = true
                        val endedEarly = try {
                            withTimeoutOrNull(860L) {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                    if (change == null || !change.pressed) {
                                        return@withTimeoutOrNull true
                                    }
                                    if (currentIsOpened || offsetX.value < -4f) {
                                        return@withTimeoutOrNull true
                                    }
                                    if ((change.position - startPos).getDistance() > slop) {
                                        return@withTimeoutOrNull true
                                    }
                                }
                            }
                        } finally {
                            isHolding = false
                        }

                        if (endedEarly == null && !currentIsOpened && offsetX.value > -4f) {
                            // Held still for a full 1000ms -> vibrate & open top frosted 3-action popup
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            currentOnTopMenuOpen()
                            // Swallow remaining move/up events of this held finger cleanly
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id }
                                if (change == null || !change.pressed) {
                                    change?.consume()
                                    break
                                }
                                change.consume()
                            }
                        }
                    }
                }
                .graphicsLayer {
                    scaleX = holdScale
                    scaleY = holdScale
                }
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { delta ->
                        scope.launch {
                            val next = (offsetX.value + delta).coerceIn(-revealWidthPx, 0f)
                            offsetX.snapTo(next)
                        }
                    },
                    onDragStopped = { velocity ->
                        val shouldOpen = offsetX.value < -revealWidthPx * 0.32f || velocity < -480f
                        onOpenChange(shouldOpen)
                        scope.launch {
                            offsetX.animateTo(
                                targetValue = if (shouldOpen) -revealWidthPx else 0f,
                                animationSpec = spring(dampingRatio = 1.0f, stiffness = 420f)
                            )
                        }
                    }
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    if (isOpened || offsetX.value < -2f) {
                        onOpenChange(false)
                        scope.launch {
                            offsetX.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(dampingRatio = 1.0f, stiffness = 420f)
                            )
                        }
                    }
                }
        )
    }
}

@Composable
private fun TopPopupActionItem(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = tint
        )
    }
}

@Composable
private fun SwipeActionTile(
    icon: ImageVector,
    label: String,
    containerColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = Color.White,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun TransactionRowCard(
    tx: TransactionEntity,
    category: CategoryEntity?,
    timeText: String,
    modifier: Modifier = Modifier
) {
    val txType = TransactionType.fromName(tx.type)
    val channel = PaymentChannel.fromName(tx.paymentChannel)
    val isOcr = tx.captureSource == CaptureSource.OCR.name
    val isScheduled = tx.captureSource == CaptureSource.SCHEDULED.name
    val isAuto = tx.captureSource != CaptureSource.MANUAL.name
    val iconColor = Color(category?.colorHex ?: 0xFF2563EB)

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = if (tx.isPinned) Color(0xF5FFFFFF) else GlassCardBg),
        border = BorderStroke(
            width = if (tx.isPinned) 1.1.dp else 0.9.dp,
            color = if (tx.isPinned) GlassPrimary.copy(alpha = 0.28f) else GlassCardBorder
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = modifier.fillMaxWidth()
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
                    if (tx.isPinned) {
                        Icon(
                            Icons.Rounded.PushPin,
                            contentDescription = "已置顶",
                            tint = GlassPrimary,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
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
                            when {
                                isScheduled -> Icons.Rounded.Schedule
                                isOcr -> Icons.Rounded.DocumentScanner
                                else -> Icons.Rounded.AutoAwesome
                            },
                            contentDescription = if (isScheduled) "定时记账" else "自动记账",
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
                            PaymentChannel.ALIPAY, PaymentChannel.QQ -> Color(0xFFE0F2FE)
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
                                PaymentChannel.ALIPAY, PaymentChannel.QQ -> Color(0xFF0284C7)
                                PaymentChannel.JD, PaymentChannel.PDD -> Color(0xFFE11D48)
                                PaymentChannel.TAOBAO, PaymentChannel.MEITUAN -> Color(0xFFD97706)
                                PaymentChannel.DOUYIN -> Color(0xFF7C3AED)
                                PaymentChannel.BANK, PaymentChannel.UNIONPAY -> Color(0xFF4338CA)
                                else -> GlassPrimary
                            },
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                    if (tx.memberName.isNotBlank()) {
                        Surface(
                            color = GlassPrimarySoft,
                            shape = RoundedCornerShape(7.dp)
                        ) {
                            Text(
                                text = tx.memberName,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = GlassPrimary,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Text(
                        text = buildString {
                            if (tx.isPinned) append("$timeText · ")
                            append(tx.categoryName)
                            if (tx.paymentMethod.isNotBlank()) append(" · ${tx.paymentMethod}")
                            if (!tx.isPinned) append(" · $timeText")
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

            Column(modifier = Modifier.widthIn(max = 144.dp), horizontalAlignment = Alignment.End) {
                FitMoney(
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
                    Text("其他 · 左滑改", fontSize = 9.sp, color = GlassPrimary)
                }
            }
        }
    }
}
