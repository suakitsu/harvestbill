package com.pocket.autoledger.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocket.autoledger.data.db.CategoryEntity
import com.pocket.autoledger.data.db.TransactionEntity
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.ui.theme.ExpenseRed
import com.pocket.autoledger.ui.theme.GlassCanvasBg
import com.pocket.autoledger.ui.theme.GlassCardSolid
import com.pocket.autoledger.ui.theme.GlassPrimary
import com.pocket.autoledger.ui.theme.GlassPrimarySoft
import com.pocket.autoledger.ui.theme.GlassStrokeSoft
import com.pocket.autoledger.ui.theme.IncomeGreen
import com.pocket.autoledger.ui.theme.InkPrimary
import com.pocket.autoledger.ui.theme.InkSecondary
import com.pocket.autoledger.ui.theme.TransferSlate
import com.pocket.autoledger.ui.theme.categoryIconForKey
import java.math.BigDecimal
import java.math.RoundingMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickRecordSheet(
    initialTx: TransactionEntity?,
    categories: List<CategoryEntity>,
    onDismiss: () -> Unit,
    onSave: (
        amountCents: Long,
        type: TransactionType,
        category: CategoryEntity,
        merchant: String,
        channel: PaymentChannel,
        paymentMethod: String,
        note: String,
        timestamp: Long
    ) -> Unit,
    onDelete: (() -> Unit)?,
    onSwitchToVoiceAi: (() -> Unit)? = null,
    onSwitchToOcr: (() -> Unit)? = null,
    onSwitchToScheduled: (() -> Unit)? = null,
    targetBookLabel: String? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var type by remember(initialTx?.id) {
        mutableStateOf(initialTx?.let { TransactionType.fromName(it.type) } ?: TransactionType.EXPENSE)
    }
    var expr by remember(initialTx?.id) {
        mutableStateOf(initialTx?.let { MoneyFormat.centsToYuanString(it.amountCents) } ?: "")
    }
    var merchant by remember(initialTx?.id) { mutableStateOf(initialTx?.merchant ?: "") }
    var note by remember(initialTx?.id) { mutableStateOf(initialTx?.note ?: "") }
    var channel by remember(initialTx?.id) {
        mutableStateOf(initialTx?.let { PaymentChannel.fromName(it.paymentChannel) } ?: PaymentChannel.WECHAT)
    }
    val paymentMethod = initialTx?.paymentMethod ?: ""

    val filteredCategories = remember(categories, type) {
        categories.filter { it.type == type.name }
    }
    var selectedCategoryId by remember(initialTx?.id, type) {
        mutableStateOf(initialTx?.categoryId)
    }
    val selectedCategory = filteredCategories.firstOrNull { it.id == selectedCategoryId }
        ?: filteredCategories.firstOrNull()

    val evaluatedCents = remember(expr) { evaluateExpressionToCents(expr) }
    val hasOperator = expr.drop(1).any { it == '+' || it == '-' }

    fun pressKey(key: String) {
        when (key) {
            "DEL" -> if (expr.isNotEmpty()) expr = expr.dropLast(1)
            "C" -> expr = ""
            "+", "-" -> {
                if (expr.isEmpty()) return
                val last = expr.last()
                expr = if (last == '+' || last == '-') expr.dropLast(1) + key else expr + key
            }
            "." -> {
                val currentNum = expr.substringAfterLast('+').substringAfterLast('-')
                if (!currentNum.contains('.')) {
                    expr += if (currentNum.isEmpty()) "0." else "."
                }
            }
            else -> {
                val currentNum = expr.substringAfterLast('+').substringAfterLast('-')
                val dotIdx = currentNum.indexOf('.')
                if (dotIdx >= 0) {
                    if (currentNum.length - dotIdx > 2) return
                } else {
                    if (currentNum.length >= 12) return
                }
                if (expr.length < 36) expr += key
            }
        }
    }

    val config = LocalConfiguration.current
    val keyHeight = if (config.screenHeightDp < 640) 42.dp else 48.dp

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = GlassCanvasBg
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Unified entry mode switcher (shown only when creating a new bill from the single "+" button)
            if (initialTx == null && (onSwitchToVoiceAi != null || onSwitchToOcr != null || onSwitchToScheduled != null)) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFFE2ECF8),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = GlassCardSolid,
                            shadowElevation = 1.dp,
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 8.dp, horizontal = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(Icons.Rounded.Edit, contentDescription = null, tint = GlassPrimary, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("手动", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = GlassPrimary, maxLines = 1, softWrap = false)
                            }
                        }
                        if (onSwitchToVoiceAi != null) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color.Transparent,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(onClick = onSwitchToVoiceAi)
                            ) {
                                Row(
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(Icons.Rounded.Mic, contentDescription = null, tint = InkSecondary, modifier = Modifier.size(13.dp))
                                    Spacer(Modifier.width(3.dp))
                                    Text("语音AI", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = InkSecondary, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                        if (onSwitchToOcr != null) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color.Transparent,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(onClick = onSwitchToOcr)
                            ) {
                                Row(
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(Icons.Rounded.DocumentScanner, contentDescription = null, tint = InkSecondary, modifier = Modifier.size(13.dp))
                                    Spacer(Modifier.width(3.dp))
                                    Text("识图", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = InkSecondary, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                        if (onSwitchToScheduled != null) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color.Transparent,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(onClick = onSwitchToScheduled)
                            ) {
                                Row(
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(Icons.Rounded.Schedule, contentDescription = null, tint = InkSecondary, modifier = Modifier.size(13.dp))
                                    Spacer(Modifier.width(3.dp))
                                    Text("定时", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = InkSecondary, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
            }

            if (initialTx == null && !targetBookLabel.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = GlassPrimarySoft,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Group,
                            contentDescription = null,
                            tint = GlassPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "本次记账将同步至共享账本：$targetBookLabel",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = GlassPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassBrandLogo(size = 34.dp)
                Spacer(Modifier.width(10.dp))
                GlassSegmentedControl(
                    items = TransactionType.entries,
                    selectedItem = type,
                    labelProvider = { it.label },
                    activeColorProvider = { t ->
                        when (t) {
                            TransactionType.INCOME -> IncomeGreen
                            TransactionType.TRANSFER -> TransferSlate
                            TransactionType.EXPENSE -> GlassPrimary
                        }
                    },
                    onSelect = { type = it },
                    height = 38.dp,
                    containerColor = GlassCardSolid,
                    borderColor = GlassStrokeSoft,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f)
                )
                if (onDelete != null) {
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Rounded.Delete, contentDescription = "删除", tint = ExpenseRed)
                    }
                }
            }

            // 4-Column Category Grid with directional cushioned slide + fade transition
            AnimatedContent(
                targetState = type,
                transitionSpec = {
                    val forward = targetState.ordinal >= initialState.ordinal
                    val enterSlide = slideInHorizontally(
                        animationSpec = tween(220, easing = FastOutSlowInEasing)
                    ) { w -> if (forward) w / 6 else -w / 6 }
                    val exitSlide = slideOutHorizontally(
                        animationSpec = tween(180, easing = FastOutSlowInEasing)
                    ) { w -> if (forward) -w / 8 else w / 8 }
                    (enterSlide + fadeIn(tween(200))) togetherWith (exitSlide + fadeOut(tween(140)))
                },
                label = "quick_record_category_grid"
            ) { activeType ->
                val gridCats = remember(categories, activeType) {
                    categories.filter { it.type == activeType.name }
                }
                val rows = gridCats.chunked(4)
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    rows.forEach { rowCats ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            rowCats.forEach { cat ->
                                val selected = selectedCategory?.id == cat.id
                                val catColor = Color(cat.colorHex)
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(15.dp))
                                        .background(if (selected) GlassPrimarySoft else GlassCardSolid)
                                        .border(
                                            width = if (selected) 1.5.dp else 0.8.dp,
                                            color = if (selected) GlassPrimary else GlassStrokeSoft,
                                            shape = RoundedCornerShape(15.dp)
                                        )
                                        .clickable { selectedCategoryId = cat.id }
                                        .padding(vertical = 8.dp, horizontal = 3.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Icon(
                                        imageVector = categoryIconForKey(cat.iconKey),
                                        contentDescription = cat.name,
                                        tint = if (selected) GlassPrimary else catColor,
                                        modifier = Modifier.size(19.dp)
                                    )
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = cat.name,
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selected) GlassPrimary else InkSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            repeat(4 - rowCats.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }

            // Amount + Merchant/Note + Channel strip
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = GlassCardSolid,
                border = BorderStroke(1.dp, GlassStrokeSoft),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = selectedCategory?.name ?: "选择分类",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = GlassPrimary
                        )
                        Text(
                            text = if (expr.isEmpty()) "¥ 0.00" else "¥ $expr",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = InkPrimary
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = merchant,
                            onValueChange = { merchant = it },
                            placeholder = { Text("商户名（如瑞幸）", fontSize = 12.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = note,
                            onValueChange = { note = it },
                            placeholder = { Text("备注（可选）", fontSize = 12.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            PaymentChannel.WECHAT,
                            PaymentChannel.ALIPAY,
                            PaymentChannel.QQ,
                            PaymentChannel.JD,
                            PaymentChannel.MEITUAN,
                            PaymentChannel.TAOBAO,
                            PaymentChannel.DOUYIN,
                            PaymentChannel.BANK,
                            PaymentChannel.MANUAL
                        ).forEach { ch ->
                            val picked = channel == ch
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (picked) GlassPrimarySoft else GlassCanvasBg,
                                border = BorderStroke(0.8.dp, if (picked) GlassPrimary else GlassStrokeSoft),
                                modifier = Modifier.clickable { channel = ch }
                            ) {
                                Text(
                                    text = ch.shortLabel,
                                    fontSize = 11.sp,
                                    fontWeight = if (picked) FontWeight.Bold else FontWeight.Normal,
                                    color = if (picked) GlassPrimary else InkSecondary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Calculator Keypad
            val keyRows = listOf(
                listOf("7", "8", "9", "DEL"),
                listOf("4", "5", "6", "+"),
                listOf("1", "2", "3", "-"),
                listOf("C", "0", ".", "DONE")
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                keyRows.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        row.forEach { key ->
                            val isDone = key == "DONE"
                            val isOp = key in setOf("+", "-", "DEL", "C")
                            val bgColor = when {
                                isDone -> GlassPrimary
                                isOp -> GlassPrimarySoft
                                else -> GlassCardSolid
                            }
                            Surface(
                                shape = RoundedCornerShape(15.dp),
                                color = bgColor,
                                border = BorderStroke(0.8.dp, if (isDone) GlassPrimary else GlassStrokeSoft),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(keyHeight)
                                    .clickable {
                                        if (isDone) {
                                            if (hasOperator) {
                                                val res = evaluateExpressionToCents(expr)
                                                if (res != null) expr = MoneyFormat.centsToYuanString(res)
                                            } else {
                                                val cents = evaluatedCents ?: return@clickable
                                                val cat = selectedCategory ?: return@clickable
                                                onSave(
                                                    cents,
                                                    type,
                                                    cat,
                                                    merchant.trim(),
                                                    channel,
                                                    paymentMethod.trim(),
                                                    note.trim(),
                                                    initialTx?.timestamp ?: System.currentTimeMillis()
                                                )
                                            }
                                        } else {
                                            pressKey(key)
                                        }
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    when (key) {
                                        "DEL" -> Icon(
                                            Icons.AutoMirrored.Rounded.Backspace,
                                            contentDescription = "删除",
                                            tint = InkPrimary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        "DONE" -> Text(
                                            text = if (hasOperator) "=" else "完成",
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                        else -> Text(
                                            text = key,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = InkPrimary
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
private val completeAmountExpression = Regex("""[0-9]+(?:\.[0-9]{1,2})?(?:[+-][0-9]+(?:\.[0-9]{1,2})?)*""")
private fun evaluateExpressionToCents(expr: String): Long? {
    val clean = expr.trim()
    if (!completeAmountExpression.matches(clean)) return null
    var total = BigDecimal.ZERO
    var currentSign = 1
    val token = StringBuilder()

    fun flush() {
        if (token.isNotEmpty()) {
            val v = runCatching { BigDecimal(token.toString()) }.getOrNull() ?: return
            total = if (currentSign >= 0) total.add(v) else total.subtract(v)
            token.clear()
        }
    }

    for (ch in clean) {
        when (ch) {
            '+' -> {
                flush()
                currentSign = 1
            }
            '-' -> {
                flush()
                currentSign = -1
            }
            else -> token.append(ch)
        }
    }
    flush()
    if (total.signum() <= 0 || total > MoneyFormat.MAX_YUAN) return null
    return runCatching {
        total.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
    }.getOrNull()?.takeIf { it in 1L..MoneyFormat.MAX_AMOUNT_CENTS }
}
