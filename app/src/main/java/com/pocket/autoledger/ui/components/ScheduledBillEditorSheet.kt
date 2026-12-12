package com.pocket.autoledger.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocket.autoledger.data.db.CategoryEntity
import com.pocket.autoledger.data.db.ScheduledBillEntity
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.ScheduleFrequency
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.service.ScheduledBillPlanner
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
import java.time.LocalDate

data class ScheduledBillPreset(
    val label: String,
    val title: String,
    val amountYuan: String,
    val type: TransactionType,
    val preferredCategoryName: String,
    val channel: PaymentChannel,
    val frequency: ScheduleFrequency,
    val weekdaysMask: Int = 1,
    val dayOfMonth: Int = 1,
    val hour: Int,
    val minute: Int,
    val note: String
)

val DEFAULT_SCHEDULED_PRESETS = listOf(
    ScheduledBillPreset(
        label = "每天小荷包",
        title = "转入支付宝小荷包",
        amountYuan = "20",
        type = TransactionType.TRANSFER,
        preferredCategoryName = "转账划转",
        channel = PaymentChannel.ALIPAY,
        frequency = ScheduleFrequency.DAILY,
        hour = 8,
        minute = 0,
        note = "每日定时转入小荷包"
    ),
    ScheduledBillPreset(
        label = "每天零钱通",
        title = "转入微信零钱通",
        amountYuan = "30",
        type = TransactionType.TRANSFER,
        preferredCategoryName = "转账划转",
        channel = PaymentChannel.WECHAT,
        frequency = ScheduleFrequency.DAILY,
        hour = 9,
        minute = 0,
        note = "每日定时攒钱"
    ),
    ScheduledBillPreset(
        label = "工作日通勤",
        title = "工作日通勤",
        amountYuan = "10",
        type = TransactionType.EXPENSE,
        preferredCategoryName = "交通出行",
        channel = PaymentChannel.ALIPAY,
        frequency = ScheduleFrequency.WEEKLY,
        weekdaysMask = ScheduledBillPlanner.WEEKDAYS_WORKDAYS_MASK,
        hour = 8,
        minute = 30,
        note = "工作日定时通勤扣款"
    ),
    ScheduledBillPreset(
        label = "每月房租",
        title = "每月房租",
        amountYuan = "2000",
        type = TransactionType.EXPENSE,
        preferredCategoryName = "居家水电",
        channel = PaymentChannel.BANK,
        frequency = ScheduleFrequency.MONTHLY,
        dayOfMonth = 1,
        hour = 9,
        minute = 0,
        note = "每月定时房租支出"
    ),
    ScheduledBillPreset(
        label = "每月工资",
        title = "每月工资到账",
        amountYuan = "8000",
        type = TransactionType.INCOME,
        preferredCategoryName = "工资薪酬",
        channel = PaymentChannel.BANK,
        frequency = ScheduleFrequency.MONTHLY,
        dayOfMonth = 15,
        hour = 10,
        minute = 0,
        note = "每月定时薪资入账"
    )
)

private val SCHEDULED_CHANNEL_OPTIONS = listOf(
    PaymentChannel.ALIPAY,
    PaymentChannel.WECHAT,
    PaymentChannel.BANK,
    PaymentChannel.UNIONPAY,
    PaymentChannel.MANUAL,
    PaymentChannel.OTHER
)

private val QUICK_TIME_SLOTS = listOf(
    7 to 30,
    8 to 0,
    9 to 0,
    12 to 0,
    20 to 0,
    22 to 0
)

private val WEEKDAY_BUTTONS = listOf(
    1 to "一",
    2 to "二",
    3 to "三",
    4 to "四",
    5 to "五",
    6 to "六",
    7 to "日"
)

private val QUICK_MONTH_DAYS = listOf(1, 5, 10, 15, 20, 25, 31)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ScheduledBillEditorSheet(
    initialItem: ScheduledBillEntity?,
    initialPreset: ScheduledBillPreset? = null,
    categories: List<CategoryEntity>,
    onDismiss: () -> Unit,
    onSave: (
        existingId: Long?,
        title: String,
        amountCents: Long,
        type: TransactionType,
        category: CategoryEntity,
        channel: PaymentChannel,
        note: String,
        frequency: ScheduleFrequency,
        weekdaysMask: Int,
        dayOfMonth: Int,
        hour: Int,
        minute: Int,
        enabled: Boolean
    ) -> Unit,
    onRunNow: ((ScheduledBillEntity) -> Unit)? = null,
    onDelete: ((ScheduledBillEntity) -> Unit)? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isEditing = initialItem != null
    val today = remember { LocalDate.now() }

    var type by remember(initialItem?.id, initialPreset?.label) {
        mutableStateOf(
            initialItem?.let { TransactionType.fromName(it.type) }
                ?: initialPreset?.type
                ?: TransactionType.EXPENSE
        )
    }
    var title by remember(initialItem?.id, initialPreset?.label) {
        mutableStateOf(initialItem?.title ?: initialPreset?.title ?: "")
    }
    var amountInput by remember(initialItem?.id, initialPreset?.label) {
        mutableStateOf(
            initialItem?.let { MoneyFormat.centsToYuanString(it.amountCents) }
                ?: initialPreset?.amountYuan
                ?: ""
        )
    }
    var channel by remember(initialItem?.id, initialPreset?.label) {
        mutableStateOf(
            initialItem?.let { PaymentChannel.fromName(it.paymentChannel) }
                ?: initialPreset?.channel
                ?: PaymentChannel.ALIPAY
        )
    }
    var note by remember(initialItem?.id, initialPreset?.label) {
        mutableStateOf(initialItem?.note ?: initialPreset?.note ?: "")
    }
    var frequency by remember(initialItem?.id, initialPreset?.label) {
        mutableStateOf(
            initialItem?.let { ScheduleFrequency.fromName(it.frequency) }
                ?: initialPreset?.frequency
                ?: ScheduleFrequency.DAILY
        )
    }
    var weekdaysMask by remember(initialItem?.id, initialPreset?.label) {
        mutableIntStateOf(
            initialItem?.let { ScheduledBillPlanner.sanitizeWeekdaysMask(it.weekdaysMask) }
                ?: initialPreset?.weekdaysMask
                ?: ScheduledBillPlanner.weekdayBit(today.dayOfWeek.value)
        )
    }
    var dayOfMonth by remember(initialItem?.id, initialPreset?.label) {
        mutableIntStateOf(
            initialItem?.let { ScheduledBillPlanner.sanitizeDayOfMonth(it.dayOfMonth) }
                ?: initialPreset?.dayOfMonth
                ?: today.dayOfMonth
        )
    }
    var hour by remember(initialItem?.id, initialPreset?.label) {
        mutableIntStateOf(initialItem?.hour ?: initialPreset?.hour ?: 8)
    }
    var minute by remember(initialItem?.id, initialPreset?.label) {
        mutableIntStateOf(initialItem?.minute ?: initialPreset?.minute ?: 0)
    }
    var enabled by remember(initialItem?.id) {
        mutableStateOf(initialItem?.enabled ?: true)
    }
    var showTimePicker by remember { mutableStateOf(false) }
    var showDayOfMonthDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val filteredCategories = remember(categories, type) {
        categories.filter { it.type == type.name }
    }
    var selectedCategoryId by remember(initialItem?.id, initialPreset?.label, type) {
        val preferred = when {
            initialItem != null && initialItem.type == type.name -> initialItem.categoryId
            initialPreset != null && initialPreset.type == type ->
                categories.firstOrNull { it.type == type.name && it.name == initialPreset.preferredCategoryName }?.id
            else -> null
        }
        mutableStateOf(preferred)
    }
    val selectedCategory = filteredCategories.firstOrNull { it.id == selectedCategoryId }
        ?: filteredCategories.firstOrNull()

    val parsedAmountCents = remember(amountInput) { MoneyFormat.parseYuanToCents(amountInput) }
    val scheduleLabel = remember(frequency, weekdaysMask, dayOfMonth, hour, minute) {
        ScheduledBillPlanner.formatScheduleLabel(frequency, weekdaysMask, dayOfMonth, hour, minute)
    }
    val previewNextRun = remember(frequency, weekdaysMask, dayOfMonth, hour, minute, enabled, initialItem?.lastExecutedDate) {
        ScheduledBillPlanner.describeNextRun(
            frequency = frequency,
            weekdaysMask = weekdaysMask,
            dayOfMonth = dayOfMonth,
            hour = hour,
            minute = minute,
            enabled = enabled,
            nextTriggerDate = null,
            lastExecutedDate = initialItem?.lastExecutedDate ?: ""
        )
    }

    fun applyPreset(preset: ScheduledBillPreset) {
        type = preset.type
        title = preset.title
        amountInput = preset.amountYuan
        channel = preset.channel
        frequency = preset.frequency
        weekdaysMask = ScheduledBillPlanner.sanitizeWeekdaysMask(preset.weekdaysMask)
        dayOfMonth = ScheduledBillPlanner.sanitizeDayOfMonth(preset.dayOfMonth)
        hour = preset.hour
        minute = preset.minute
        note = preset.note
        selectedCategoryId = categories.firstOrNull {
            it.type == preset.type.name && it.name == preset.preferredCategoryName
        }?.id
        validationError = null
    }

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
                    .padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(GlassPrimarySoft),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = GlassPrimary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        Column {
                            Text(
                                text = if (isEditing) "编辑定时记账" else "新增定时记账",
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = InkPrimary
                            )
                            Text(
                                text = "支持每天、每周、每月自动入账，同日防重不复记",
                                fontSize = 11.sp,
                                color = InkSecondary
                            )
                        }
                    }
                    if (initialItem != null && onDelete != null) {
                        IconButton(onClick = { showDeleteConfirm = true }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "删除定时任务", tint = ExpenseRed)
                        }
                    }
                }

                // Quick scenario presets when creating new
                if (!isEditing) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("常用场景模板（点击一键填充）", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = InkSecondary)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            DEFAULT_SCHEDULED_PRESETS.forEach { preset ->
                                FilterChip(
                                    selected = title == preset.title && amountInput == preset.amountYuan && frequency == preset.frequency,
                                    onClick = { applyPreset(preset) },
                                    label = { Text(preset.label, fontSize = 12.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = GlassCardSolid,
                                        labelColor = InkPrimary,
                                        selectedContainerColor = GlassPrimarySoft,
                                        selectedLabelColor = GlassPrimary
                                    )
                                )
                            }
                        }
                    }
                }

                // Transaction type segmented control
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
                    modifier = Modifier.fillMaxWidth()
                )

                // Frequency + Period + Execution Time Card
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = GlassCardSolid,
                    border = BorderStroke(1.dp, GlassStrokeSoft),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("重复周期与执行时间", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = InkPrimary)

                        GlassSegmentedControl(
                            items = ScheduleFrequency.entries,
                            selectedItem = frequency,
                            labelProvider = { it.label },
                            activeColorProvider = { GlassPrimary },
                            onSelect = { frequency = it },
                            height = 36.dp,
                            containerColor = GlassCanvasBg,
                            borderColor = GlassStrokeSoft,
                            fontSize = 12.5.sp,
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Cycle-specific picker
                        when (frequency) {
                            ScheduleFrequency.DAILY -> Unit
                            ScheduleFrequency.WEEKLY -> {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        WEEKDAY_BUTTONS.forEach { (isoDow, label) ->
                                            val active = ScheduledBillPlanner.isWeekdaySelected(weekdaysMask, isoDow)
                                            Box(
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .clip(CircleShape)
                                                    .background(if (active) GlassPrimary else GlassCanvasBg)
                                                    .border(
                                                        width = 1.dp,
                                                        color = if (active) GlassPrimary else GlassStrokeSoft,
                                                        shape = CircleShape
                                                    )
                                                    .clickable {
                                                        weekdaysMask = ScheduledBillPlanner.toggleWeekday(weekdaysMask, isoDow)
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = label,
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (active) Color.White else InkPrimary
                                                )
                                            }
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        FilterChip(
                                            selected = weekdaysMask == ScheduledBillPlanner.WEEKDAYS_WORKDAYS_MASK,
                                            onClick = { weekdaysMask = ScheduledBillPlanner.WEEKDAYS_WORKDAYS_MASK },
                                            label = { Text("工作日 (一至五)", fontSize = 11.5.sp) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                containerColor = GlassCanvasBg,
                                                labelColor = InkPrimary,
                                                selectedContainerColor = GlassPrimarySoft,
                                                selectedLabelColor = GlassPrimary
                                            )
                                        )
                                        FilterChip(
                                            selected = weekdaysMask == ScheduledBillPlanner.WEEKDAYS_WEEKEND_MASK,
                                            onClick = { weekdaysMask = ScheduledBillPlanner.WEEKDAYS_WEEKEND_MASK },
                                            label = { Text("每周末 (六、日)", fontSize = 11.5.sp) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                containerColor = GlassCanvasBg,
                                                labelColor = InkPrimary,
                                                selectedContainerColor = GlassPrimarySoft,
                                                selectedLabelColor = GlassPrimary
                                            )
                                        )
                                    }
                                }
                            }
                            ScheduleFrequency.MONTHLY -> {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(GlassCanvasBg)
                                            .border(0.8.dp, GlassStrokeSoft, RoundedCornerShape(12.dp))
                                            .clickable { showDayOfMonthDialog = true }
                                            .padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(Icons.Rounded.CalendarMonth, contentDescription = null, tint = GlassPrimary, modifier = Modifier.size(18.dp))
                                            Text(
                                                text = "每月 $dayOfMonth 日" + if (dayOfMonth >= 29) "（小月顺至月末）" else "",
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = InkPrimary
                                            )
                                        }
                                        Text("选择日期", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = GlassPrimary)
                                    }
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        QUICK_MONTH_DAYS.forEach { d ->
                                            FilterChip(
                                                selected = dayOfMonth == d,
                                                onClick = { dayOfMonth = d },
                                                label = { Text(if (d == 31) "月末31日" else "${d}日", fontSize = 11.5.sp) },
                                                colors = FilterChipDefaults.filterChipColors(
                                                    containerColor = GlassCanvasBg,
                                                    labelColor = InkPrimary,
                                                    selectedContainerColor = GlassPrimary,
                                                    selectedLabelColor = Color.White
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Execution time card
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(GlassPrimarySoft)
                                .clickable { showTimePicker = true }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.AccessTime, contentDescription = null, tint = GlassPrimary, modifier = Modifier.size(20.dp))
                                Column {
                                    Text("自动记账计划", fontSize = 11.5.sp, color = InkSecondary)
                                    Text(
                                        text = scheduleLabel,
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = GlassPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "改时间",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = GlassPrimary
                            )
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            QUICK_TIME_SLOTS.forEach { (h, m) ->
                                val selected = hour == h && minute == m
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        hour = h
                                        minute = m
                                    },
                                    label = { Text(ScheduledBillPlanner.formatTime(h, m), fontSize = 11.5.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = GlassCanvasBg,
                                        labelColor = InkPrimary,
                                        selectedContainerColor = GlassPrimary,
                                        selectedLabelColor = Color.White
                                    )
                                )
                            }
                        }
                    }
                }

                // Amount & Title inputs
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = amountInput,
                        onValueChange = { raw ->
                            val clean = raw.filter { it.isDigit() || it == '.' }
                            amountInput = clean
                            validationError = null
                        },
                        label = { Text("金额 (元)") },
                        placeholder = { Text("例如 20.00") },
                        prefix = { Text("¥") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(0.9f)
                    )
                    OutlinedTextField(
                        value = title,
                        onValueChange = {
                            title = it
                            validationError = null
                        },
                        label = { Text("名称 / 商户") },
                        placeholder = { Text("例如 转入小荷包") },
                        singleLine = true,
                        modifier = Modifier.weight(1.3f)
                    )
                }

                // Category selection
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("账单分类", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = InkPrimary)
                    val rows = filteredCategories.chunked(4)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        rows.forEach { rowCats ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                rowCats.forEach { cat ->
                                    val selected = selectedCategory?.id == cat.id
                                    val catColor = Color(cat.colorHex)
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(13.dp))
                                            .background(if (selected) GlassPrimarySoft else GlassCardSolid)
                                            .border(
                                                width = if (selected) 1.4.dp else 0.8.dp,
                                                color = if (selected) GlassPrimary else GlassStrokeSoft,
                                                shape = RoundedCornerShape(13.dp)
                                            )
                                            .clickable { selectedCategoryId = cat.id }
                                            .padding(vertical = 7.dp, horizontal = 3.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Icon(
                                            imageVector = categoryIconForKey(cat.iconKey),
                                            contentDescription = cat.name,
                                            tint = if (selected) GlassPrimary else catColor,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = cat.name,
                                            fontSize = 10.5.sp,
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

                // Payment channel selection
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("记账渠道", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = InkPrimary)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        SCHEDULED_CHANNEL_OPTIONS.forEach { ch ->
                            FilterChip(
                                selected = channel == ch,
                                onClick = { channel = ch },
                                label = { Text(ch.shortLabel, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = GlassCardSolid,
                                    labelColor = InkPrimary,
                                    selectedContainerColor = GlassPrimary,
                                    selectedLabelColor = Color.White
                                )
                            )
                        }
                    }
                }

                // Optional note
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注（选填）") },
                    placeholder = { Text("例如 定时攒钱转入小荷包 / 房租") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // Enabled toggle + live next run preview
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = GlassCardSolid,
                    border = BorderStroke(1.dp, GlassStrokeSoft),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("启用此定时记账", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = InkPrimary)
                            Text(
                                text = if (enabled) "预计下次自动执行：$previewNextRun" else "已暂停，不会自动入账",
                                fontSize = 11.5.sp,
                                color = if (enabled) GlassPrimary else InkSecondary
                            )
                        }
                        Switch(checked = enabled, onCheckedChange = { enabled = it })
                    }
                }

                if (!validationError.isNullOrBlank()) {
                    Text(
                        text = validationError!!,
                        fontSize = 12.sp,
                        color = ExpenseRed,
                        fontWeight = FontWeight.Medium
                    )
                }

                // Action buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (initialItem != null && onRunNow != null) {
                        OutlinedButton(
                            onClick = { onRunNow(initialItem) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("立即记一笔", fontSize = 13.sp)
                        }
                    }
                    Button(
                        onClick = {
                            val cents = parsedAmountCents
                            val cat = selectedCategory
                            when {
                                cents == null -> validationError = "请输入正确的金额（大于 0，最多两位小数）"
                                cat == null -> validationError = "请先选择一个分类"
                                else -> onSave(
                                    initialItem?.id,
                                    title.trim().ifBlank { cat.name },
                                    cents,
                                    type,
                                    cat,
                                    channel,
                                    note.trim(),
                                    frequency,
                                    weekdaysMask,
                                    dayOfMonth,
                                    hour,
                                    minute,
                                    enabled
                                )
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary, contentColor = Color.White),
                        modifier = Modifier.weight(1.2f)
                    ) {
                        Text(if (isEditing) "保存修改" else "保存定时任务", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                }
            }
        }
    }

    if (showTimePicker) {
        val pickerState = rememberTimePickerState(
            initialHour = hour,
            initialMinute = minute,
            is24Hour = true
        )
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            title = { Text("选择执行时间", fontWeight = FontWeight.Bold) },
            text = {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    TimePicker(state = pickerState)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        hour = pickerState.hour
                        minute = pickerState.minute
                        showTimePicker = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary, contentColor = Color.White)
                ) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = false }) {
                    Text("取消")
                }
            }
        )
    }

    if (showDayOfMonthDialog) {
        AlertDialog(
            onDismissRequest = { showDayOfMonthDialog = false },
            title = { Text("选择每月几日执行", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "若选择 29-31 日，遇小月或二月将自动在月末最后一天入账。",
                        fontSize = 11.5.sp,
                        color = InkSecondary
                    )
                    val rows = (1..31).toList().chunked(7)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        rows.forEach { rowDays ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                rowDays.forEach { d ->
                                    val selected = dayOfMonth == d
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(34.dp)
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(if (selected) GlassPrimary else GlassCanvasBg)
                                            .border(
                                                width = 0.8.dp,
                                                color = if (selected) GlassPrimary else GlassStrokeSoft,
                                                shape = RoundedCornerShape(9.dp)
                                            )
                                            .clickable {
                                                dayOfMonth = d
                                                showDayOfMonthDialog = false
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = d.toString(),
                                            fontSize = 12.5.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (selected) Color.White else InkPrimary
                                        )
                                    }
                                }
                                repeat(7 - rowDays.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDayOfMonthDialog = false }) { Text("关闭") }
            }
        )
    }

    if (showDeleteConfirm && initialItem != null && onDelete != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("删除定时记账", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "确定要删除「${initialItem.title}」（${ScheduledBillPlanner.formatScheduleLabel(initialItem)}）吗？已生成的历史账单不会被删除。",
                    fontSize = 13.5.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete(initialItem)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ExpenseRed, contentColor = Color.White)
                ) {
                    Text("删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("取消")
                }
            }
        )
    }
}
