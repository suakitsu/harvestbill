package com.pocket.autoledger

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import com.pocket.autoledger.data.db.AiAssistantMode
import com.pocket.autoledger.data.db.TransactionEntity
import com.pocket.autoledger.farm.ui.FarmScreen
import com.pocket.autoledger.farm.ui.FarmViewModel
import com.pocket.autoledger.ui.AssistantBillDraft
import com.pocket.autoledger.ui.MainViewModel
import com.pocket.autoledger.ui.components.AiVoiceAssistantSheet
import com.pocket.autoledger.ui.components.InAppFloatingAiOrb
import com.pocket.autoledger.ui.components.MinimalPlusIcon
import com.pocket.autoledger.ui.components.QuickRecordSheet
import com.pocket.autoledger.ui.screens.AutoCenterScreen
import com.pocket.autoledger.ui.screens.LedgerScreen
import com.pocket.autoledger.ui.screens.SettingsScreen
import com.pocket.autoledger.ui.screens.StatsScreen
import com.pocket.autoledger.ui.theme.AutoLedgerTheme
import com.pocket.autoledger.ui.theme.GlassAccent
import com.pocket.autoledger.ui.theme.GlassCanvasBg
import com.pocket.autoledger.ui.theme.GlassPrimary
import com.pocket.autoledger.ui.theme.GlassPrimarySoft
import com.pocket.autoledger.ui.theme.InkSecondary
import kotlin.math.abs

private val SilkyOutEasing = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private val farmViewModel: FarmViewModel by viewModels()

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            AutoLedgerTheme {
                AutoLedgerRoot(viewModel = viewModel, farmViewModel = farmViewModel)
            }
        }
        syncOwnWindowAccessibilityImportance()
    }

    override fun onResume() {
        super.onResume()
        syncOwnWindowAccessibilityImportance()
        viewModel.refreshPermissions()
        farmViewModel.refreshBudgets()
    }

    /**
     * When our own AutoLedgerAccessibilityService is running (without a screen reader / TalkBack),
     * suppress unnecessary Accessibility traversal & IPC events on HarvestBill's own MainActivity
     * so Jetpack Compose animations and scrolling remain silky 120fps.
     */
    private fun syncOwnWindowAccessibilityImportance() {
        val am = getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        val talkBackActive = am?.isTouchExplorationEnabled == true
        val mode = if (talkBackActive) {
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        } else {
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        window.decorView.importantForAccessibility = mode
        findViewById<ViewGroup>(android.R.id.content)?.let { content ->
            content.importantForAccessibility = mode
            for (i in 0 until content.childCount) {
                content.getChildAt(i)?.importantForAccessibility = mode
            }
        }
    }
}

private data class NavTab(val title: String, val icon: ImageVector, val tabIndex: Int)

@Composable
private fun AutoLedgerRoot(
    viewModel: MainViewModel,
    farmViewModel: FarmViewModel
) {
    val leftTabs = remember {
        listOf(
            NavTab("账单", Icons.AutoMirrored.Rounded.ReceiptLong, 0),
            NavTab("统计", Icons.Rounded.PieChart, 1)
        )
    }
    val rightTabs = remember {
        listOf(
            NavTab("自动", Icons.Rounded.AutoAwesome, 2),
            NavTab("设置", Icons.Rounded.Settings, 3)
        )
    }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val visitedTabs = remember { mutableStateListOf(*listOf(0, selectedTab).distinct().toTypedArray()) }
    var showQuickAdd by rememberSaveable { mutableStateOf(false) }
    var showVoiceAiSheet by rememberSaveable { mutableStateOf(false) }
    var editingAssistantDraft by remember { mutableStateOf<Pair<String, AssistantBillDraft>?>(null) }
    var showFarm by rememberSaveable { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    val toastMsg by viewModel.toastMessage.collectAsState()
    val categories by viewModel.categories.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val farmState by farmViewModel.uiState.collectAsState()
    val density = LocalDensity.current

    fun openVoiceAi(initialMode: AiAssistantMode? = null) {
        editingAssistantDraft = null
        showQuickAdd = false
        if (initialMode != null) {
            viewModel.setAssistantMode(initialMode)
        }
        showVoiceAiSheet = true
    }

    BackHandler(enabled = showFarm) {
        showFarm = false
    }

    val ledgerScale by animateFloatAsState(
        targetValue = if (showFarm) 0.93f else 1f,
        animationSpec = tween(durationMillis = 380, easing = SilkyOutEasing),
        label = "ledgerBgScale"
    )
    fun switchTab(target: Int) {
        if (target == selectedTab) return
        if (target !in visitedTabs) visitedTabs.add(target)
        selectedTab = target
        if (target == 2) viewModel.refreshPermissions()
    }

    // Continuous non-bouncing position (0f..3f): zero 1-frame snapTo jump, silky decelerated cross-glide!
    val animatedTabPos by animateFloatAsState(
        targetValue = selectedTab.toFloat(),
        animationSpec = tween(durationMillis = 250, easing = SilkyOutEasing),
        label = "silkyTabPos"
    )

    LaunchedEffect(toastMsg) {
        val msg = toastMsg
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeToast()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(GlassCanvasBg)
    ) {
        // Keep-alive Tab Host: centered with max-width on foldables & tablets, full-width on phones
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = ledgerScale
                    scaleY = ledgerScale
                }
                .statusBarsPadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxSize()
            ) {
                // Solid opaque backdrop between inactive tabs (z=0) and transitioning/active tabs blocks background touches
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(0.5f)
                        .background(GlassCanvasBg)
                        .pointerInput(Unit) {}
                )

                val glideDistancePx = with(density) { 26.dp.toPx() }

                visitedTabs.forEach { tab ->
                    val isActive = tab == selectedTab
                    val delta = tab - animatedTabPos
                    val visibility = (1f - abs(delta)).coerceIn(0f, 1f)
                    val layerZ = when {
                        isActive -> 2f
                        visibility > 0.01f -> 1f
                        else -> 0f
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .zIndex(layerZ)
                            .graphicsLayer {
                                alpha = visibility
                                translationX = delta.coerceIn(-1f, 1f) * glideDistancePx
                            }
                    ) {
                        when (tab) {
                            0 -> LedgerScreen(
                                viewModel = viewModel,
                                farmState = farmState,
                                farmEnabled = settings.farmEnabled,
                                onOpenFarm = {
                                    farmViewModel.refreshBudgets()
                                    showFarm = true
                                },
                                onNavigateToTab = { switchTab(it) },
                                onOpenQuickAdd = { showQuickAdd = true },
                                onOpenVoiceAi = { openVoiceAi() },
                                showHeaderAiShortcut = !settings.floatingAiOrbEnabled
                            )
                            1 -> StatsScreen(viewModel)
                            2 -> AutoCenterScreen(viewModel)
                            3 -> SettingsScreen(viewModel)
                        }
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .widthIn(max = 520.dp)
                .padding(bottom = 80.dp, start = 16.dp, end = 16.dp)
        )

        // In-App Draggable Liquid-Glass AI Floating Orb (0% background power; auto-hides inside fullscreen 2.5D Farm)
        if (settings.floatingAiOrbEnabled && !showFarm && !showVoiceAiSheet && !showQuickAdd && editingAssistantDraft == null) {
            InAppFloatingAiOrb(
                initialRightSide = settings.floatingOrbRightSide,
                initialYFraction = settings.floatingOrbYFraction,
                onPositionSaved = { rightSide, yFrac ->
                    viewModel.updateSettings {
                        it.copy(floatingOrbRightSide = rightSide, floatingOrbYFraction = yFrac)
                    }
                },
                onTap = { openVoiceAi() },
                onLongPress = { openVoiceAi(AiAssistantMode.BOOKKEEPING) },
                modifier = Modifier.fillMaxSize()
            )
        }

        // Slim Liquid-Glass Floating Capsule Dock (glides away when entering 2.5D Farm, capped at 460dp)
        AnimatedVisibility(
            visible = !showFarm,
            enter = slideInVertically(
                animationSpec = tween(300, easing = SilkyOutEasing),
                initialOffsetY = { it }
            ) + fadeIn(tween(240)),
            exit = slideOutVertically(
                animationSpec = tween(240, easing = SilkyOutEasing),
                targetOffsetY = { it }
            ) + fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .widthIn(max = 460.dp)
                .padding(horizontal = 24.dp, vertical = 10.dp)
        ) {
            SlimFrostedFloatingDock(
                leftTabs = leftTabs,
                rightTabs = rightTabs,
                selectedIndex = selectedTab,
                onSelect = { switchTab(it) },
                onCenterAddClick = { showQuickAdd = true },
                onCenterAddLongClick = { openVoiceAi(AiAssistantMode.BOOKKEEPING) }
            )
        }

        // Full-Screen 2.5D Harvest Estate with Silky Sky-Dive Zoom & Fade Transition
        AnimatedVisibility(
            visible = showFarm,
            enter = fadeIn(animationSpec = tween(360, easing = SilkyOutEasing)) +
                scaleIn(
                    initialScale = 1.10f,
                    animationSpec = spring(dampingRatio = 0.84f, stiffness = 260f)
                ),
            exit = fadeOut(animationSpec = tween(260, easing = SilkyOutEasing)) +
                scaleOut(
                    targetScale = 1.06f,
                    animationSpec = tween(260, easing = SilkyOutEasing)
                ),
            modifier = Modifier.fillMaxSize()
        ) {
            FarmScreen(
                farmViewModel = farmViewModel,
                onBackToLedger = { showFarm = false }
            )
        }
    }

    if (showQuickAdd) {
        QuickRecordSheet(
            initialTx = null,
            categories = categories,
            onDismiss = { showQuickAdd = false },
            onSave = { amountCents, type, cat, merchant, channel, method, note, ts ->
                viewModel.saveTransaction(null, amountCents, type, cat, merchant, channel, method, note, ts)
                viewModel.postToast("记账成功，已同步更新账单与统计")
                showQuickAdd = false
            },
            onDelete = null,
            onSwitchToVoiceAi = {
                showQuickAdd = false
                openVoiceAi()
            }
        )
    }

    if (showVoiceAiSheet && editingAssistantDraft == null) {
        AiVoiceAssistantSheet(
            viewModel = viewModel,
            onEditDraft = { messageId, draft ->
                showVoiceAiSheet = false
                editingAssistantDraft = messageId to draft
            },
            onDismiss = {
                showVoiceAiSheet = false
            },
            onOpenAiSettings = {
                switchTab(3)
            }
        )
    }

    // Sibling QuickRecordSheet for editing a parsed voice/AI draft (avoids nested ModalBottomSheet glitches!)
    editingAssistantDraft?.let { (messageId, draft) ->
        val draftAsTx = remember(draft) {
            TransactionEntity(
                id = 0L,
                amountCents = draft.amountCents,
                type = draft.type.name,
                categoryId = draft.categoryId,
                categoryName = draft.categoryName,
                merchant = draft.merchant,
                paymentChannel = draft.channel.name,
                paymentMethod = "",
                note = draft.note,
                timestamp = draft.timestamp,
                captureSource = draft.captureSource.name
            )
        }
        QuickRecordSheet(
            initialTx = draftAsTx,
            categories = categories,
            onDismiss = {
                editingAssistantDraft = null
                showVoiceAiSheet = true
            },
            onSave = { amountCents, type, cat, merchant, channel, _, note, ts ->
                viewModel.saveEditedAssistantDraft(
                    messageId = messageId,
                    draftId = draft.id,
                    amountCents = amountCents,
                    type = type,
                    category = cat,
                    merchant = merchant,
                    channel = channel,
                    note = note,
                    timestamp = ts
                )
                editingAssistantDraft = null
                showVoiceAiSheet = true
            },
            onDelete = null
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SlimFrostedFloatingDock(
    leftTabs: List<NavTab>,
    rightTabs: List<NavTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onCenterAddClick: () -> Unit,
    onCenterAddLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val dockShape = RoundedCornerShape(27.dp)
    val centerSlotWidth = 50.dp
    val addInteraction = remember { MutableInteractionSource() }
    val addPressed by addInteraction.collectIsPressedAsState()
    val addScale by animateFloatAsState(
        targetValue = if (addPressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 500f),
        label = "addScale"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .shadow(
                elevation = 8.dp,
                shape = dockShape,
                ambientColor = Color(0x180F172A),
                spotColor = Color(0x1C2563EB)
            )
            .clip(dockShape)
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xEEFFFFFF), Color(0xD8F8FAFC))
                )
            )
            .border(
                width = 0.9.dp,
                brush = Brush.verticalGradient(listOf(Color.White, Color(0x88CBD5E1))),
                shape = dockShape
            )
            .padding(horizontal = 5.dp, vertical = 4.dp)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val tabWidth = (maxWidth - centerSlotWidth) / 4f
            val targetXDp = when (selectedIndex) {
                0 -> 0.dp
                1 -> tabWidth
                2 -> tabWidth * 2 + centerSlotWidth
                else -> tabWidth * 3 + centerSlotWidth
            }
            val targetXPx = with(density) { targetXDp.toPx() }
            // Pure GPU critically-damped glide (NO overshoot / NO jelly bounce!)
            val animatedXPx by animateFloatAsState(
                targetValue = targetXPx,
                animationSpec = tween(durationMillis = 250, easing = SilkyOutEasing),
                label = "pillSlideXPx"
            )

            // Shared sliding pill behind tab items
            Box(
                modifier = Modifier
                    .graphicsLayer { translationX = animatedXPx }
                    .width(tabWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(23.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                GlassPrimarySoft.copy(alpha = 0.95f),
                                GlassPrimarySoft.copy(alpha = 0.65f)
                            )
                        )
                    )
                    .border(
                        width = 0.6.dp,
                        color = Color.White.copy(alpha = 0.9f),
                        shape = RoundedCornerShape(23.dp)
                    )
            )

            // Foreground tabs + integrated slim center "+" button
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                leftTabs.forEach { tab ->
                    SlimDockTabItem(
                        tab = tab,
                        selected = selectedIndex == tab.tabIndex,
                        onClick = { onSelect(tab.tabIndex) },
                        modifier = Modifier
                            .width(tabWidth)
                            .fillMaxHeight()
                    )
                }

                // Integrated sleek 40dp cobalt orb
                Box(
                    modifier = Modifier
                        .width(centerSlotWidth)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .graphicsLayer {
                                scaleX = addScale
                                scaleY = addScale
                            }
                            .shadow(
                                elevation = 5.dp,
                                shape = CircleShape,
                                ambientColor = GlassPrimary.copy(alpha = 0.30f),
                                spotColor = GlassPrimary.copy(alpha = 0.30f)
                            )
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(GlassAccent, GlassPrimary)))
                            .combinedClickable(
                                interactionSource = addInteraction,
                                indication = null,
                                onClick = onCenterAddClick,
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onCenterAddLongClick()
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        MinimalPlusIcon(tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }

                rightTabs.forEach { tab ->
                    SlimDockTabItem(
                        tab = tab,
                        selected = selectedIndex == tab.tabIndex,
                        onClick = { onSelect(tab.tabIndex) },
                        modifier = Modifier
                            .width(tabWidth)
                            .fillMaxHeight()
                    )
                }
            }
        }
    }
}

@Composable
private fun SlimDockTabItem(
    tab: NavTab,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tintColor by animateColorAsState(
        targetValue = if (selected) GlassPrimary else InkSecondary.copy(alpha = 0.72f),
        animationSpec = tween(220, easing = SilkyOutEasing),
        label = "tint"
    )
    val iconScale by animateFloatAsState(
        targetValue = if (selected) 1.04f else 0.98f,
        animationSpec = tween(220, easing = SilkyOutEasing),
        label = "scale"
    )

    Column(
        modifier = modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = tab.icon,
            contentDescription = tab.title,
            tint = tintColor,
            modifier = Modifier
                .size(19.dp)
                .graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                }
        )
        Text(
            text = tab.title,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = tintColor
        )
    }
}
