package com.pocket.autoledger

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.pocket.autoledger.farm.ui.FarmScreen
import com.pocket.autoledger.farm.ui.FarmViewModel
import com.pocket.autoledger.ui.MainViewModel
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
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissions()
        farmViewModel.refreshBudgets()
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
    var showQuickAdd by remember { mutableStateOf(false) }
    var showFarm by rememberSaveable { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    val toastMsg by viewModel.toastMessage.collectAsState()
    val categories by viewModel.categories.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val farmState by farmViewModel.uiState.collectAsState()

    BackHandler(enabled = showFarm) {
        showFarm = false
    }

    val ledgerScale by animateFloatAsState(
        targetValue = if (showFarm) 0.93f else 1f,
        animationSpec = tween(durationMillis = 380, easing = FastOutSlowInEasing),
        label = "ledgerBgScale"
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
        // Directional cushioned slide + fade transition between tabs
        Box(
            modifier = Modifier
                .fillMaxSize()
                .scale(ledgerScale)
                .statusBarsPadding()
        ) {
            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = {
                    val forward = targetState > initialState
                    val enterAnim = slideInHorizontally(
                        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                        initialOffsetX = { fullWidth -> if (forward) fullWidth / 10 else -fullWidth / 10 }
                    ) + fadeIn(animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing))

                    val exitAnim = slideOutHorizontally(
                        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                        targetOffsetX = { fullWidth -> if (forward) -fullWidth / 14 else fullWidth / 14 }
                    ) + fadeOut(animationSpec = tween(durationMillis = 160))

                    enterAnim.togetherWith(exitAnim)
                },
                label = "cushionedTabTransition"
            ) { tab ->
                when (tab) {
                    0 -> LedgerScreen(
                        viewModel = viewModel,
                        farmState = farmState,
                        farmEnabled = settings.farmEnabled,
                        onOpenFarm = {
                            farmViewModel.refreshBudgets()
                            showFarm = true
                        },
                        onNavigateToTab = { target ->
                            selectedTab = target
                            if (target == 2) viewModel.refreshPermissions()
                        },
                        onOpenQuickAdd = { showQuickAdd = true }
                    )
                    1 -> StatsScreen(viewModel)
                    2 -> AutoCenterScreen(viewModel)
                    3 -> SettingsScreen(viewModel)
                }
            }
        }

        // Subtle slim bottom fade scrim so scrolled cards glide smoothly beneath the dock
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(84.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Transparent,
                            GlassCanvasBg.copy(alpha = 0.72f),
                            GlassCanvasBg.copy(alpha = 0.96f)
                        )
                    )
                )
        )

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 80.dp, start = 16.dp, end = 16.dp)
        )

        // Slim Liquid-Glass Floating Capsule Dock (glides away when entering 2.5D Farm)
        AnimatedVisibility(
            visible = !showFarm,
            enter = slideInVertically(
                animationSpec = tween(300, easing = FastOutSlowInEasing),
                initialOffsetY = { it }
            ) + fadeIn(tween(240)),
            exit = slideOutVertically(
                animationSpec = tween(240, easing = FastOutSlowInEasing),
                targetOffsetY = { it }
            ) + fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 10.dp)
        ) {
            SlimFrostedFloatingDock(
                leftTabs = leftTabs,
                rightTabs = rightTabs,
                selectedIndex = selectedTab,
                onSelect = { idx ->
                    selectedTab = idx
                    if (idx == 2) viewModel.refreshPermissions()
                },
                onCenterAddClick = { showQuickAdd = true }
            )
        }

        // Full-Screen 2.5D Harvest Estate with Silky Sky-Dive Zoom & Fade Transition
        AnimatedVisibility(
            visible = showFarm,
            enter = fadeIn(animationSpec = tween(360, easing = FastOutSlowInEasing)) +
                scaleIn(
                    initialScale = 1.10f,
                    animationSpec = spring(dampingRatio = 0.84f, stiffness = 260f)
                ),
            exit = fadeOut(animationSpec = tween(260, easing = FastOutSlowInEasing)) +
                scaleOut(
                    targetScale = 1.06f,
                    animationSpec = tween(260, easing = FastOutSlowInEasing)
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
            onDelete = null
        )
    }
}

@Composable
private fun SlimFrostedFloatingDock(
    leftTabs: List<NavTab>,
    rightTabs: List<NavTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onCenterAddClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dockShape = RoundedCornerShape(27.dp)
    val centerSlotWidth = 50.dp
    val addInteraction = remember { MutableInteractionSource() }
    val addPressed by addInteraction.collectIsPressedAsState()
    val addScale by animateFloatAsState(
        targetValue = if (addPressed) 0.88f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 500f),
        label = "addScale"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .shadow(
                elevation = 14.dp,
                shape = dockShape,
                ambientColor = Color(0x1E0F172A),
                spotColor = Color(0x202563EB)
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
            val tabWidth = (maxWidth - centerSlotWidth) / 4f
            val targetX = when (selectedIndex) {
                0 -> 0.dp
                1 -> tabWidth
                2 -> tabWidth * 2 + centerSlotWidth
                else -> tabWidth * 3 + centerSlotWidth
            }
            // Spring-cushioned gliding glass pill indicator
            val animatedX by animateDpAsState(
                targetValue = targetX,
                animationSpec = spring(
                    dampingRatio = 0.74f,
                    stiffness = 380f
                ),
                label = "pillSlideX"
            )

            // Shared sliding pill behind tab items
            Box(
                modifier = Modifier
                    .offset(x = animatedX)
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

                // Integrated sleek 40dp cobalt orb (zero bloated protrusion)
                Box(
                    modifier = Modifier
                        .width(centerSlotWidth)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .scale(addScale)
                            .shadow(
                                elevation = 6.dp,
                                shape = CircleShape,
                                ambientColor = GlassPrimary.copy(alpha = 0.35f),
                                spotColor = GlassPrimary.copy(alpha = 0.35f)
                            )
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(GlassAccent, GlassPrimary)))
                            .clickable(
                                interactionSource = addInteraction,
                                indication = null,
                                onClick = onCenterAddClick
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
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "tint"
    )
    val iconScale by animateFloatAsState(
        targetValue = if (selected) 1.06f else 0.96f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMediumLow),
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
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center
    ) {
        Icon(
            imageVector = tab.icon,
            contentDescription = tab.title,
            tint = tintColor,
            modifier = Modifier
                .size(19.dp)
                .scale(iconScale)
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
