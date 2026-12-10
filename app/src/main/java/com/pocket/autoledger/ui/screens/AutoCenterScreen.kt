package com.pocket.autoledger.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pocket.autoledger.data.db.CaptureLogEntity
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.RecordMode
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.parser.DynamicRuleEngine
import com.pocket.autoledger.ui.MainViewModel
import com.pocket.autoledger.ui.components.GlassBrandLogo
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
import com.pocket.autoledger.util.HyperOsHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutoCenterScreen(viewModel: MainViewModel) {
    val context = LocalContext.current
    val health by viewModel.permissionHealth.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val logs by viewModel.captureLogs.collectAsStateWithLifecycle()
    val ruleStatus by viewModel.ruleEngineStatus.collectAsStateWithLifecycle()
    val ruleUpdating by viewModel.ruleUpdating.collectAsStateWithLifecycle()

    var hyperOsExpanded by remember { mutableStateOf(true) }
    var showLogsDialog by remember { mutableStateOf(false) }
    var showRuleManagerDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 122.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            val allCoreOk = settings.autoLedgerEnabled && health.accessibilityConnected && health.overlayGranted
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (allCoreOk) GlassPrimarySoft else Color(0xFFFFFBEB)
                ),
                border = BorderStroke(1.dp, GlassCardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlassBrandLogo(size = 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                !settings.autoLedgerEnabled -> "自动记账已暂停"
                                health.accessibilityConnected -> "HarvestBill 自动守护中"
                                else -> "请先开启无障碍与悬浮窗权限"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = InkPrimary
                        )
                        Text(
                            text = "无障碍：${if (health.accessibilityConnected) "运行中" else "未运行"}  ·  通知监听：${if (health.notificationListenerEnabled) "已授权" else "未开启"}",
                            fontSize = 12.sp,
                            color = InkSecondary
                        )
                    }
                    IconButton(onClick = { viewModel.refreshPermissions() }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新状态", tint = InkPrimary)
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
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("基础权限体检", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = InkPrimary)
                    PermissionRow("1. 无障碍服务（核心）", "用于识别微信、支付宝、京东、美团等支付成功页面", health.accessibilityConnected, if (health.accessibilityConnected) "已开启" else "去开启") {
                        HyperOsHelper.openAccessibilitySettings(context)
                    }
                    HorizontalDivider(color = GlassStrokeSoft)
                    PermissionRow("2. 悬浮窗权限（推荐）", "付款后弹出轻浮层核对分类，支持 5 秒自动入账", health.overlayGranted, if (health.overlayGranted) "已开启" else "去授权") {
                        HyperOsHelper.openOverlayPermissionSettings(context)
                    }
                    HorizontalDivider(color = GlassStrokeSoft)
                    PermissionRow("3. 通知使用权（息屏兜底）", "捕获免密代扣、微信/支付宝及银行短信动账推送", health.notificationListenerEnabled, if (health.notificationListenerEnabled) "已开启" else "去开启") {
                        HyperOsHelper.openNotificationListenerSettings(context)
                    }
                    HorizontalDivider(color = GlassStrokeSoft)
                    PermissionRow("4. 忽略电池优化", "减少后台被系统强杀或休眠概率", health.batteryOptimizationIgnored, if (health.batteryOptimizationIgnored) "已设置" else "去设置") {
                        HyperOsHelper.openIgnoreBatteryOptimization(context)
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
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { hyperOsExpanded = !hyperOsExpanded },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("小米 HyperOS 专属解锁与保活向导", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = GlassPrimary)
                            Text("解决侧载受限设置灰显、浮窗不弹与后台杀进程", fontSize = 12.sp, color = InkSecondary)
                        }
                        Icon(if (hyperOsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null)
                    }
                    if (hyperOsExpanded) {
                        Spacer(Modifier.height(12.dp))
                        HyperOsStepItem("步骤 1", "解除 Android 13+ 受限制的设置", "若无障碍开关灰显：点下方打开「应用信息」→ 右上角更多菜单 → 选择「允许受限制的设置」，再返回开无障碍。", "打开应用信息", onClick = { HyperOsHelper.openAppDetails(context) })
                        Spacer(Modifier.height(8.dp))
                        HyperOsStepItem("步骤 2", "开启小米「后台弹出界面」+「显示悬浮窗」", "HyperOS 需在小米权限管理中打开「后台弹出界面」，否则付款后浮窗会被拦截。", "打开小米权限管理", onClick = { HyperOsHelper.openXiaomiPermissionEditor(context) })
                        Spacer(Modifier.height(8.dp))
                        HyperOsStepItem("步骤 3", "开启「自启动」与省电策略「无限制」", "防止锁屏后无障碍服务掉线，建议两项都开启。", "去设自启动", "设省电无限制", onClick = { HyperOsHelper.openXiaomiAutoStart(context) }, onSecondaryClick = { HyperOsHelper.openXiaomiBatterySaver(context) })
                        Spacer(Modifier.height(8.dp))
                        HyperOsStepItem("步骤 4", "多任务卡片加锁", "上滑进入最近任务 → 长按本应用卡片 → 点击锁头图标，防止一键清理误杀。", null, onClick = {})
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
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("自动入账交互模式", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = InkPrimary)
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
                            Box(Modifier.size(16.dp).clip(CircleShape).background(if (selected) GlassPrimary else GlassStrokeSoft))
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(mode.label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = InkPrimary)
                                Text(mode.description, fontSize = 12.sp, color = InkSecondary)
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
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("监听范围与离线 OCR 兜底", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = InkPrimary)
                    SettingSwitchRow("启用自动记账总开关", "关闭后暂停所有无障碍和通知识别", settings.autoLedgerEnabled) { v -> viewModel.updateSettings { it.copy(autoLedgerEnabled = v) } }
                    SettingSwitchRow("监听微信支付", "识别支付成功、收款、红包与扫码转账", settings.listenWechat) { v -> viewModel.updateSettings { it.copy(listenWechat = v) } }
                    SettingSwitchRow("监听支付宝", "识别付款成功、个人收款码、花呗与余额宝", settings.listenAlipay) { v -> viewModel.updateSettings { it.copy(listenAlipay = v) } }
                    SettingSwitchRow("监听京东/淘宝/美团/抖音/拼多多/小红书/滴滴等", "识别白条、月付、先用后付、数字人民币与 App 内银行卡快捷支付", settings.listenEcommerce) { v -> viewModel.updateSettings { it.copy(listenEcommerce = v) } }
                    SettingSwitchRow("通知栏 & 银行动账短信兜底", "捕获免密代扣、银行 App 推送与小米短信银行扣款通知并跨渠道合并去重", settings.listenNotifications) { v -> viewModel.updateSettings { it.copy(listenNotifications = v) } }
                    SettingSwitchRow("离线轻量 OCR 自动兜底", "遇到小程序/WebView/加密页读不到文字时，本地自动截屏离线识别", settings.autoOcrFallbackEnabled) { v -> viewModel.updateSettings { it.copy(autoOcrFallbackEnabled = v) } }
                    SettingSwitchRow(
                        "未知账单 AI 语义兜底",
                        if (settings.aiEnabled && settings.aiApiKey.isNotBlank()) {
                            "本地规则未命中且疑似交易通知/页面时，脱敏交由已配置的 AI 补全提取（带冷却防发热）"
                        } else {
                            "需先在「设置 → AI 智能分类」中开启并填写 API Key 后生效"
                        },
                        settings.aiFallbackBillParseEnabled
                    ) { v -> viewModel.updateSettings { it.copy(aiFallbackBillParseEnabled = v) } }
                    SettingSwitchRow("摇一摇立即 OCR 识屏补记", "在任意冷门 App/停车缴费/小程序付款后轻摇手机触发识屏记账", settings.shakeToOcrEnabled) { v -> viewModel.updateSettings { it.copy(shakeToOcrEnabled = v) } }
                    SettingSwitchRow("记录内部转账类账单", "关闭则忽略提现/还款类内部划转", settings.recordTransfers) { v -> viewModel.updateSettings { it.copy(recordTransfers = v) } }
                    SettingSwitchRow("账单详情页补录（按需开启）", "查看历史账单详情页时触发识别，用于补记漏单", settings.recordBillDetailPage) { v -> viewModel.updateSettings { it.copy(recordBillDetailPage = v) } }
                    SettingSwitchRow("常驻静音守护通知（HyperOS 推荐）", "降低系统回收后台进程概率，可在通知栏折叠", settings.keepAliveNotification) { v -> viewModel.updateSettings { it.copy(keepAliveNotification = v) } }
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
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("动态规则引擎（免发版热更新）", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = InkPrimary)
                            Text(
                                "${ruleStatus.sourceLabel} · v${ruleStatus.version}（通知 ${ruleStatus.notificationRuleCount} 条 · 识屏 ${ruleStatus.screenRuleCount} 条）",
                                fontSize = 12.sp,
                                color = InkSecondary
                            )
                        }
                    }
                    Text(
                        "将第三方 App 支付页和银行通知规则外置为 JSON，App 改版或新增小众银行时可直接热更新或自定义规则，无需重新安装。",
                        fontSize = 12.sp,
                        color = InkSecondary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { viewModel.hotUpdateCaptureRules() },
                            enabled = !ruleUpdating,
                            colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary, contentColor = Color.White),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (ruleUpdating) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White
                                )
                            } else {
                                Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(17.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(if (ruleUpdating) "更新中…" else "检查热更新", fontSize = 13.sp)
                        }
                        OutlinedButton(
                            onClick = { showRuleManagerDialog = true },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("新增 / 管理规则", fontSize = 13.sp)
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
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("模拟测试与真机适配调试", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = InkPrimary)
                    Text("无需真实消费，一键验证「自动分类 → 悬浮窗/静默入账 → 统计」全链路：", fontSize = 12.sp, color = InkSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { viewModel.simulatePayment(PaymentChannel.WECHAT) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A), contentColor = Color.White),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("模拟微信", fontSize = 13.sp)
                        }
                        Button(
                            onClick = { viewModel.simulatePayment(PaymentChannel.ALIPAY) },
                            colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary, contentColor = Color.White),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("模拟支付宝", fontSize = 13.sp)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { viewModel.simulatePayment(PaymentChannel.JD) }, modifier = Modifier.weight(1f)) {
                            Text("模拟京东白条/快捷", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { viewModel.simulatePayment(PaymentChannel.MEITUAN) }, modifier = Modifier.weight(1f)) {
                            Text("模拟美团月付", fontSize = 12.sp)
                        }
                    }
                    HorizontalDivider(color = GlassStrokeSoft)
                    SettingSwitchRow("显示「OCR识屏 / 抓节点」双功能浮球", "点 OCR识屏 可对任意页面手动识图记账；点 抓节点 可导出节点供规则适配", settings.debugDumpOverlayEnabled) { v ->
                        viewModel.updateSettings { it.copy(debugDumpOverlayEnabled = v) }
                    }
                    OutlinedButton(onClick = { showLogsDialog = true }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("查看识别与节点抓包日志 (${logs.size})")
                    }
                }
            }
        }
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

internal fun countRequiredAutoPermissionsTotal(settings: com.pocket.autoledger.data.prefs.AppSettings): Int =
    if (settings.recordMode == RecordMode.FLOATING_CONFIRM) 4 else 3

internal fun countMissingRequiredAutoPermissions(
    settings: com.pocket.autoledger.data.prefs.AppSettings,
    health: com.pocket.autoledger.util.PermissionHealth
): Int {
    if (!settings.autoLedgerEnabled) return 0
    var missing = 0
    if (!health.accessibilityConnected) missing++
    if (!health.notificationListenerEnabled) missing++
    if (!health.batteryOptimizationIgnored) missing++
    if (settings.recordMode == RecordMode.FLOATING_CONFIRM && !health.overlayGranted) missing++
    return missing
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DynamicRuleManagerDialog(
    currentFeedUrl: String,
    busy: Boolean,
    onExportJson: () -> Unit,
    onAddSimpleRule: (String, String, String, PaymentChannel, TransactionType, Boolean) -> Unit,
    onHotUpdateFromUrl: (String) -> Unit,
    onImportJson: (String) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    var modeTab by remember { mutableIntStateOf(0) } // 0 = 快捷新增规则, 1 = JSON/远程源管理
    var ruleName by remember { mutableStateOf("") }
    var pkgPattern by remember { mutableStateOf("") }
    var triggerKeyword by remember { mutableStateOf("") }
    var isScreenRule by remember { mutableStateOf(false) }
    var notificationType by remember { mutableStateOf(TransactionType.EXPENSE) }
    var selectedChannel by remember { mutableStateOf(PaymentChannel.BANK) }

    var feedUrl by remember { mutableStateOf(currentFeedUrl.ifBlank { DynamicRuleEngine.DEFAULT_RULE_FEED_URL }) }
    var jsonInput by remember { mutableStateOf("") }
    val canSaveSimple = ruleName.isNotBlank() && pkgPattern.isNotBlank() && triggerKeyword.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("动态规则管理", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = modeTab == 0,
                        onClick = { modeTab = 0 },
                        label = { Text("快捷新增", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = modeTab == 1,
                        onClick = { modeTab = 1 },
                        label = { Text("热更新源 / JSON", fontSize = 12.sp) }
                    )
                }

                if (modeTab == 0) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !isScreenRule,
                            onClick = { isScreenRule = false },
                            label = { Text("通知/短信规则", fontSize = 12.sp) }
                        )
                        FilterChip(
                            selected = isScreenRule,
                            onClick = { isScreenRule = true },
                            label = { Text("页面识屏规则", fontSize = 12.sp) }
                        )
                    }
                    OutlinedTextField(
                        value = ruleName,
                        onValueChange = { ruleName = it },
                        label = { Text("规则名称（如：XX农商行消费）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pkgPattern,
                        onValueChange = { pkgPattern = it },
                        label = { Text(if (isScreenRule) "应用包名（如 com.xx.app）" else "包名或关键词（如 mms / bank）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = triggerKeyword,
                        onValueChange = { triggerKeyword = it },
                        label = { Text(if (isScreenRule) "页面触发词（如：购买成功）" else "通知关键词（如：XX银行）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            PaymentChannel.BANK,
                            PaymentChannel.DOUYIN,
                            PaymentChannel.WECHAT,
                            PaymentChannel.ALIPAY,
                            PaymentChannel.OTHER
                        ).forEach { ch ->
                            FilterChip(
                                selected = selectedChannel == ch,
                                onClick = { selectedChannel = ch },
                                label = { Text(ch.shortLabel, fontSize = 11.sp) }
                            )
                        }
                    }
                    if (!isScreenRule) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(TransactionType.EXPENSE, TransactionType.INCOME).forEach { tp ->
                                FilterChip(
                                    selected = notificationType == tp,
                                    onClick = { notificationType = tp },
                                    label = { Text(tp.label, fontSize = 11.sp) }
                                )
                            }
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = feedUrl,
                        onValueChange = { feedUrl = it },
                        label = { Text("HTTPS 规则库热更新地址") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = jsonInput,
                        onValueChange = { jsonInput = it },
                        label = { Text("粘贴自定义规则 JSON（可选）") },
                        minLines = 4,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onExportJson,
                            enabled = !busy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("导出复制 JSON", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = onReset,
                            enabled = !busy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("恢复内置默认", fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (modeTab == 0) {
                TextButton(
                    enabled = !busy && canSaveSimple,
                    onClick = {
                        onAddSimpleRule(ruleName, pkgPattern, triggerKeyword, selectedChannel,
                            if (isScreenRule) TransactionType.EXPENSE else notificationType, isScreenRule)
                    }
                ) { Text(if (busy) "保存中…" else "保存生效") }
            } else {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        if (jsonInput.isNotBlank()) {
                            onImportJson(jsonInput)
                        } else {
                            onHotUpdateFromUrl(feedUrl)
                        }
                    }
                ) { Text(if (busy) "处理中…" else if (jsonInput.isNotBlank()) "导入 JSON" else "拉取热更新") }
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun PermissionRow(title: String, subtitle: String, granted: Boolean, actionText: String, onClick: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.Error, contentDescription = null, tint = if (granted) IncomeGreen else ExpenseRed, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium, fontSize = 14.sp, color = InkPrimary)
            Text(subtitle, fontSize = 11.sp, color = InkSecondary)
        }
        TextButton(onClick = onClick) {
            Text(actionText, color = if (granted) IncomeGreen else GlassPrimary)
        }
    }
}

@Composable
internal fun HyperOsStepItem(
    step: String,
    title: String,
    desc: String,
    btnText: String?,
    secondaryBtnText: String? = null,
    onClick: () -> Unit,
    onSecondaryClick: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(GlassCanvasBg)
            .padding(12.dp)
    ) {
        Text("$step · $title", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = InkPrimary)
        Spacer(Modifier.height(4.dp))
        Text(desc, fontSize = 12.sp, color = InkSecondary, lineHeight = 17.sp)
        if (btnText != null) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                    Text(btnText, fontSize = 12.sp)
                }
                if (secondaryBtnText != null && onSecondaryClick != null) {
                    OutlinedButton(onClick = onSecondaryClick, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                        Text(secondaryBtnText, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingSwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium, fontSize = 14.sp, color = InkPrimary)
            Text(subtitle, fontSize = 11.sp, color = InkSecondary)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
internal fun CaptureLogsDialog(
    logs: List<CaptureLogEntity>,
    onCopy: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("识别与抓包日志", fontWeight = FontWeight.Bold)
                IconButton(onClick = onClear) { Icon(Icons.Rounded.DeleteSweep, contentDescription = "清空") }
            }
        },
        text = {
            if (logs.isEmpty()) {
                Text("暂无识别记录。")
            } else {
                LazyColumn(modifier = Modifier.height(380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(logs, key = { it.id }) { log ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(GlassCanvasBg)
                                .padding(10.dp)
                        ) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("${fmt.format(Date(log.timestamp))} · ${log.status}", fontSize = 11.sp, color = GlassPrimary, fontWeight = FontWeight.SemiBold)
                                IconButton(onClick = { onCopy("识别状态：${log.status}；摘要与节点正文已省略") }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = "复制", modifier = Modifier.size(16.dp))
                                }
                            }
                            Text(log.summary, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = InkPrimary)
                            if (log.rawText.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(log.rawText.take(260), fontSize = 11.sp, color = InkSecondary)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}
