package com.pocket.autoledger.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pocket.autoledger.BuildConfig
import com.pocket.autoledger.classifier.AiCategoryClient
import com.pocket.autoledger.data.db.CategoryEntity
import com.pocket.autoledger.data.db.MerchantRuleEntity
import com.pocket.autoledger.data.db.ScheduledBillEntity
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.RecordMode
import com.pocket.autoledger.data.model.RuleMatchMode
import com.pocket.autoledger.data.model.RuleSource
import com.pocket.autoledger.data.model.ScheduleFrequency
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.service.ScheduledBillPlanner
import com.pocket.autoledger.service.ScheduledBillScheduler
import com.pocket.autoledger.ui.MainViewModel
import com.pocket.autoledger.ui.components.DEFAULT_SCHEDULED_PRESETS
import com.pocket.autoledger.ui.components.GlassBrandLogo
import com.pocket.autoledger.ui.components.ScheduledBillEditorSheet
import com.pocket.autoledger.ui.components.ScheduledBillPreset
import com.pocket.autoledger.ui.theme.ExpenseRed
import com.pocket.autoledger.ui.theme.GlassCanvasBg
import com.pocket.autoledger.ui.theme.GlassCardBg
import com.pocket.autoledger.ui.theme.GlassCardBorder
import com.pocket.autoledger.ui.theme.GlassPrimary
import com.pocket.autoledger.ui.theme.GlassPrimarySoft
import com.pocket.autoledger.ui.theme.GlassStrokeSoft
import com.pocket.autoledger.ui.theme.IncomeGreen
import com.pocket.autoledger.ui.theme.InkPrimary
import com.pocket.autoledger.ui.theme.InkSecondary
import com.pocket.autoledger.ui.theme.TransferSlate
import com.pocket.autoledger.util.AppReleaseInfo
import com.pocket.autoledger.util.AppUpdateManager
import com.pocket.autoledger.util.AppUpdateState
import com.pocket.autoledger.util.HyperOsHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val BadgeMustBg = Color(0xFFFEF2F2)
private val BadgeMustBorder = Color(0xFFFECACA)
private val BadgeMustInk = Color(0xFFDC2626)
private val BadgeReadyBg = Color(0xFFECFDF5)
private val BadgeReadyInk = Color(0xFF047857)
private val WarnCardBg = Color(0xFFFFFBEB)
private val WarnAmberInk = Color(0xFFB45309)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    autoExpandScheduledSignal: Int = 0,
    onScheduledNavigationConsumed: () -> Unit = {},
    onOpenBookManager: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val ledgerBooks by viewModel.ledgerBooks.collectAsStateWithLifecycle()
    val activeBook by viewModel.activeBook.collectAsStateWithLifecycle()
    val health by viewModel.permissionHealth.collectAsStateWithLifecycle()
    val logs by viewModel.captureLogs.collectAsStateWithLifecycle()
    val ruleStatus by viewModel.ruleEngineStatus.collectAsStateWithLifecycle()
    val ruleUpdating by viewModel.ruleUpdating.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val rules by viewModel.rules.collectAsStateWithLifecycle()
    val scheduledBills by viewModel.scheduledBills.collectAsStateWithLifecycle()
    val canScheduleExactAlarms by viewModel.canScheduleExactAlarms.collectAsStateWithLifecycle()
    val fetchedModels by viewModel.fetchedModels.collectAsStateWithLifecycle()
    val isFetchingModels by viewModel.isFetchingModels.collectAsStateWithLifecycle()
    val appUpdateState by viewModel.appUpdateState.collectAsStateWithLifecycle()

    var useCustomProvider by remember(settings.aiUseCustomProvider) { mutableStateOf(settings.aiUseCustomProvider) }
    var baseUrl by remember(settings.aiBaseUrl, settings.aiUseCustomProvider) {
        mutableStateOf(if (settings.aiUseCustomProvider) settings.aiBaseUrl else AiCategoryClient.DEEPSEEK_BASE_URL)
    }
    var apiKey by remember(settings.aiApiKey) { mutableStateOf(settings.aiApiKey) }
    var modelName by remember(settings.aiModel) { mutableStateOf(settings.aiModel) }

    val totalMust = countRequiredAutoPermissionsTotal(settings)
    val missingMust = countMissingRequiredAutoPermissions(settings, health)
    val readyMust = (totalMust - missingMust).coerceIn(0, totalMust)
    val allMustReady = settings.autoLedgerEnabled && missingMust == 0

    // Core permissions auto-expand only when required permissions are missing; one-shot nav signal expands scheduled card
    var permsExpanded by rememberSaveable(missingMust > 0) { mutableStateOf(missingMust > 0) }
    var hyperOsExpanded by rememberSaveable(missingMust > 0) { mutableStateOf(missingMust > 0) }
    var scheduledExpanded by rememberSaveable { mutableStateOf(false) }
    var captureExpanded by rememberSaveable { mutableStateOf(false) }
    var aiExpanded by rememberSaveable { mutableStateOf(false) }
    var rulesExpanded by rememberSaveable { mutableStateOf(false) }
    var backupExpanded by rememberSaveable { mutableStateOf(false) }
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }

    var showScheduledEditor by remember { mutableStateOf(false) }
    var editingScheduledBill by remember { mutableStateOf<ScheduledBillEntity?>(null) }
    var pendingScheduledPreset by remember { mutableStateOf<ScheduledBillPreset?>(null) }
    var showModelPickerDialog by remember { mutableStateOf(false) }
    var showAddCategoryDialog by remember { mutableStateOf(false) }
    var showAddRuleDialog by remember { mutableStateOf(false) }
    var showRulesDialog by remember { mutableStateOf(false) }
    var showLogsDialog by remember { mutableStateOf(false) }
    var showRuleManagerDialog by remember { mutableStateOf(false) }
    var showUpdateDialog by remember { mutableStateOf(false) }

    fun writeBackup(uri: Uri, csv: Boolean) {
        scope.launch(Dispatchers.IO) {
            try {
                val text = if (csv) viewModel.exportCsv() else viewModel.exportJson()
                val stream = context.contentResolver.openOutputStream(uri)
                    ?: error("无法打开目标文件")
                stream.bufferedWriter(Charsets.UTF_8).use { it.write(text) }
                viewModel.postToast(if (csv) "CSV 账单导出成功" else "JSON 完整备份已保存")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                viewModel.postToast("导出失败：${e.message}")
            }
        }
    }

    val csvExporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri -> uri?.let { writeBackup(it, true) } }

    val jsonExporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let { writeBackup(it, false) } }

    val jsonImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch(Dispatchers.IO) {
            try {
                val text = (context.contentResolver.openInputStream(uri)
                    ?: error("无法打开备份文件")).use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        require(out.size() + n <= 64 * 1024 * 1024) { "备份超过 64 MB" }
                        out.write(buf, 0, n)
                    }
                    out.toString("UTF-8")
                }
                require(text.isNotBlank()) { "备份文件为空" }
                viewModel.importJson(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                viewModel.postToast("读取备份失败：${e.message}")
            }
        }
    }

    fun changeBaseUrl(value: String) {
        if (baseUrl != value) {
            apiKey = ""
            showModelPickerDialog = false
            viewModel.clearFetchedModels()
            baseUrl = value
        }
    }

    val userLearnedCount = remember(rules) { rules.count { it.source != RuleSource.BUILTIN.name } }

    val enabledScheduledCount = remember(scheduledBills) { scheduledBills.count { it.enabled } }
    val scheduledSummary = remember(scheduledBills) {
        if (scheduledBills.isEmpty()) {
            "未设置 · 支持每天 / 每隔几天 / 每周 / 每月（可设多项）"
        } else {
            val active = scheduledBills.filter { it.enabled }
            if (active.isEmpty()) {
                "共 ${scheduledBills.size} 项定时任务（全部已暂停）"
            } else {
                val dailyCount = active.count { ScheduleFrequency.fromName(it.frequency) == ScheduleFrequency.DAILY }
                val intervalCount = active.count { ScheduleFrequency.fromName(it.frequency) == ScheduleFrequency.INTERVAL }
                val weeklyCount = active.count { ScheduleFrequency.fromName(it.frequency) == ScheduleFrequency.WEEKLY }
                val monthlyCount = active.count { ScheduleFrequency.fromName(it.frequency) == ScheduleFrequency.MONTHLY }
                val parts = buildList {
                    if (dailyCount > 0) add("每天 $dailyCount")
                    if (intervalCount > 0) add("每N天 $intervalCount")
                    if (weeklyCount > 0) add("每周 $weeklyCount")
                    if (monthlyCount > 0) add("每月 $monthlyCount")
                }.joinToString(" · ")
                "运行中 ${active.size}/${scheduledBills.size} 项 · $parts"
            }
        }
    }

    val captureSummary = remember(settings) {
        val modeLabel = if (settings.recordMode == RecordMode.FLOATING_CONFIRM) {
            val sec = if (settings.overlayCountdownSeconds == 0) "手动" else "${settings.overlayCountdownSeconds}秒"
            "悬浮确认($sec)"
        } else {
            "静默自动入账"
        }
        val channels = buildList {
            if (settings.listenWechat) add("微信")
            if (settings.listenAlipay) add("支付宝")
            if (settings.listenEcommerce) add("电商")
            if (settings.listenNotifications) add("通知")
        }.joinToString("/").ifEmpty { "未选渠道" }
        "$modeLabel · $channels"
    }

    val aiSummary = remember(settings) {
        val orbText = if (settings.floatingAiOrbEnabled) "悬浮球开" else "悬浮球关"
        if (!settings.aiEnabled) {
            "未开启 · $orbText"
        } else {
            val provider = if (settings.aiUseCustomProvider) "自定义渠道" else "DeepSeek 官方"
            val fallback = if (settings.aiFallbackBillParseEnabled) "兜底开" else "兜底关"
            "已开启 · $provider · $fallback · $orbText"
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(autoExpandScheduledSignal) {
        if (autoExpandScheduledSignal > 0) {
            permsExpanded = false
            scheduledExpanded = true
            listState.animateScrollToItem(2)
            onScheduledNavigationConsumed()
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 122.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Pinned Top Master Health Dashboard
        item {
            val cardColor = when {
                !settings.autoLedgerEnabled -> Color(0xFFF1F5F9)
                allMustReady -> GlassPrimarySoft
                else -> WarnCardBg
            }
            val progressColor = when {
                !settings.autoLedgerEnabled -> InkSecondary
                allMustReady -> IncomeGreen
                else -> WarnAmberInk
            }
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = cardColor),
                border = BorderStroke(1.dp, GlassCardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GlassBrandLogo(size = 42.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    !settings.autoLedgerEnabled -> "无感自动记账已暂停"
                                    allMustReady -> "无感记账已完全就绪"
                                    else -> "还差 $missingMust 项必开权限未完成"
                                },
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = InkPrimary
                            )
                            Text(
                                text = when {
                                    !settings.autoLedgerEnabled -> "总开关已关闭，当前仅支持手动 / 识图 / AI 记账"
                                    allMustReady -> "$totalMust 项核心权限全部就绪，付款后自动记账"
                                    else -> "请开启下方标红的「无感必开」权限，避免支付漏记"
                                },
                                fontSize = 11.5.sp,
                                color = InkSecondary
                            )
                        }
                        IconButton(onClick = { viewModel.refreshPermissions() }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "刷新权限状态", tint = InkPrimary, modifier = Modifier.size(19.dp))
                        }
                        Switch(
                            checked = settings.autoLedgerEnabled,
                            onCheckedChange = { v -> viewModel.updateSettings { it.copy(autoLedgerEnabled = v) } }
                        )
                    }
                    LinearProgressIndicator(
                        progress = { if (!settings.autoLedgerEnabled) 0f else readyMust.toFloat() / totalMust.toFloat() },
                        color = progressColor,
                        trackColor = Color(0x140F172A),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp))
                    )
                }
            }
        }

        // 2. Layer 1: Core Required Permissions for Frictionless Auto-Bookkeeping
        item {
            CollapsibleSettingsCard(
                title = "无感记账核心权限",
                badgeText = if (allMustReady) "$readyMust/$totalMust 必开就绪" else "缺 $missingMust 项必开",
                badgeUrgent = settings.autoLedgerEnabled && !allMustReady,
                summary = "标红项为实现「付款后自动记账」的必须权限",
                expanded = permsExpanded,
                onToggle = { permsExpanded = !permsExpanded }
            ) {
                RequiredPermissionRow(
                    title = "无障碍服务",
                    badgeText = "无感必开",
                    badgeRequired = true,
                    subtitle = "识别微信、支付宝、抖音、淘宝、美团等支付成功页",
                    granted = health.accessibilityConnected,
                    actionText = if (health.accessibilityConnected) "已开启" else "去开启",
                    onClick = { HyperOsHelper.openAccessibilitySettings(context) }
                )
                HorizontalDivider(color = GlassStrokeSoft)
                RequiredPermissionRow(
                    title = "通知使用权",
                    badgeText = "无感必开",
                    badgeRequired = true,
                    subtitle = "捕获银行动账短信、微信/支付宝推送与息屏免密代扣",
                    granted = health.notificationListenerEnabled,
                    actionText = if (health.notificationListenerEnabled) "已开启" else "去开启",
                    onClick = { HyperOsHelper.openNotificationListenerSettings(context) }
                )
                HorizontalDivider(color = GlassStrokeSoft)
                RequiredPermissionRow(
                    title = "忽略电池优化",
                    badgeText = "无感必开",
                    badgeRequired = true,
                    subtitle = "防止锁屏休眠后无障碍服务被系统杀掉导致漏记",
                    granted = health.batteryOptimizationIgnored,
                    actionText = if (health.batteryOptimizationIgnored) "已设置" else "去设置",
                    onClick = { HyperOsHelper.openIgnoreBatteryOptimization(context) }
                )
                HorizontalDivider(color = GlassStrokeSoft)
                val overlayRequired = settings.recordMode == RecordMode.FLOATING_CONFIRM
                RequiredPermissionRow(
                    title = "悬浮窗权限",
                    badgeText = if (overlayRequired) "悬浮确认必开" else "可选",
                    badgeRequired = overlayRequired,
                    subtitle = if (overlayRequired) {
                        "付款后弹出轻浮层核对分类（当前为悬浮确认模式）"
                    } else {
                        "当前为静默自动入账模式，可不开启悬浮窗"
                    },
                    granted = health.overlayGranted,
                    actionText = if (health.overlayGranted) "已开启" else "去授权",
                    onClick = { HyperOsHelper.openOverlayPermissionSettings(context) }
                )

                // Nested Xiaomi HyperOS 4-Step Guide
                Spacer(Modifier.height(4.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = GlassPrimarySoft,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { hyperOsExpanded = !hyperOsExpanded }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "小米 HyperOS 专属解锁与防掉线 4 步向导",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = GlassPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = if (hyperOsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = GlassPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                AnimatedVisibility(visible = hyperOsExpanded) {
                    Column(
                        modifier = Modifier.padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HyperOsStepItem(
                            "步骤 1",
                            "解除 Android 13+ 受限制的设置",
                            "若无障碍开关灰显：打开「应用信息」→ 右上角更多 → 选择「允许受限制的设置」，再返回开无障碍。",
                            "打开应用信息",
                            onClick = { HyperOsHelper.openAppDetails(context) }
                        )
                        HyperOsStepItem(
                            "步骤 2",
                            "开启小米「后台弹出界面」+「显示悬浮窗」",
                            "HyperOS 需在小米权限管理中打开「后台弹出界面」，否则付款后浮窗会被拦截。",
                            "打开小米权限管理",
                            onClick = { HyperOsHelper.openXiaomiPermissionEditor(context) }
                        )
                        HyperOsStepItem(
                            "步骤 3",
                            "开启「自启动」与省电策略「无限制」",
                            "防止锁屏后无障碍服务掉线，建议两项都开启。",
                            "去设自启动",
                            "设省电无限制",
                            onClick = { HyperOsHelper.openXiaomiAutoStart(context) },
                            onSecondaryClick = { HyperOsHelper.openXiaomiBatterySaver(context) }
                        )
                        HyperOsStepItem(
                            "步骤 4",
                            "多任务卡片加锁",
                            "上滑进入最近任务 → 长按 HarvestBill 卡片 → 点击锁头图标，防止一键清理误杀。",
                            null,
                            onClick = {}
                        )
                    }
                }
            }
        }

        // 2.5. Collapsible Group: Scheduled Bookkeeping (Daily / Weekly / Monthly, Multiple Tasks)
        item {
            CollapsibleSettingsCard(
                title = "定时记账",
                badgeText = if (enabledScheduledCount > 0) "${enabledScheduledCount} 项运行中" else null,
                badgeUrgent = false,
                summary = scheduledSummary,
                expanded = scheduledExpanded,
                onToggle = { scheduledExpanded = !scheduledExpanded }
            ) {
                Text(
                    text = "支持按每天、每隔几天（2-365天）、每周（可多选星期）或每月（1-31日）同时设置多个定时入账或扣款。到点自动入账，同日防重，重启或关机错过自动补录。",
                    fontSize = 11.5.sp,
                    color = InkSecondary,
                    lineHeight = 17.sp
                )

                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
                    enabledScheduledCount > 0 &&
                    !canScheduleExactAlarms
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = WarnCardBg,
                        border = BorderStroke(0.8.dp, Color(0xFFFDE68A)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "建议开启「闹钟和提醒」精准权限",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = WarnAmberInk
                                )
                                Text(
                                    "未开启时系统可能延迟数分钟执行；开启后可准点入账。",
                                    fontSize = 11.sp,
                                    color = InkSecondary
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            TextButton(
                                onClick = { ScheduledBillScheduler.openExactAlarmSettings(context) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text("去开启", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = WarnAmberInk)
                            }
                        }
                    }
                }

                if (scheduledBills.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = GlassCanvasBg,
                        border = BorderStroke(0.8.dp, GlassStrokeSoft),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("快捷模板一键创建", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = InkPrimary)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                DEFAULT_SCHEDULED_PRESETS.forEach { preset ->
                                    FilterChip(
                                        selected = false,
                                        onClick = {
                                            editingScheduledBill = null
                                            pendingScheduledPreset = preset
                                            showScheduledEditor = true
                                        },
                                        label = { Text("+ ${preset.label}", fontSize = 12.sp) }
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        scheduledBills.forEach { item ->
                            ScheduledBillItemRow(
                                item = item,
                                onEdit = {
                                    editingScheduledBill = item
                                    pendingScheduledPreset = null
                                    showScheduledEditor = true
                                },
                                onToggle = { checked -> viewModel.toggleScheduledBill(item, checked) }
                            )
                        }
                    }
                }

                Button(
                    onClick = {
                        editingScheduledBill = null
                        pendingScheduledPreset = null
                        showScheduledEditor = true
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("新增定时记账", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // 2.6. Multi-Ledger & Encrypted WebDAV Shared Bookkeeping Entry
        item {
            val sharedCount = remember(ledgerBooks) { ledgerBooks.count { it.isShared } }
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = GlassCardBg),
                border = BorderStroke(1.dp, GlassCardBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenBookManager)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(GlassPrimarySoft),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.Group,
                            contentDescription = null,
                            tint = GlassPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "多人共享账本",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = InkPrimary
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (sharedCount > 0) Color(0xFFECFDF5) else GlassPrimarySoft
                            ) {
                                Text(
                                    text = if (sharedCount > 0) "$sharedCount 个共享中" else "WebDAV 加密",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (sharedCount > 0) Color(0xFF047857) else GlassPrimary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = "当前账本：${activeBook.name} · 坚果云/WebDAV 端到端加密同步与 AA 结算",
                            fontSize = 11.5.sp,
                            color = InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        Icons.Rounded.ChevronRight,
                        contentDescription = "管理共享账本",
                        tint = InkSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // 3. Collapsible Group A: Capture Mode & Listening Channels
        item {
            CollapsibleSettingsCard(
                title = "记账交互与监听渠道",
                summary = captureSummary,
                expanded = captureExpanded,
                onToggle = { captureExpanded = !captureExpanded }
            ) {
                Text("自动入账交互模式", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = InkPrimary)
                RecordMode.entries.forEach { mode ->
                    val selected = settings.recordMode == mode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (selected) GlassPrimarySoft else GlassCanvasBg)
                            .clickable { viewModel.updateSettings { it.copy(recordMode = mode) } }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .size(15.dp)
                                .clip(CircleShape)
                                .background(if (selected) GlassPrimary else GlassStrokeSoft)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(mode.label, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, color = InkPrimary)
                            Text(mode.description, fontSize = 11.5.sp, color = InkSecondary)
                        }
                    }
                }

                if (settings.recordMode == RecordMode.FLOATING_CONFIRM) {
                    Text("悬浮窗自动保存倒计时", fontSize = 12.sp, color = InkSecondary)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(3 to "3秒", 5 to "5秒", 8 to "8秒", 0 to "不自动").forEach { (sec, label) ->
                            FilterChip(
                                selected = settings.overlayCountdownSeconds == sec,
                                onClick = { viewModel.updateSettings { it.copy(overlayCountdownSeconds = sec) } },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = Color.White,
                                    labelColor = InkPrimary,
                                    selectedContainerColor = GlassPrimary,
                                    selectedLabelColor = Color.White
                                )
                            )
                        }
                    }
                }

                HorizontalDivider(color = GlassStrokeSoft)
                SettingSwitchRow("监听微信支付", "识别支付成功、收款、红包与扫码转账", settings.listenWechat) { v ->
                    viewModel.updateSettings { it.copy(listenWechat = v) }
                }
                SettingSwitchRow("监听支付宝", "识别付款成功、个人收款码、花呗与余额宝", settings.listenAlipay) { v ->
                    viewModel.updateSettings { it.copy(listenAlipay = v) }
                }
                SettingSwitchRow("监听电商与银行快捷支付", "京东、淘宝、美团、抖音/抖省省、拼多多、小红书、云闪付等", settings.listenEcommerce) { v ->
                    viewModel.updateSettings { it.copy(listenEcommerce = v) }
                }
                SettingSwitchRow("通知栏 & 银行动账短信兜底", "捕获免密代扣、银行 App 推送与短信扣款并跨渠道去重", settings.listenNotifications) { v ->
                    viewModel.updateSettings { it.copy(listenNotifications = v) }
                }
                SettingSwitchRow("常驻通知栏直达「识图记账」", "静音不响铃，下拉直接展示按钮不折叠（推荐开启）", settings.keepAliveNotification) { v ->
                    viewModel.updateSettings { it.copy(keepAliveNotification = v) }
                }
                SettingSwitchRow("离线轻量 OCR 自动兜底", "遇到小程序/WebView 读不到文字时本地截屏离线识别", settings.autoOcrFallbackEnabled) { v ->
                    viewModel.updateSettings { it.copy(autoOcrFallbackEnabled = v) }
                }
                SettingSwitchRow("摇一摇立即 OCR 识屏补记", "在冷门 App/停车缴费付款后轻摇手机识屏记账", settings.shakeToOcrEnabled) { v ->
                    viewModel.updateSettings { it.copy(shakeToOcrEnabled = v) }
                }
                SettingSwitchRow("记录内部转账类账单", "关闭则忽略提现/还款类内部划转", settings.recordTransfers) { v ->
                    viewModel.updateSettings { it.copy(recordTransfers = v) }
                }
                SettingSwitchRow("账单详情页补录（按需开启）", "查看历史账单详情页时触发识别，用于补记漏单", settings.recordBillDetailPage) { v ->
                    viewModel.updateSettings { it.copy(recordBillDetailPage = v) }
                }
            }
        }

        // 4. Collapsible Group B: Unified AI Classification, Fallback & Assistant
        item {
            CollapsibleSettingsCard(
                title = "AI 智能分类与对话管家",
                summary = aiSummary,
                expanded = aiExpanded,
                onToggle = { aiExpanded = !aiExpanded }
            ) {
                SettingSwitchRow(
                    "启用 AI 智能分类与账单小管家",
                    "驱动冷门商户分类、自然语言语音记账与账单分析",
                    settings.aiEnabled
                ) { enabled -> viewModel.updateSettings { it.copy(aiEnabled = enabled) } }

                SettingSwitchRow(
                    "未知账单脱敏 AI 兜底",
                    if (settings.aiEnabled && settings.aiApiKey.isNotBlank()) {
                        "本地规则未命中且疑似交易时，脱敏交由 AI 补全提取（带冷却防发热）"
                    } else {
                        "开启上方 AI 并填写 API Key 后生效"
                    },
                    settings.aiFallbackBillParseEnabled
                ) { v -> viewModel.updateSettings { it.copy(aiFallbackBillParseEnabled = v) } }

                SettingSwitchRow(
                    "显示 App 内贴边 AI 悬浮球",
                    "默认关闭防滑屏误触；关闭时统一从底部「+」面板切换语音 AI",
                    settings.floatingAiOrbEnabled
                ) { enabled -> viewModel.updateSettings { it.copy(floatingAiOrbEnabled = enabled) } }

                if (settings.aiEnabled) {
                    HorizontalDivider(color = GlassStrokeSoft)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = !useCustomProvider,
                            onClick = {
                                useCustomProvider = false
                                changeBaseUrl(AiCategoryClient.DEEPSEEK_BASE_URL)
                                if (modelName.isBlank() || modelName == "deepseek-flash" || modelName == "deepseek-v4-pro") {
                                    modelName = AiCategoryClient.DEFAULT_MODEL
                                }
                            },
                            label = { Text("DeepSeek 官方（默认）", fontSize = 12.sp) }
                        )
                        FilterChip(
                            selected = useCustomProvider,
                            onClick = { useCustomProvider = true },
                            label = { Text("自定义三方渠道", fontSize = 12.sp) }
                        )
                    }

                    if (!useCustomProvider) {
                        Text(
                            "官方接口：https://api.deepseek.com（推荐 deepseek-chat，深度推理可选 deepseek-reasoner）",
                            fontSize = 11.sp,
                            color = InkSecondary
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            AiCategoryClient.DEEPSEEK_RECOMMENDED_MODELS.forEach { dsModel ->
                                FilterChip(
                                    selected = modelName == dsModel,
                                    onClick = { modelName = dsModel },
                                    label = { Text(dsModel, fontSize = 12.sp) }
                                )
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = baseUrl,
                            onValueChange = { changeBaseUrl(it) },
                            label = { Text("自定义 Base URL（OpenAI 兼容 HTTPS）") },
                            placeholder = { Text("https://你的中转或三方域名/v1") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("API Key（Keystore 加密仅存本机）") },
                        placeholder = { Text("sk-...") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = modelName,
                        onValueChange = { modelName = it },
                        label = { Text("Model ID（可手填或自动拉取）") },
                        placeholder = { Text(if (!useCustomProvider) "deepseek-chat" else "输入模型 ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    val effectiveUrl = if (!useCustomProvider) AiCategoryClient.DEEPSEEK_BASE_URL else baseUrl

                    OutlinedButton(
                        onClick = { viewModel.fetchAiModels(effectiveUrl, apiKey) { showModelPickerDialog = true } },
                        enabled = !isFetchingModels,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isFetchingModels) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = GlassPrimary)
                            Spacer(Modifier.width(8.dp))
                            Text("正在拉取模型列表…")
                        } else {
                            Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (fetchedModels.isNotEmpty()) "刷新模型列表（已获取 ${fetchedModels.size} 个）" else "自动获取模型列表并选择")
                        }
                    }

                    if (fetchedModels.isNotEmpty()) {
                        TextButton(onClick = { showModelPickerDialog = true }, modifier = Modifier.align(Alignment.End)) {
                            Text("打开模型列表选择 (${fetchedModels.size}) →", color = GlassPrimary)
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                viewModel.updateSettings {
                                    it.copy(
                                        aiUseCustomProvider = useCustomProvider,
                                        aiBaseUrl = AiCategoryClient.normalizeBaseUrl(effectiveUrl),
                                        aiApiKey = apiKey,
                                        aiModel = modelName.ifBlank { AiCategoryClient.DEFAULT_MODEL }
                                    )
                                }
                                viewModel.postToast("已保存 AI 接口配置")
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary, contentColor = Color.White),
                            modifier = Modifier.weight(1f)
                        ) { Text("保存配置") }
                        OutlinedButton(
                            onClick = { viewModel.testAiConnection(effectiveUrl, apiKey, modelName) },
                            modifier = Modifier.weight(1f)
                        ) { Text("测试分类") }
                    }
                }
            }
        }

        // 5. Collapsible Group C: Dynamic Capture Rules + Merchant Classification Rules + Categories
        item {
            CollapsibleSettingsCard(
                title = "规则引擎与收支分类",
                summary = "动态规则 v${ruleStatus.version} · 商户记忆 ${rules.size} 条 · ${categories.size} 个分类",
                expanded = rulesExpanded,
                onToggle = { rulesExpanded = !rulesExpanded }
            ) {
                Text(
                    "动态抓取规则（${ruleStatus.sourceLabel} · 通知 ${ruleStatus.notificationRuleCount} 条 · 识屏 ${ruleStatus.screenRuleCount} 条）",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = InkPrimary
                )
                Text(
                    "外置 JSON 规则支持免发版热更新或自定义小众银行/支付页面。",
                    fontSize = 11.5.sp,
                    color = InkSecondary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { viewModel.hotUpdateCaptureRules() },
                        enabled = !ruleUpdating,
                        colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary, contentColor = Color.White),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (ruleUpdating) {
                            CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = Color.White)
                        } else {
                            Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(5.dp))
                        Text(if (ruleUpdating) "更新中…" else "检查热更新", fontSize = 12.5.sp)
                    }
                    OutlinedButton(
                        onClick = { showRuleManagerDialog = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("管理抓取规则", fontSize = 12.5.sp)
                    }
                }

                HorizontalDivider(color = GlassStrokeSoft)
                Text(
                    "自动分类规则库（共 ${rules.size} 条，含 $userLearnedCount 条自定义/学习记忆）",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = InkPrimary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showRulesDialog = true }, modifier = Modifier.weight(1f)) {
                        Text("管理分类规则", fontSize = 12.5.sp)
                    }
                    Button(
                        onClick = { showAddRuleDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary, contentColor = Color.White),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("新增规则", fontSize = 12.5.sp)
                    }
                }

                HorizontalDivider(color = GlassStrokeSoft)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("收支分类管理", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = InkPrimary)
                    TextButton(onClick = { showAddCategoryDialog = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("新建分类")
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    categories.forEach { cat ->
                        FilterChip(
                            selected = false,
                            onClick = {
                                if (!cat.isSystem) viewModel.deleteCategory(cat)
                                else viewModel.postToast("系统预置分类不可删除，可新建自定义分类")
                            },
                            label = { Text(if (cat.isSystem) cat.name else "${cat.name} ×", fontSize = 12.sp) }
                        )
                    }
                }
            }
        }

        // 6. Collapsible Group D: Local Export & Backup
        item {
            CollapsibleSettingsCard(
                title = "数据导出与本地备份",
                summary = "100% 本机存储 · 支持 CSV 表格与 JSON 完整换机备份",
                expanded = backupExpanded,
                onToggle = { backupExpanded = !backupExpanded }
            ) {
                val dateStamp = remember { SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(Date()) }
                OutlinedButton(
                    onClick = { csvExporter.launch("HarvestBill_账单_$dateStamp.csv") },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("导出 CSV 表格（Excel 直接打开）")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { jsonExporter.launch("HarvestBill_备份_$dateStamp.json") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("JSON 备份", fontSize = 13.sp)
                    }
                    OutlinedButton(
                        onClick = { jsonImporter.launch(arrayOf("application/json", "*/*")) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("JSON 恢复", fontSize = 13.sp)
                    }
                }
            }
        }

        // 7. Collapsible Group E: Advanced Diagnostics, Simulation & Farm Display Toggle
        item {
            CollapsibleSettingsCard(
                title = "高级排查、模拟测试与扩展",
                summary = "捕获日志 ${logs.size} 条 · 模拟支付验证 · 调试浮球 · 农场入口开关",
                expanded = advancedExpanded,
                onToggle = { advancedExpanded = !advancedExpanded }
            ) {
                Text("一键模拟支付链路测试", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = InkPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { viewModel.simulatePayment(PaymentChannel.WECHAT) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A), contentColor = Color.White),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("模拟微信", fontSize = 12.5.sp)
                    }
                    Button(
                        onClick = { viewModel.simulatePayment(PaymentChannel.ALIPAY) },
                        colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary, contentColor = Color.White),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("模拟支付宝", fontSize = 12.5.sp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { viewModel.simulatePayment(PaymentChannel.JD) }, modifier = Modifier.weight(1f)) {
                        Text("模拟京东快捷", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { viewModel.simulatePayment(PaymentChannel.MEITUAN) }, modifier = Modifier.weight(1f)) {
                        Text("模拟美团月付", fontSize = 12.sp)
                    }
                }

                HorizontalDivider(color = GlassStrokeSoft)
                SettingSwitchRow(
                    "显示「OCR识屏 / 抓节点」调试浮球",
                    "用于手动截屏识图或导出页面节点适配新支付页",
                    settings.debugDumpOverlayEnabled
                ) { v -> viewModel.updateSettings { it.copy(debugDumpOverlayEnabled = v) } }

                OutlinedButton(onClick = { showLogsDialog = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("查看识别与节点抓包日志 (${logs.size})")
                }

                HorizontalDivider(color = GlassStrokeSoft)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Eco, contentDescription = null, tint = IncomeGreen, modifier = Modifier.size(20.dp))
                        Column {
                            Text("丰收农场入口", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = InkPrimary)
                            Text("在账单首页展示「前往农场」入口，联动记账与省钱", fontSize = 11.sp, color = InkSecondary)
                        }
                    }
                    Switch(
                        checked = settings.farmEnabled,
                        onCheckedChange = { enabled -> viewModel.updateSettings { it.copy(farmEnabled = enabled) } }
                    )
                }
                Text(
                    text = "农场 2.5D 等距建筑与景观素材致谢：Kenney — Sketch Town & Sketch Town Expansion（CC0 1.0 Public Domain）。",
                    fontSize = 11.sp,
                    color = InkSecondary,
                    lineHeight = 16.sp
                )
            }
        }

        // 8. Version & Manual In-App Update Card (always at the bottom of Settings)
        item(key = "version_update_card") {
            VersionUpdateCard(
                updateState = appUpdateState,
                onCheckUpdate = {
                    viewModel.checkForAppUpdate {
                        showUpdateDialog = true
                    }
                },
                onOpenUpdateDialog = { showUpdateDialog = true },
                onCancelDownload = { viewModel.cancelAppUpdateDownload() },
                onInstallNow = { viewModel.installDownloadedAppUpdate() }
            )
        }
    }

    if (showUpdateDialog) {
        val activeRelease = when (val st = appUpdateState) {
            is AppUpdateState.UpdateAvailable -> st.release
            is AppUpdateState.Downloading -> st.release
            is AppUpdateState.ReadyToInstall -> st.release
            is AppUpdateState.Error -> st.release
            else -> null
        }
        if (activeRelease != null) {
            AppUpdateDialog(
                release = activeRelease,
                updateState = appUpdateState,
                onDismiss = { showUpdateDialog = false },
                onDownload = { viewModel.downloadAppUpdate(activeRelease) },
                onCancelDownload = { viewModel.cancelAppUpdateDownload() },
                onInstall = { viewModel.installDownloadedAppUpdate() },
                onOpenBrowser = {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(activeRelease.htmlUrl))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }.onFailure {
                        viewModel.postToast("无法打开浏览器，请手动访问 GitHub Releases")
                    }
                }
            )
        } else {
            showUpdateDialog = false
        }
    }

    // All preserved dialogs
    if (showScheduledEditor) {
        ScheduledBillEditorSheet(
            initialItem = editingScheduledBill,
            initialPreset = pendingScheduledPreset,
            categories = categories,
            onDismiss = {
                showScheduledEditor = false
                editingScheduledBill = null
                pendingScheduledPreset = null
            },
            onSave = { existingId, title, amountCents, type, cat, channel, note, frequency, weekdaysMask, dayOfMonth, intervalDays, hour, minute, enabled ->
                viewModel.saveScheduledBill(
                    existingId = existingId,
                    title = title,
                    amountCents = amountCents,
                    type = type,
                    category = cat,
                    channel = channel,
                    note = note,
                    frequency = frequency,
                    weekdaysMask = weekdaysMask,
                    dayOfMonth = dayOfMonth,
                    intervalDays = intervalDays,
                    hour = hour,
                    minute = minute,
                    enabled = enabled
                )
                showScheduledEditor = false
                editingScheduledBill = null
                pendingScheduledPreset = null
            },
            onRunNow = { item ->
                viewModel.triggerScheduledBillNow(item)
                showScheduledEditor = false
                editingScheduledBill = null
                pendingScheduledPreset = null
            },
            onDelete = { item ->
                viewModel.deleteScheduledBill(item)
                showScheduledEditor = false
                editingScheduledBill = null
                pendingScheduledPreset = null
            }
        )
    }

    if (showModelPickerDialog) {
        val effectiveUrl = if (!useCustomProvider) AiCategoryClient.DEEPSEEK_BASE_URL else baseUrl
        ModelPickerDialog(
            models = fetchedModels,
            currentModel = modelName,
            onSelect = { chosen ->
                modelName = chosen
                viewModel.updateSettings {
                    it.copy(
                        aiUseCustomProvider = useCustomProvider,
                        aiBaseUrl = AiCategoryClient.normalizeBaseUrl(effectiveUrl),
                        aiApiKey = apiKey,
                        aiModel = chosen
                    )
                }
                viewModel.postToast("已选择并保存模型：$chosen")
                showModelPickerDialog = false
            },
            onDismiss = { showModelPickerDialog = false }
        )
    }

    if (showAddCategoryDialog) {
        AddCategoryDialog(
            onDismiss = { showAddCategoryDialog = false },
            onConfirm = { name, type ->
                viewModel.addCategory(name, type, "category", 0xFF2563EB)
                showAddCategoryDialog = false
            }
        )
    }

    if (showAddRuleDialog) {
        AddRuleDialog(
            categories = categories,
            onDismiss = { showAddRuleDialog = false },
            onConfirm = { kw, mode, cat ->
                viewModel.addRule(kw, mode, cat)
                showAddRuleDialog = false
            }
        )
    }

    if (showRulesDialog) {
        RulesListDialog(
            rules = rules,
            onDelete = { viewModel.deleteRule(it) },
            onDismiss = { showRulesDialog = false }
        )
    }

    if (showLogsDialog) {
        CaptureLogsDialog(
            logs = logs,
            onCopy = { raw ->
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("识别日志（脱敏）", raw)
                if (android.os.Build.VERSION.SDK_INT >= 24) {
                    clip.description.extras = android.os.PersistableBundle().apply {
                        putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
                    }
                }
                cm.setPrimaryClip(clip)
                viewModel.postToast("已复制脱敏日志")
            },
            onClear = { viewModel.clearLogs() },
            onDismiss = { showLogsDialog = false }
        )
    }

    if (showRuleManagerDialog) {
        DynamicRuleManagerDialog(
            currentFeedUrl = settings.customRuleFeedUrl,
            busy = ruleUpdating,
            onExportJson = {
                viewModel.exportCaptureRulesJsonAsync { raw ->
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("HarvestBillRules", raw))
                    viewModel.postToast("已复制当前规则 JSON 到剪贴板")
                }
            },
            onAddSimpleRule = { name, pkg, trigger, channel, type, isScreen ->
                viewModel.addSimpleCaptureRule(name, pkg, trigger, channel, type, isScreen) { ok ->
                    if (ok) showRuleManagerDialog = false
                }
            },
            onHotUpdateFromUrl = { url ->
                viewModel.hotUpdateCaptureRules(url) { ok ->
                    if (ok) showRuleManagerDialog = false
                }
            },
            onImportJson = { raw ->
                viewModel.importCaptureRulesJson(raw) { ok ->
                    if (ok) showRuleManagerDialog = false
                }
            },
            onReset = {
                viewModel.resetCaptureRules { ok ->
                    if (ok) showRuleManagerDialog = false
                }
            },
            onDismiss = { if (!ruleUpdating) showRuleManagerDialog = false }
        )
    }
}

@Composable
private fun CollapsibleSettingsCard(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    badgeText: String? = null,
    badgeUrgent: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = GlassCardBg),
        border = BorderStroke(1.dp, GlassCardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = title,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.5.sp,
                            color = InkPrimary
                        )
                        if (badgeText != null) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (badgeUrgent) BadgeMustBg else BadgeReadyBg,
                                border = BorderStroke(
                                    0.7.dp,
                                    if (badgeUrgent) BadgeMustBorder else Color(0xFFA7F3D0)
                                )
                            ) {
                                Text(
                                    text = badgeText,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (badgeUrgent) BadgeMustInk else BadgeReadyInk,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = summary,
                        fontSize = 11.5.sp,
                        color = InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = CircleShape,
                    color = if (expanded) GlassPrimarySoft else Color(0xFFF1F5F9),
                    modifier = Modifier.size(26.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (expanded) "收起" else "展开",
                            tint = if (expanded) GlassPrimary else InkSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HorizontalDivider(color = GlassStrokeSoft)
                    content()
                }
            }
        }
    }
}

@Composable
private fun RequiredPermissionRow(
    title: String,
    badgeText: String,
    badgeRequired: Boolean,
    subtitle: String,
    granted: Boolean,
    actionText: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.Error,
            contentDescription = null,
            tint = if (granted) IncomeGreen else if (badgeRequired) ExpenseRed else InkSecondary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, color = InkPrimary)
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (badgeRequired) BadgeMustBg else GlassPrimarySoft,
                    border = BorderStroke(
                        0.7.dp,
                        if (badgeRequired) BadgeMustBorder else Color(0xFFBFDBFE)
                    )
                ) {
                    Text(
                        text = badgeText,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (badgeRequired) BadgeMustInk else GlassPrimary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(subtitle, fontSize = 11.sp, color = InkSecondary, lineHeight = 15.sp)
        }
        Spacer(Modifier.width(6.dp))
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = if (granted) BadgeReadyBg else GlassPrimary,
            border = if (granted) BorderStroke(0.8.dp, Color(0xFFA7F3D0)) else null,
            modifier = Modifier.clickable(onClick = onClick)
        ) {
            Text(
                text = actionText,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (granted) BadgeReadyInk else Color.White,
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
private fun ModelPickerDialog(
    models: List<String>,
    currentModel: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(models, query) {
        val q = query.trim()
        if (q.isEmpty()) models else models.filter { it.contains(q, ignoreCase = true) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择模型 (${filtered.size})", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("搜索模型 ID…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (filtered.isEmpty()) {
                    Text("没有匹配的模型 ID", color = InkSecondary)
                } else {
                    LazyColumn(modifier = Modifier.height(320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(filtered, key = { it }) { id ->
                            val selected = id == currentModel
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) GlassPrimarySoft else GlassCanvasBg)
                                    .clickable { onSelect(id) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    id,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) GlassPrimary else InkPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                if (selected) Icon(Icons.Rounded.Check, contentDescription = null, tint = GlassPrimary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

@Composable
private fun AddCategoryDialog(onDismiss: () -> Unit, onConfirm: (String, TransactionType) -> Unit) {
    var name by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(TransactionType.EXPENSE) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建分类") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TransactionType.entries.forEach { t ->
                        FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t.label) })
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("分类名称") },
                    placeholder = { Text("如：宠物开销、数码硬件") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { if (name.isNotBlank()) onConfirm(name.trim(), type) },
                colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary, contentColor = Color.White)
            ) { Text("添加") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddRuleDialog(
    categories: List<CategoryEntity>,
    onDismiss: () -> Unit,
    onConfirm: (String, RuleMatchMode, CategoryEntity) -> Unit
) {
    var keyword by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(RuleMatchMode.CONTAINS_KEYWORD) }
    var selectedCatId by remember { mutableStateOf(categories.firstOrNull()?.id) }
    val selectedCat = categories.firstOrNull { it.id == selectedCatId } ?: categories.firstOrNull()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新增自动分类规则") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    label = { Text("商户名或关键词") },
                    placeholder = { Text("如：山姆、楼下包子铺") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(RuleMatchMode.EXACT_MERCHANT, RuleMatchMode.CONTAINS_KEYWORD).forEach { m ->
                        FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.label, fontSize = 12.sp) })
                    }
                }
                Text("命中后归入分类", fontSize = 12.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    categories.forEach { cat ->
                        FilterChip(
                            selected = selectedCat?.id == cat.id,
                            onClick = { selectedCatId = cat.id },
                            label = { Text(cat.name, fontSize = 11.sp) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cat = selectedCat ?: return@Button
                    if (keyword.isNotBlank()) onConfirm(keyword.trim(), mode, cat)
                },
                colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary, contentColor = Color.White)
            ) { Text("保存规则") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun RulesListDialog(
    rules: List<MerchantRuleEntity>,
    onDelete: (MerchantRuleEntity) -> Unit,
    onDismiss: () -> Unit
) {
    var onlyCustom by remember { mutableStateOf(true) }
    val shown = remember(rules, onlyCustom) {
        if (onlyCustom) rules.filter { it.source != RuleSource.BUILTIN.name } else rules
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("分类规则库 (${shown.size})") },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = onlyCustom, onClick = { onlyCustom = true }, label = { Text("自定义/学习") })
                    FilterChip(selected = !onlyCustom, onClick = { onlyCustom = false }, label = { Text("全部含内置") })
                }
                Spacer(Modifier.height(8.dp))
                if (shown.isEmpty()) {
                    Text("暂无自定义学习规则。在悬浮窗或账单详情中修改一次分类，系统会自动记住该商户。")
                } else {
                    LazyColumn(modifier = Modifier.height(340.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(shown, key = { it.id }) { rule ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(GlassCanvasBg)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${rule.keyword}  →  ${rule.categoryName}", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = InkPrimary)
                                    Text("${RuleMatchMode.fromName(rule.matchMode).label} · ${RuleSource.fromName(rule.source).label} · 命中${rule.hitCount}次", fontSize = 11.sp, color = InkSecondary)
                                }
                                IconButton(onClick = { onDelete(rule) }, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "删除", tint = ExpenseRed, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

@Composable
private fun ScheduledBillItemRow(
    item: ScheduledBillEntity,
    onEdit: () -> Unit,
    onToggle: (Boolean) -> Unit
) {
    val txType = TransactionType.fromName(item.type)
    val channel = PaymentChannel.fromName(item.paymentChannel)
    val cycleBadge = ScheduledBillPlanner.formatCycleBadge(item)
    val timeText = ScheduledBillPlanner.formatTime(item.hour, item.minute)
    val nextDesc = ScheduledBillPlanner.describeNextRun(item)
    val amountText = MoneyFormat.centsToDisplay(item.amountCents, txType)
    val amountColor = when {
        !item.enabled -> InkSecondary
        txType == TransactionType.EXPENSE -> ExpenseRed
        txType == TransactionType.INCOME -> IncomeGreen
        else -> TransferSlate
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (item.enabled) GlassCanvasBg else Color(0xFFF1F5F9),
        border = BorderStroke(0.9.dp, if (item.enabled) GlassStrokeSoft else Color(0xFFE2E8F0)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onEdit)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(11.dp),
                color = if (item.enabled) GlassPrimarySoft else Color(0xFFE2E8F0)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = cycleBadge,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (item.enabled) GlassPrimary else InkSecondary,
                        maxLines = 1
                    )
                    Text(
                        text = timeText,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (item.enabled) GlassPrimary else InkSecondary
                    )
                }
            }

            Spacer(Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (item.enabled) InkPrimary else InkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${item.categoryName} · ${channel.shortLabel} · $amountText",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = amountColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        append("下次：$nextDesc")
                        if (item.lastExecutedDate.isNotBlank()) {
                            append(" · 上次：${item.lastExecutedDate}")
                        }
                    },
                    fontSize = 11.sp,
                    color = InkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.width(6.dp))

            Switch(
                checked = item.enabled,
                onCheckedChange = onToggle
            )
        }
    }
}

@Composable
private fun VersionUpdateCard(
    updateState: AppUpdateState,
    onCheckUpdate: () -> Unit,
    onOpenUpdateDialog: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstallNow: () -> Unit
) {
    val hasRelease = when (updateState) {
        is AppUpdateState.UpdateAvailable,
        is AppUpdateState.Downloading,
        is AppUpdateState.ReadyToInstall -> true
        is AppUpdateState.Error -> updateState.release != null
        else -> false
    }

    val (statusText, statusColor) = when (updateState) {
        AppUpdateState.Idle -> "手动检查更新 · 不会后台自动联网" to InkSecondary
        AppUpdateState.Checking -> "正在检查 GitHub 最新版本…" to GlassPrimary
        is AppUpdateState.UpToDate -> "当前已是最新版本" to BadgeReadyInk
        is AppUpdateState.UpdateAvailable -> "发现新版本 v${updateState.release.versionName}" to GlassPrimary
        is AppUpdateState.Downloading -> {
            val pctText = if (updateState.progress >= 0f) {
                "${(updateState.progress * 100).toInt()}% · "
            } else {
                ""
            }
            val totalText = if (updateState.totalBytes > 0L) {
                " / ${AppUpdateManager.formatBytes(updateState.totalBytes)}"
            } else {
                ""
            }
            "正在下载 v${updateState.release.versionName}（$pctText${AppUpdateManager.formatBytes(updateState.downloadedBytes)}$totalText）" to GlassPrimary
        }
        is AppUpdateState.ReadyToInstall -> "v${updateState.release.versionName} 已下载完成，点击立即安装" to BadgeReadyInk
        is AppUpdateState.Error -> updateState.message to ExpenseRed
    }

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = GlassCardBg),
        border = BorderStroke(1.dp, GlassCardBorder),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (hasRelease) Modifier.clickable { onOpenUpdateDialog() } else Modifier)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(GlassPrimarySoft),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SystemUpdate,
                        contentDescription = null,
                        tint = GlassPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "版本与更新",
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = InkPrimary
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = GlassPrimarySoft
                        ) {
                            Text(
                                text = "v${BuildConfig.VERSION_NAME}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = GlassPrimary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = statusText,
                        fontSize = 11.5.sp,
                        color = statusColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                when (updateState) {
                    AppUpdateState.Checking -> {
                        OutlinedButton(
                            onClick = {},
                            enabled = false,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = GlassPrimary
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("检查中", fontSize = 12.sp)
                        }
                    }
                    is AppUpdateState.UpdateAvailable -> {
                        Button(
                            onClick = onOpenUpdateDialog,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = GlassPrimary,
                                contentColor = Color.White
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("去更新", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    is AppUpdateState.Downloading -> {
                        OutlinedButton(
                            onClick = onCancelDownload,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("取消", fontSize = 12.sp)
                        }
                    }
                    is AppUpdateState.ReadyToInstall -> {
                        Button(
                            onClick = onInstallNow,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = IncomeGreen,
                                contentColor = Color.White
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("立即安装", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    is AppUpdateState.Error -> {
                        if (updateState.release != null) {
                            Button(
                                onClick = onOpenUpdateDialog,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = GlassPrimary,
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("重试", fontSize = 12.sp)
                            }
                        } else {
                            OutlinedButton(
                                onClick = onCheckUpdate,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("重试", fontSize = 12.sp)
                            }
                        }
                    }
                    else -> {
                        OutlinedButton(
                            onClick = onCheckUpdate,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("检查更新", fontSize = 12.sp)
                        }
                    }
                }
            }

            if (updateState is AppUpdateState.Downloading) {
                if (updateState.progress >= 0f) {
                    LinearProgressIndicator(
                        progress = { updateState.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = GlassPrimary,
                        trackColor = GlassPrimarySoft
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = GlassPrimary,
                        trackColor = GlassPrimarySoft
                    )
                }
            }
        }
    }
}

@Composable
private fun AppUpdateDialog(
    release: AppReleaseInfo,
    updateState: AppUpdateState,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: () -> Unit,
    onOpenBrowser: () -> Unit
) {
    val context = LocalContext.current
    val isDownloading = updateState is AppUpdateState.Downloading
    val isReady = updateState is AppUpdateState.ReadyToInstall
    val needsInstallPerm = isReady && !AppUpdateManager.canInstallPackages(context)

    AlertDialog(
        onDismissRequest = { if (!isDownloading) onDismiss() },
        containerColor = Color.White,
        shape = RoundedCornerShape(24.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "发现新版本 v${release.versionName}",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = InkPrimary
                )
                Text(
                    text = buildString {
                        append("当前版本 v${BuildConfig.VERSION_NAME}")
                        if (release.apkSizeBytes > 0L) {
                            append(" · 安装包约 ${AppUpdateManager.formatBytes(release.apkSizeBytes)}")
                        }
                    },
                    fontSize = 12.sp,
                    color = InkSecondary
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = GlassCanvasBg,
                    border = BorderStroke(1.dp, GlassStrokeSoft),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = release.releaseNotes.ifBlank { "包含性能优化与已知问题修复，覆盖安装保留全部本地数据。" },
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                        color = InkPrimary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)
                    )
                }

                if (updateState is AppUpdateState.Downloading) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (updateState.progress >= 0f) {
                            LinearProgressIndicator(
                                progress = { updateState.progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                                color = GlassPrimary,
                                trackColor = GlassPrimarySoft
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                                color = GlassPrimary,
                                trackColor = GlassPrimarySoft
                            )
                        }
                        val pct = if (updateState.progress >= 0f) "${(updateState.progress * 100).toInt()}%" else "下载中"
                        val totalText = if (updateState.totalBytes > 0L) {
                            " / ${AppUpdateManager.formatBytes(updateState.totalBytes)}"
                        } else {
                            ""
                        }
                        Text(
                            text = "已下载 ${AppUpdateManager.formatBytes(updateState.downloadedBytes)}$totalText（$pct）",
                            fontSize = 12.sp,
                            color = GlassPrimary,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                if (isReady) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (needsInstallPerm) WarnCardBg else BadgeReadyBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (needsInstallPerm) {
                                "安装包已校验完成。首次应用内更新需授权「允许安装未知应用」，点击立即安装后按提示开启并返回。"
                            } else {
                                "安装包已校验完成，覆盖安装会保留全部本地账单与设置。"
                            },
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = if (needsInstallPerm) WarnAmberInk else BadgeReadyInk,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                if (updateState is AppUpdateState.Error) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = BadgeMustBg,
                        border = BorderStroke(1.dp, BadgeMustBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = updateState.message,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = BadgeMustInk,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                TextButton(
                    onClick = onOpenBrowser,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                ) {
                    Text("若下载较慢，可在浏览器中打开 GitHub Releases", fontSize = 11.5.sp, color = InkSecondary)
                }
            }
        },
        dismissButton = {
            if (isDownloading) {
                TextButton(onClick = onCancelDownload) {
                    Text("取消下载", color = ExpenseRed)
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text("稍后再说", color = InkSecondary)
                }
            }
        },
        confirmButton = {
            when {
                isDownloading -> {
                    TextButton(onClick = onDismiss) {
                        Text("后台下载", color = GlassPrimary)
                    }
                }
                isReady -> {
                    Button(
                        onClick = onInstall,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = IncomeGreen,
                            contentColor = Color.White
                        )
                    ) {
                        Text("立即安装")
                    }
                }
                else -> {
                    Button(
                        onClick = onDownload,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = GlassPrimary,
                            contentColor = Color.White
                        )
                    ) {
                        Text(if (updateState is AppUpdateState.Error) "重试下载" else "应用内下载更新")
                    }
                }
            }
        }
    )
}
