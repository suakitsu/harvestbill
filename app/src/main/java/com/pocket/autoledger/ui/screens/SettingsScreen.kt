package com.pocket.autoledger.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocket.autoledger.classifier.AiCategoryClient
import com.pocket.autoledger.data.db.CategoryEntity
import com.pocket.autoledger.data.db.MerchantRuleEntity
import com.pocket.autoledger.data.model.RuleMatchMode
import com.pocket.autoledger.data.model.RuleSource
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.ui.MainViewModel
import com.pocket.autoledger.ui.theme.ExpenseRed
import com.pocket.autoledger.ui.theme.GlassCanvasBg
import com.pocket.autoledger.ui.theme.GlassCardBg
import com.pocket.autoledger.ui.theme.GlassCardBorder
import com.pocket.autoledger.ui.theme.GlassPrimary
import com.pocket.autoledger.ui.theme.GlassPrimarySoft
import com.pocket.autoledger.ui.theme.IncomeGreen
import com.pocket.autoledger.ui.theme.InkPrimary
import com.pocket.autoledger.ui.theme.InkSecondary
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(viewModel: MainViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val rules by viewModel.rules.collectAsStateWithLifecycle()
    val fetchedModels by viewModel.fetchedModels.collectAsStateWithLifecycle()
    val isFetchingModels by viewModel.isFetchingModels.collectAsStateWithLifecycle()

    var useCustomProvider by remember(settings.aiUseCustomProvider) { mutableStateOf(settings.aiUseCustomProvider) }
    var baseUrl by remember(settings.aiBaseUrl, settings.aiUseCustomProvider) {
        mutableStateOf(if (settings.aiUseCustomProvider) settings.aiBaseUrl else AiCategoryClient.DEEPSEEK_BASE_URL)
    }
    var apiKey by remember(settings.aiApiKey) { mutableStateOf(settings.aiApiKey) }
    var modelName by remember(settings.aiModel) { mutableStateOf(settings.aiModel) }

    var showModelPickerDialog by remember { mutableStateOf(false) }
    var showAddCategoryDialog by remember { mutableStateOf(false) }
    var showAddRuleDialog by remember { mutableStateOf(false) }
    var showRulesDialog by remember { mutableStateOf(false) }

    fun writeBackup(uri: android.net.Uri, csv: Boolean) {
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val text = if (csv) viewModel.exportCsv() else viewModel.exportJson()
                val stream = context.contentResolver.openOutputStream(uri)
                    ?: error("无法打开目标文件")
                stream.bufferedWriter(Charsets.UTF_8).use { it.write(text) }
                viewModel.postToast(if (csv) "CSV 账单导出成功" else "JSON 完整备份已保存")
            } catch (e: kotlinx.coroutines.CancellationException) {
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
        if (uri != null) scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val text = (context.contentResolver.openInputStream(uri)
                    ?: error("无法打开备份文件")).use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        require(out.size() + n <= 64 * 1024 * 1024) { "备份超过 64 MB" }
                        out.write(buf, 0, n)
                    }
                    out.toString("UTF-8")
                }
                require(text.isNotBlank()) { "备份文件为空" }
                viewModel.importJson(text)
            } catch (e: kotlinx.coroutines.CancellationException) {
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

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 122.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // AI classifier configuration: DeepSeek Official (2026 V4) default + User Custom Third-Party
        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = GlassCardBg),
                border = BorderStroke(1.dp, GlassCardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.SmartToy, contentDescription = null, tint = GlassPrimary)
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("AI 智能分类与对话管家（可选）", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = InkPrimary)
                            Text("开启后同时驱动冷门商户自动分类、记账助手与账单小管家（流式对话），默认 DeepSeek 官方，支持自定义三方渠道", fontSize = 11.sp, color = InkSecondary)
                        }
                        Switch(checked = settings.aiEnabled, onCheckedChange = { enabled -> viewModel.updateSettings { it.copy(aiEnabled = enabled) } })
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("显示 App 内 AI 悬浮球", fontWeight = FontWeight.Medium, fontSize = 13.sp, color = InkPrimary)
                            Text("仅在应用内贴边显示（0 后台耗电），关闭后可从首页右上角入口打开", fontSize = 11.sp, color = InkSecondary)
                        }
                        Switch(
                            checked = settings.floatingAiOrbEnabled,
                            onCheckedChange = { enabled -> viewModel.updateSettings { it.copy(floatingAiOrbEnabled = enabled) } }
                        )
                    }

                    if (settings.aiEnabled) {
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
                            Text("官方接口：https://api.deepseek.com（推荐 deepseek-chat，深度推理可选 deepseek-reasoner）", fontSize = 11.sp, color = InkSecondary)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                AiCategoryClient.DEEPSEEK_RECOMMENDED_MODELS.forEach { dsModel ->
                                    FilterChip(selected = modelName == dsModel, onClick = { modelName = dsModel }, label = { Text(dsModel, fontSize = 12.sp) })
                                }
                            }
                        } else {
                            OutlinedTextField(
                                value = baseUrl,
                                onValueChange = { changeBaseUrl(it) },
                                label = { Text("自定义 Base URL（OpenAI 兼容）") },
                                placeholder = { Text("https://你的中转或三方域名/v1") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            label = { Text("API Key（仅保存在本机）") },
                            placeholder = { Text("sk-...") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = modelName,
                            onValueChange = { modelName = it },
                            label = { Text("Model ID（可手填或下方自动拉取）") },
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
                                Text(if (fetchedModels.isNotEmpty()) "刷新模型列表（已获取 ${fetchedModels.size} 个）" else "自动获取模型列表并选择（GET /models）")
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
                            OutlinedButton(onClick = { viewModel.testAiConnection(effectiveUrl, apiKey, modelName) }, modifier = Modifier.weight(1f)) {
                                Text("测试分类")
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
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("自动分类规则库", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = InkPrimary)
                    Text("当前共有 ${rules.size} 条规则（含 $userLearnedCount 条手动/AI学习的商户记忆）", fontSize = 12.sp, color = InkSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showRulesDialog = true }, modifier = Modifier.weight(1f)) { Text("管理规则库") }
                        Button(onClick = { showAddRuleDialog = true }, colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary, contentColor = Color.White), modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("新增规则")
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
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("收支分类管理", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = InkPrimary)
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
        }

        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = GlassCardBg),
                border = BorderStroke(1.dp, GlassCardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("数据导出与本地备份", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = InkPrimary)
                    Text("所有账单数据 100% 存储在手机本地数据库，支持随时导出 Excel (CSV) 或 JSON 换机恢复。", fontSize = 12.sp, color = InkSecondary)
                    val dateStamp = remember { SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(Date()) }
                    OutlinedButton(onClick = { csvExporter.launch("HarvestBill_账单_$dateStamp.csv") }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("导出 CSV 表格（Excel 直接打开）")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { jsonExporter.launch("HarvestBill_备份_$dateStamp.json") }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("JSON 备份", fontSize = 13.sp)
                        }
                        OutlinedButton(onClick = { jsonImporter.launch(arrayOf("application/json", "*/*")) }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("JSON 恢复", fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        // Harvest Farm Gameplay Toggle & Open-Source Art Credits
        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = GlassCardBg),
                border = BorderStroke(1.dp, GlassCardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                                Text("丰收农场（2.5D 省钱种田）", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = InkPrimary)
                                Text("在账单首页展示「前往农场」入口，联动记账与预算省钱", fontSize = 11.sp, color = InkSecondary)
                            }
                        }
                        Switch(
                            checked = settings.farmEnabled,
                            onCheckedChange = { enabled ->
                                viewModel.updateSettings { it.copy(farmEnabled = enabled) }
                            }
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
        }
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
                OutlinedTextField(value = query, onValueChange = { query = it }, placeholder = { Text("搜索模型 ID…") }, singleLine = true, modifier = Modifier.fillMaxWidth())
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
                                Text(id, fontSize = 13.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, color = if (selected) GlassPrimary else InkPrimary, modifier = Modifier.weight(1f))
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
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("分类名称") }, placeholder = { Text("如：宠物开销、数码硬件") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(onClick = { if (name.isNotBlank()) onConfirm(name.trim(), type) }, colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary, contentColor = Color.White)) { Text("添加") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddRuleDialog(categories: List<CategoryEntity>, onDismiss: () -> Unit, onConfirm: (String, RuleMatchMode, CategoryEntity) -> Unit) {
    var keyword by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(RuleMatchMode.CONTAINS_KEYWORD) }
    var selectedCat by remember { mutableStateOf(categories.firstOrNull()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新增自动分类规则") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = keyword, onValueChange = { keyword = it }, label = { Text("商户名或关键词") }, placeholder = { Text("如：山姆、楼下包子铺") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(RuleMatchMode.EXACT_MERCHANT, RuleMatchMode.CONTAINS_KEYWORD).forEach { m ->
                        FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.label, fontSize = 12.sp) })
                    }
                }
                Text("命中后归入分类", fontSize = 12.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    categories.forEach { cat ->
                        FilterChip(selected = selectedCat?.id == cat.id, onClick = { selectedCat = cat }, label = { Text(cat.name, fontSize = 11.sp) })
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
private fun RulesListDialog(rules: List<MerchantRuleEntity>, onDelete: (MerchantRuleEntity) -> Unit, onDismiss: () -> Unit) {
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
