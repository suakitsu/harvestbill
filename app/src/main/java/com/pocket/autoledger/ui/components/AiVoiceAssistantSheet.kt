package com.pocket.autoledger.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.pocket.autoledger.data.db.AiAssistantMode
import com.pocket.autoledger.data.db.CategoryEntity
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.export.ExportFormat
import com.pocket.autoledger.ui.AssistantBillDraft
import com.pocket.autoledger.ui.AssistantMessage
import com.pocket.autoledger.ui.MainViewModel
import com.pocket.autoledger.ui.theme.ExpenseRed
import com.pocket.autoledger.ui.theme.GlassAccent
import com.pocket.autoledger.ui.theme.GlassCanvasBg
import com.pocket.autoledger.ui.theme.GlassCardBg
import com.pocket.autoledger.ui.theme.GlassCardBorder
import com.pocket.autoledger.ui.theme.GlassCardSolid
import com.pocket.autoledger.ui.theme.GlassPrimary
import com.pocket.autoledger.ui.theme.GlassPrimarySoft
import com.pocket.autoledger.ui.theme.GlassStrokeSoft
import com.pocket.autoledger.ui.theme.IncomeGreen
import com.pocket.autoledger.ui.theme.InkPrimary
import com.pocket.autoledger.ui.theme.InkSecondary
import com.pocket.autoledger.ui.theme.TransferSlate
import com.pocket.autoledger.ui.theme.categoryIconForKey
import com.pocket.autoledger.util.HyperOsHelper
import com.pocket.autoledger.util.VoiceListenState
import com.pocket.autoledger.util.VoiceRecognizerHelper
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val AssistantSmoothEasing = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiVoiceAssistantSheet(
    viewModel: MainViewModel,
    onEditDraft: (messageId: String, draft: AssistantBillDraft) -> Unit,
    onDismiss: () -> Unit,
    onOpenAiSettings: () -> Unit
) {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val inputFocusRequester = remember { FocusRequester() }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val mode by viewModel.assistantMode.collectAsStateWithLifecycle()
    val messages by viewModel.assistantMessages.collectAsStateWithLifecycle()
    val sessions by viewModel.assistantSessions.collectAsStateWithLifecycle()
    val activeSessionId by viewModel.activeSessionId.collectAsStateWithLifecycle()
    val autoApproveSession by viewModel.autoApproveSession.collectAsStateWithLifecycle()
    val isThinking by viewModel.isAssistantThinking.collectAsStateWithLifecycle()
    val assistantBanner by viewModel.assistantBanner.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()

    val aiConfigured = settings.aiEnabled && settings.aiApiKey.isNotBlank()
    val categoryMap = remember(categories) { categories.associateBy { it.id } }
    val dateFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA) }

    var showHistory by remember { mutableStateOf(false) }
    var pendingSaveFilePath by remember { mutableStateOf<String?>(null) }

    // SAF document saver for Excel / PDF / CSV exports
    val exportDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val path = pendingSaveFilePath
        pendingSaveFilePath = null
        if (uri != null && !path.isNullOrBlank()) {
            viewModel.saveExportedFileToUri(path, uri)
        }
    }

    // TextFieldValue lets streaming voice text flow directly inside the input box with cursor at end
    var inputValue by remember { mutableStateOf(TextFieldValue("")) }
    var textBeforeHold by remember { mutableStateOf("") }
    var usedVoiceForInput by remember { mutableStateOf(false) }

    var voiceState by remember { mutableStateOf(VoiceListenState.IDLE) }
    var isFingerHolding by remember { mutableStateOf(false) }
    var isSlideUpCancel by remember { mutableStateOf(false) }
    var rmsLevel by remember { mutableFloatStateOf(0f) }
    var voiceStatusTip by remember { mutableStateOf<String?>(null) }
    var rejectedEnginePackage by remember { mutableStateOf<String?>(null) }
    var systemSpeechUnavailable by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()

    fun mergeWithPrefix(prefix: String, spoken: String): String {
        val cleanSpoken = spoken.trim()
        if (prefix.isBlank()) return cleanSpoken
        if (cleanSpoken.isBlank()) return prefix
        val sep = if (prefix.last() in charArrayOf('，', '。', '、', ',', ' ')) "" else "，"
        return "$prefix$sep$cleanSpoken"
    }

    fun focusInputForImeVoice(tip: String) {
        voiceStatusTip = tip
        runCatching { inputFocusRequester.requestFocus() }
        keyboardController?.show()
    }

    val voiceHelper = remember(context) {
        VoiceRecognizerHelper(
            context = context,
            onStateChanged = { st -> voiceState = st },
            onRmsChanged = { rmsLevel = it },
            onLiveTextChanged = { liveSpoken ->
                val merged = mergeWithPrefix(textBeforeHold, liveSpoken)
                inputValue = TextFieldValue(text = merged, selection = TextRange(merged.length))
                if (liveSpoken.isNotBlank()) {
                    usedVoiceForInput = true
                    voiceStatusTip = null
                }
            },
            onHoldFinished = { finalSpoken ->
                val merged = mergeWithPrefix(textBeforeHold, finalSpoken)
                inputValue = TextFieldValue(text = merged, selection = TextRange(merged.length))
                if (finalSpoken.isNotBlank()) {
                    usedVoiceForInput = true
                }
            },
            onError = { message, suggestImeVoice, enginePkg ->
                isFingerHolding = false
                isSlideUpCancel = false
                rejectedEnginePackage = enginePkg
                if (suggestImeVoice) {
                    systemSpeechUnavailable = true
                    focusInputForImeVoice(message)
                } else {
                    voiceStatusTip = message
                }
            }
        )
    }

    DisposableEffect(voiceHelper) {
        onDispose { voiceHelper.destroy() }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            voiceStatusTip = "麦克风已授权，现在可以按住左下角麦克风说话、松开停止"
        } else {
            focusInputForImeVoice("未授予麦克风权限，你仍可直接用输入法语音或打字")
        }
    }

    LaunchedEffect(assistantBanner) {
        if (!assistantBanner.isNullOrBlank()) {
            delay(2600L)
            viewModel.consumeAssistantBanner()
        }
    }

    val lastMsg = messages.lastOrNull()
    val lastMsgLen = lastMsg?.text?.length ?: 0
    val lastMsgCards = (lastMsg?.bills?.size ?: 0) + (lastMsg?.actions?.size ?: 0)
    LaunchedEffect(messages.size, lastMsgLen, lastMsgCards, showHistory) {
        if (!showHistory && messages.isNotEmpty()) {
            val lastIdx = (messages.size - 1).coerceAtLeast(0)
            runCatching { listState.scrollToItem(index = lastIdx, scrollOffset = 10_000) }
        }
    }

    fun maySend() = inputValue.text.isNotBlank() && !isThinking &&
        !viewModel.isAssistantThinking.value && !isFingerHolding && voiceState == VoiceListenState.IDLE

    fun sendCurrentText() {
        val text = inputValue.text.trim()
        if (!maySend()) return
        val fromVoice = usedVoiceForInput
        inputValue = TextFieldValue("")
        textBeforeHold = ""
        usedVoiceForInput = false
        voiceStatusTip = null
        showHistory = false
        viewModel.sendAssistantMessage(text, fromVoice = fromVoice)
    }

    val latestIsThinking by rememberUpdatedState(isThinking)
    val latestSystemUnavailable by rememberUpdatedState(systemSpeechUnavailable)
    val latestInputText by rememberUpdatedState(inputValue.text)

    val cancelDragThresholdPx = with(density) { 64.dp.toPx() }
    val maxSheetHeightDp = (config.screenHeightDp * 0.88f).coerceIn(440f, 800f).dp

    ModalBottomSheet(
        onDismissRequest = {
            voiceHelper.cancel()
            onDismiss()
        },
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = GlassCanvasBg,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 620.dp)
                    .fillMaxWidth()
                    .heightIn(min = 400.dp, max = maxSheetHeightDp)
            ) {
                // Sheet Handle
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, bottom = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(38.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(GlassStrokeSoft)
                    )
                }

                // Top Header: Brand Icon + Dual-Mode Segmented Control + History / New Chat / Close
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(GlassAccent, GlassPrimary))),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    GlassSegmentedControl(
                        items = AiAssistantMode.entries,
                        selectedItem = mode,
                        labelProvider = { it.label },
                        activeColorProvider = { m ->
                            if (m == AiAssistantMode.STEWARD) IncomeGreen else GlassPrimary
                        },
                        onSelect = { targetMode ->
                            showHistory = false
                            viewModel.setAssistantMode(targetMode)
                        },
                        height = 34.dp,
                        containerColor = GlassCardSolid,
                        borderColor = GlassStrokeSoft,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )

                    IconButton(
                        onClick = { showHistory = !showHistory },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = "历史对话",
                            tint = if (showHistory) GlassPrimary else InkSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            showHistory = false
                            viewModel.startNewAssistantSession(mode)
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "新建对话",
                            tint = InkSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            voiceHelper.cancel()
                            onDismiss()
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            tint = InkSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Sub-header status strip: AI Engine Pill + Session Auto-Approve Toggle (in Steward Mode)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (aiConfigured) GlassPrimarySoft else Color(0xFFF1F5F9),
                        border = BorderStroke(
                            0.8.dp,
                            if (aiConfigured) GlassPrimary.copy(alpha = 0.25f) else GlassStrokeSoft
                        ),
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clickable {
                                voiceHelper.cancel()
                                onDismiss()
                                onOpenAiSettings()
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (aiConfigured) IncomeGreen else InkSecondary)
                            )
                            Text(
                                text = if (aiConfigured) "AI 流式 · ${settings.aiModel}" else "离线模式 · 去配AI",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (aiConfigured) GlassPrimary else InkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = null,
                                tint = if (aiConfigured) GlassPrimary else InkSecondary,
                                modifier = Modifier.size(11.dp)
                            )
                        }
                    }

                    Spacer(Modifier.weight(0.001f))

                    if (mode == AiAssistantMode.STEWARD) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (autoApproveSession) Color(0xFFECFDF5) else Color(0xFFF8FAFC),
                            border = BorderStroke(
                                0.8.dp,
                                if (autoApproveSession) IncomeGreen.copy(alpha = 0.45f) else GlassStrokeSoft
                            ),
                            modifier = Modifier.clickable {
                                viewModel.setAutoApproveSession(!autoApproveSession)
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Shield,
                                    contentDescription = null,
                                    tint = if (autoApproveSession) IncomeGreen else InkSecondary,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = if (autoApproveSession) "本次对话全部允许：开" else "操作需二次审核",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (autoApproveSession) Color(0xFF047857) else InkSecondary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    } else if (sessions.isNotEmpty()) {
                        Text(
                            text = "已保存 ${sessions.size} 段历史对话",
                            fontSize = 10.sp,
                            color = InkSecondary,
                            modifier = Modifier.clickable { showHistory = true }
                        )
                    }
                }

                HorizontalDivider(color = GlassStrokeSoft)

                // Inline confirmation banner
                AnimatedVisibility(
                    visible = !assistantBanner.isNullOrBlank(),
                    enter = expandVertically(tween(180, easing = AssistantSmoothEasing)) + fadeIn(tween(160)),
                    exit = shrinkVertically(tween(180, easing = AssistantSmoothEasing)) + fadeOut(tween(140))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFFECFDF5))
                            .border(0.9.dp, Color(0xFFA7F3D0), RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = IncomeGreen,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = assistantBanner.orEmpty(),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF047857),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (showHistory) {
                    AiHistoryPanel(
                        sessions = sessions,
                        activeSessionId = activeSessionId,
                        onSelectSession = { sid ->
                            viewModel.loadAssistantSession(sid)
                            showHistory = false
                        },
                        onDeleteSession = { sid -> viewModel.deleteAssistantSession(sid) },
                        onClearAll = { viewModel.clearAllAssistantSessions() },
                        onNewChat = {
                            viewModel.startNewAssistantSession(mode)
                            showHistory = false
                        },
                        onBack = { showHistory = false },
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    // Chat Stream
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (messages.isEmpty()) {
                            item(key = "welcome_${mode.name}") {
                                if (mode == AiAssistantMode.STEWARD) {
                                    StewardWelcomeCard(
                                        aiConfigured = aiConfigured,
                                        onSampleClick = { sample ->
                                            viewModel.sendAssistantMessage(sample, fromVoice = false)
                                        },
                                        onQuickExport = { fmt ->
                                            viewModel.triggerQuickStewardExport(fmt)
                                        },
                                        onOpenAiSettings = {
                                            voiceHelper.cancel()
                                            onDismiss()
                                            onOpenAiSettings()
                                        }
                                    )
                                } else {
                                    BookkeepingWelcomeCard(
                                        aiConfigured = aiConfigured,
                                        onSampleClick = { sample ->
                                            viewModel.sendAssistantMessage(sample, fromVoice = false)
                                        },
                                        onOpenAiSettings = {
                                            voiceHelper.cancel()
                                            onDismiss()
                                            onOpenAiSettings()
                                        }
                                    )
                                }
                            }
                        }

                        items(messages, key = { it.id }) { msg ->
                            AssistantMessageBubble(
                                message = msg,
                                categoryMap = categoryMap,
                                dateFmt = dateFmt,
                                onConfirmOne = { draftId -> viewModel.confirmAssistantBillDraft(msg.id, draftId) },
                                onConfirmAll = { viewModel.confirmAllAssistantBillDrafts(msg.id) },
                                onDismissOne = { draftId -> viewModel.dismissAssistantBillDraft(msg.id, draftId) },
                                onEditOne = { draft ->
                                    voiceHelper.cancel()
                                    onEditDraft(msg.id, draft)
                                },
                                onApproveAction = { actionId ->
                                    viewModel.approveStewardAction(msg.id, actionId, enableAutoApproveForSession = false)
                                },
                                onApproveActionAndAllowAll = { actionId ->
                                    viewModel.approveStewardAction(msg.id, actionId, enableAutoApproveForSession = true)
                                },
                                onRejectAction = { actionId -> viewModel.rejectStewardAction(msg.id, actionId) },
                                onUndoAction = { actionId -> viewModel.undoStewardAction(msg.id, actionId) },
                                onSaveExport = { actionId, filePath, fileName, format ->
                                    viewModel.prepareExportFileForSave(
                                        messageId = msg.id,
                                        actionId = actionId,
                                        filePath = filePath,
                                        fileName = fileName,
                                        format = format,
                                        onReadyForDocumentPicker = { readyPath, readyName ->
                                            pendingSaveFilePath = readyPath
                                            exportDocumentLauncher.launch(readyName)
                                        }
                                    )
                                },
                                onShareExport = { actionId, filePath, format ->
                                    viewModel.shareExportedFile(msg.id, actionId, filePath, format)
                                }
                            )
                        }
                    }

                    // Compact live hold-to-speak waveform pill (text streams directly INSIDE the input box!)
                    val showHoldBar = isFingerHolding ||
                        voiceState == VoiceListenState.LISTENING ||
                        voiceState == VoiceListenState.FINALIZING
                    AnimatedVisibility(
                        visible = showHoldBar,
                        enter = expandVertically(tween(160, easing = AssistantSmoothEasing)) + fadeIn(tween(140)),
                        exit = shrinkVertically(tween(150, easing = AssistantSmoothEasing)) + fadeOut(tween(120))
                    ) {
                        HoldVoiceIndicatorPill(
                            voiceState = voiceState,
                            isSlideUpCancel = isSlideUpCancel,
                            rmsLevelProvider = { rmsLevel }
                        )
                    }

                    // Inline status tip (with 1-tap system speech engine authorization shortcut)
                    AnimatedVisibility(visible = !voiceStatusTip.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(GlassPrimarySoft.copy(alpha = 0.78f))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = voiceStatusTip.orEmpty(),
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                color = InkPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            if (!rejectedEnginePackage.isNullOrBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = GlassPrimary,
                                    modifier = Modifier.clickable {
                                        systemSpeechUnavailable = false
                                        HyperOsHelper.openSpeechEngineSettings(context, rejectedEnginePackage)
                                    }
                                ) {
                                    Text(
                                        text = "去授权引擎",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                    )
                                }
                            }
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "关闭提示",
                                tint = InkSecondary,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { voiceStatusTip = null }
                            )
                        }
                    }

                    // Bottom Hold-to-Speak Mic + Streaming Multi-line Input Box + Send/Stop Button
                    val isVoiceStreamingIntoBox = isFingerHolding ||
                        voiceState == VoiceListenState.LISTENING ||
                        voiceState == VoiceListenState.FINALIZING

                    val micScale by animateFloatAsState(
                        targetValue = if (isFingerHolding) 1.12f else 1f,
                        animationSpec = tween(150, easing = AssistantSmoothEasing),
                        label = "holdMicScale"
                    )

                    Surface(
                        color = GlassCardSolid,
                        border = BorderStroke(0.8.dp, GlassCardBorder),
                        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(bottom = 4.dp)
                                    .size(44.dp)
                                    .graphicsLayer {
                                        scaleX = micScale
                                        scaleY = micScale
                                    }
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            isThinking -> Brush.linearGradient(listOf(GlassStrokeSoft, GlassStrokeSoft))
                                            isSlideUpCancel -> Brush.linearGradient(listOf(ExpenseRed, Color(0xFFDC2626)))
                                            isFingerHolding || voiceState == VoiceListenState.LISTENING ->
                                                Brush.linearGradient(listOf(Color(0xFF1D4ED8), GlassPrimary))
                                            else -> Brush.linearGradient(listOf(GlassAccent, GlassPrimary))
                                        }
                                    )
                                    .pointerInput(Unit) {
                                        awaitEachGesture {
                                            val down = awaitFirstDown(requireUnconsumed = false)
                                            if (latestIsThinking) return@awaitEachGesture

                                            if (latestSystemUnavailable) {
                                                while (true) {
                                                    val ev = awaitPointerEvent()
                                                    if (ev.changes.all { !it.pressed }) break
                                                }
                                                focusInputForImeVoice("已为你唤起输入法，可直接点输入法麦克风说话，说完点发送即可")
                                                return@awaitEachGesture
                                            }

                                            val hasPerm = ContextCompat.checkSelfPermission(
                                                context,
                                                Manifest.permission.RECORD_AUDIO
                                            ) == PackageManager.PERMISSION_GRANTED
                                            if (!hasPerm) {
                                                while (true) {
                                                    val ev = awaitPointerEvent()
                                                    if (ev.changes.all { !it.pressed }) break
                                                }
                                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                                return@awaitEachGesture
                                            }

                                            val downTime = System.currentTimeMillis()
                                            val startY = down.position.y
                                            textBeforeHold = latestInputText
                                            isFingerHolding = true
                                            isSlideUpCancel = false
                                            voiceStatusTip = null
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            voiceHelper.startHold()

                                            var cancelledBySwipe = false
                                            var completedNormally = false
                                            try {
                                                while (true) {
                                                    val event = awaitPointerEvent()
                                                    val change = event.changes.firstOrNull { it.id == down.id }
                                                        ?: event.changes.firstOrNull()
                                                        ?: break
                                                    if (!change.pressed) break
                                                    val dy = change.position.y - startY
                                                    val nowCancel = dy < -cancelDragThresholdPx
                                                    if (nowCancel != cancelledBySwipe) {
                                                        cancelledBySwipe = nowCancel
                                                        isSlideUpCancel = nowCancel
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    }
                                                    change.consume()
                                                }
                                                completedNormally = true
                                            } finally {
                                                isFingerHolding = false
                                                isSlideUpCancel = false
                                                if (!completedNormally) {
                                                    voiceHelper.cancel()
                                                }
                                            }

                                            val heldDuration = System.currentTimeMillis() - downTime
                                            if (cancelledBySwipe) {
                                                voiceHelper.cancel()
                                                inputValue = TextFieldValue(
                                                    text = textBeforeHold,
                                                    selection = TextRange(textBeforeHold.length)
                                                )
                                                voiceStatusTip = "已取消本次语音输入"
                                            } else if (heldDuration < 240L && latestInputText == textBeforeHold) {
                                                voiceHelper.cancel()
                                                voiceStatusTip = "请按住麦克风说话，松开停止（上滑取消）"
                                            } else {
                                                voiceHelper.releaseHold()
                                            }
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                if (voiceState == VoiceListenState.STARTING && isFingerHolding) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.White
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Mic,
                                        contentDescription = "按住说话，松开停止",
                                        tint = if (isThinking) InkSecondary else Color.White,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = inputValue,
                                onValueChange = {
                                    inputValue = it
                                    if (it.text.isBlank()) usedVoiceForInput = false
                                },
                                placeholder = {
                                    Text(
                                        text = when {
                                            isVoiceStreamingIntoBox -> "正在聆听，语音文字将实时出现在这里…"
                                            mode == AiAssistantMode.STEWARD -> "问统计、整理改类、删除重复或导出 PDF/Excel/图片"
                                            else -> "按住左侧麦克风说话，或直接输入消费"
                                        },
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                minLines = 1,
                                maxLines = 4,
                                shape = RoundedCornerShape(22.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = if (mode == AiAssistantMode.STEWARD) IncomeGreen else GlassPrimary,
                                    unfocusedBorderColor = if (isVoiceStreamingIntoBox) {
                                        if (isSlideUpCancel) ExpenseRed else GlassPrimary
                                    } else {
                                        GlassStrokeSoft
                                    },
                                    focusedContainerColor = GlassCanvasBg,
                                    unfocusedContainerColor = if (isVoiceStreamingIntoBox) {
                                        GlassPrimarySoft.copy(alpha = 0.35f)
                                    } else {
                                        GlassCanvasBg
                                    }
                                ),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = { sendCurrentText() }),
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(inputFocusRequester)
                            )

                            val canSend = maySend()
                            Box(
                                modifier = Modifier
                                    .padding(bottom = 4.dp)
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            isThinking -> ExpenseRed
                                            canSend -> if (mode == AiAssistantMode.STEWARD) IncomeGreen else GlassPrimary
                                            else -> GlassStrokeSoft
                                        }
                                    )
                                    .clickable(enabled = isThinking || canSend) {
                                        if (isThinking) {
                                            viewModel.stopAssistantStreaming()
                                        } else {
                                            sendCurrentText()
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isThinking) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.Send,
                                    contentDescription = if (isThinking) "停止生成" else "发送",
                                    tint = if (isThinking || canSend) Color.White else InkSecondary,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BookkeepingWelcomeCard(
    aiConfigured: Boolean,
    onSampleClick: (String) -> Unit,
    onOpenAiSettings: () -> Unit
) {
    val samples = remember {
        listOf(
            "中午瑞幸拿铁18块5，打车去高铁站35",
            "昨天晚上请朋友吃火锅微信付了186",
            "今天收到同事还我的饭钱60",
            "发工资8500"
        )
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = GlassCardSolid,
        border = BorderStroke(1.dp, GlassCardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "记账助手：按住说话实时入框，一句话拆多笔",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = InkPrimary
            )
            Text(
                text = if (aiConfigured) {
                    "按住左下角麦克风不限时流式转写，松开即停（上滑取消）；发送后 AI 逐字流式拆出结构化账单卡。如需查账/改删/导出，切顶部「账单小管家」。"
                } else {
                    "离线口语多笔拆账已就绪；配置 AI 接口后支持复杂 AA 拆分与流式对话，所有历史对话均自动本地保存。"
                },
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = InkSecondary
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                samples.forEach { sample ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = GlassPrimarySoft.copy(alpha = 0.7f),
                        border = BorderStroke(0.8.dp, GlassPrimary.copy(alpha = 0.18f)),
                        modifier = Modifier.clickable { onSampleClick(sample) }
                    ) {
                        Text(
                            text = sample,
                            fontSize = 12.sp,
                            color = InkPrimary,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            if (!aiConfigured) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(GlassCanvasBg)
                        .clickable { onOpenAiSettings() }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "配置 DeepSeek 或自定义 OpenAI 兼容模型",
                        fontSize = 11.sp,
                        color = InkSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    Text("去设置", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = GlassPrimary)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StewardWelcomeCard(
    aiConfigured: Boolean,
    onSampleClick: (String) -> Unit,
    onQuickExport: (ExportFormat) -> Unit,
    onOpenAiSettings: () -> Unit
) {
    val samples = remember {
        listOf(
            "分析一下我本月的收支结构和省钱建议",
            "帮我查一下本月有没有重复账单",
            "把本月所有瑞幸账单统一整理到饮品零食",
            "帮我找出本月最大额的 3 笔支出并置顶"
        )
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = GlassCardSolid,
        border = BorderStroke(1.dp, GlassCardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "账单小管家：分析 · 整理 · 增删改 · 多格式导出",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = InkPrimary
            )
            Text(
                text = "所有增/删/改操作默认经你二次审核后才生效，也可点上方切为「本次对话全部允许」（执行后仍支持一键撤销，批量删超过 3 笔始终需确认）。",
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = InkSecondary
            )

            Text("一键导出本月账单：", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = IncomeGreen)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ExportFormat.entries.forEach { fmt ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFFECFDF5),
                        border = BorderStroke(0.8.dp, IncomeGreen.copy(alpha = 0.35f)),
                        modifier = Modifier.clickable { onQuickExport(fmt) }
                    ) {
                        Text(
                            text = "导出 ${fmt.label}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF047857),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            Text("或直接吩咐小管家：", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = GlassPrimary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                samples.forEach { sample ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = GlassPrimarySoft.copy(alpha = 0.7f),
                        border = BorderStroke(0.8.dp, GlassPrimary.copy(alpha = 0.18f)),
                        modifier = Modifier.clickable { onSampleClick(sample) }
                    ) {
                        Text(
                            text = sample,
                            fontSize = 12.sp,
                            color = InkPrimary,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            if (!aiConfigured) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(GlassCanvasBg)
                        .clickable { onOpenAiSettings() }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "当前支持离线查重/统计/导出；配 AI 后支持自然语言智能改删分析",
                        fontSize = 11.sp,
                        color = InkSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    Text("去设置", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = GlassPrimary)
                }
            }
        }
    }
}

@Composable
private fun AssistantMessageBubble(
    message: AssistantMessage,
    categoryMap: Map<Long, CategoryEntity>,
    dateFmt: SimpleDateFormat,
    onConfirmOne: (String) -> Unit,
    onConfirmAll: () -> Unit,
    onDismissOne: (String) -> Unit,
    onEditOne: (AssistantBillDraft) -> Unit,
    onApproveAction: (String) -> Unit,
    onApproveActionAndAllowAll: (String) -> Unit,
    onRejectAction: (String) -> Unit,
    onUndoAction: (String) -> Unit,
    onSaveExport: (actionId: String, filePath: String, fileName: String, format: ExportFormat) -> Unit,
    onShareExport: (actionId: String, filePath: String, format: ExportFormat) -> Unit
) {
    if (message.isUser) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier.widthIn(max = 300.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(
                            RoundedCornerShape(
                                topStart = 20.dp,
                                topEnd = 20.dp,
                                bottomStart = 20.dp,
                                bottomEnd = 6.dp
                            )
                        )
                        .background(Brush.linearGradient(listOf(GlassAccent, GlassPrimary)))
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = message.text,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = Color.White
                    )
                }
                if (!message.engineBadge.isNullOrBlank()) {
                    Text(
                        text = "${message.engineBadge}输入",
                        fontSize = 10.sp,
                        color = InkSecondary,
                        modifier = Modifier.padding(top = 3.dp, end = 4.dp)
                    )
                }
            }
        }
        return
    }

    val visibleDrafts = message.bills.filterNot { it.dismissed }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = 6.dp,
                bottomEnd = 20.dp
            ),
            color = GlassCardSolid,
            border = BorderStroke(1.dp, GlassCardBorder),
            modifier = Modifier.widthIn(max = 360.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!message.engineBadge.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = message.engineBadge,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (message.engineBadge.contains("管家")) IncomeGreen else GlassPrimary
                        )
                        if (message.isStreaming) {
                            Text(
                                text = "· 实时输出中",
                                fontSize = 10.sp,
                                color = InkSecondary
                            )
                        }
                    }
                }

                if (message.text.isNotEmpty()) {
                    val displayText = if (message.isStreaming && message.statusHint == null) {
                        "${message.text} ▍"
                    } else {
                        message.text
                    }
                    Text(
                        text = displayText,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        color = InkPrimary
                    )
                }

                if (!message.statusHint.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 1.8.dp,
                            color = GlassPrimary
                        )
                        Text(
                            text = message.statusHint,
                            fontSize = 12.sp,
                            color = InkSecondary
                        )
                    }
                }
            }
        }

        // Bookkeeping Bill Draft Cards
        if (visibleDrafts.isNotEmpty()) {
            visibleDrafts.forEach { draft ->
                DraftBillCard(
                    draft = draft,
                    category = categoryMap[draft.categoryId],
                    dateFmt = dateFmt,
                    onEdit = { onEditOne(draft) },
                    onDismiss = { onDismissOne(draft.id) },
                    onConfirm = { onConfirmOne(draft.id) }
                )
            }

            val unsavedCount = visibleDrafts.count { !it.saved }
            if (visibleDrafts.size > 1 && unsavedCount > 1) {
                Button(
                    onClick = onConfirmAll,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GlassPrimary,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.DoneAll, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("全部确认入账（$unsavedCount 笔）", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Steward Audited Action & Export Cards
        if (message.actions.isNotEmpty()) {
            message.actions.forEach { card ->
                AiActionApprovalCard(
                    card = card,
                    dateFmt = dateFmt,
                    onApprove = { onApproveAction(card.id) },
                    onApproveAndAllowAll = { onApproveActionAndAllowAll(card.id) },
                    onReject = { onRejectAction(card.id) },
                    onUndo = { onUndoAction(card.id) },
                    onSaveExport = { path, name, fmt -> onSaveExport(card.id, path, name, fmt) },
                    onShareExport = { path, fmt -> onShareExport(card.id, path, fmt) }
                )
            }
        }
    }
}

@Composable
private fun DraftBillCard(
    draft: AssistantBillDraft,
    category: CategoryEntity?,
    dateFmt: SimpleDateFormat,
    onEdit: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val catColor = Color(category?.colorHex ?: 0xFF2563EB)
    val amountColor = when (draft.type) {
        TransactionType.EXPENSE -> ExpenseRed
        TransactionType.INCOME -> IncomeGreen
        TransactionType.TRANSFER -> TransferSlate
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (draft.saved) Color(0xFFF0FDF4) else GlassCardBg,
        border = BorderStroke(
            width = 1.dp,
            color = if (draft.saved) Color(0xFFBBF7D0) else GlassCardBorder
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(catColor.copy(alpha = 0.13f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = categoryIconForKey(category?.iconKey ?: "category"),
                        contentDescription = null,
                        tint = catColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = draft.merchant,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${draft.type.label} · ${draft.categoryName} · ${draft.channel.shortLabel} · ${dateFmt.format(Date(draft.timestamp))}",
                        fontSize = 11.sp,
                        color = InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = MoneyFormat.centsToDisplay(draft.amountCents, draft.type),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = amountColor,
                    maxLines = 1
                )
            }

            if (draft.note.isNotBlank() && draft.note != draft.merchant) {
                Text(
                    text = "备注：${draft.note}",
                    fontSize = 11.sp,
                    color = InkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (draft.saved) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = IncomeGreen, modifier = Modifier.size(16.dp))
                        Text("已入账", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = IncomeGreen)
                    }
                } else {
                    TextButton(
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text("忽略", fontSize = 12.sp, color = InkSecondary)
                    }
                    Spacer(Modifier.width(4.dp))
                    OutlinedButton(
                        onClick = onEdit,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("修改", fontSize = 12.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = onConfirm,
                        colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary, contentColor = Color.White),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text("确认入账", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun HoldVoiceIndicatorPill(
    voiceState: VoiceListenState,
    isSlideUpCancel: Boolean,
    rmsLevelProvider: () -> Float
) {
    val barWeights = listOf(0.45f, 0.78f, 1.0f, 0.72f, 0.50f)
    val bgColor = if (isSlideUpCancel) Color(0xFFFEF2F2) else GlassPrimarySoft
    val borderColor = if (isSlideUpCancel) ExpenseRed.copy(alpha = 0.35f) else GlassPrimary.copy(alpha = 0.25f)
    val accentColor = if (isSlideUpCancel) ExpenseRed else GlassPrimary

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 5.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (voiceState == VoiceListenState.STARTING || voiceState == VoiceListenState.FINALIZING) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = accentColor
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.height(20.dp)
                ) {
                    val rmsLevel = rmsLevelProvider()
                    barWeights.forEachIndexed { idx, w ->
                        val targetHeight = (5f + 14f * ((rmsLevel * w) + (if (idx % 2 == 0) 0.16f else 0.08f)).coerceIn(0f, 1f))
                        val animatedHeight by animateFloatAsState(
                            targetValue = targetHeight,
                            animationSpec = tween(durationMillis = 85),
                            label = "holdRmsBar$idx"
                        )
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(animatedHeight.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(accentColor)
                        )
                    }
                }
            }

            Text(
                text = when {
                    isSlideUpCancel -> "松开手指，取消本次语音输入"
                    voiceState == VoiceListenState.STARTING -> "正在连接语音引擎，请保持按住…"
                    voiceState == VoiceListenState.FINALIZING -> "正在收尾转写文字…"
                    else -> "正在实时转写到输入框 · 松开停止，上滑取消"
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
