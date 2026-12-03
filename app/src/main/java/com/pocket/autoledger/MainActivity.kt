package com.pocket.autoledger

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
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
                AutoLedgerRoot(viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissions()
    }
}

private data class NavTab(val title: String, val icon: ImageVector, val tabIndex: Int)

@Composable
private fun AutoLedgerRoot(viewModel: MainViewModel) {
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

    val snackbarHostState = remember { SnackbarHostState() }
    val toastMsg by viewModel.toastMessage.collectAsState()
    val categories by viewModel.categories.collectAsState()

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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            Crossfade(
                targetState = selectedTab,
                animationSpec = tween(180),
                label = "tabCrossfade"
            ) { tab ->
                when (tab) {
                    0 -> LedgerScreen(
                        viewModel = viewModel,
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

        // Soft bottom fade scrim behind the floating frosted glass dock
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(106.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Transparent,
                            GlassCanvasBg.copy(alpha = 0.76f),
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
                .padding(bottom = 98.dp, start = 16.dp, end = 16.dp)
        )

        FrostedGlassFloatingDock(
            leftTabs = leftTabs,
            rightTabs = rightTabs,
            selectedIndex = selectedTab,
            onSelect = { idx ->
                selectedTab = idx
                if (idx == 2) viewModel.refreshPermissions()
            },
            onCenterAddClick = { showQuickAdd = true },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 12.dp)
        )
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
private fun FrostedGlassFloatingDock(
    leftTabs: List<NavTab>,
    rightTabs: List<NavTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onCenterAddClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dockShape = RoundedCornerShape(32.dp)
    Box(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .shadow(
                    elevation = 16.dp,
                    shape = dockShape,
                    ambientColor = Color(0x220F172A),
                    spotColor = Color(0x242563EB)
                )
                .clip(dockShape)
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xEEFFFFFF), Color(0xD8F8FAFC))
                    )
                )
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(listOf(Color.White, Color(0x88CBD5E1))),
                    shape = dockShape
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            leftTabs.forEach { tab ->
                DockTabItem(
                    tab = tab,
                    selected = selectedIndex == tab.tabIndex,
                    onClick = { onSelect(tab.tabIndex) },
                    modifier = Modifier.weight(1f)
                )
            }

            Box(modifier = Modifier.size(64.dp, 44.dp))

            rightTabs.forEach { tab ->
                DockTabItem(
                    tab = tab,
                    selected = selectedIndex == tab.tabIndex,
                    onClick = { onSelect(tab.tabIndex) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Raised minimalist Cobalt Blue + Quick-Add Orb
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = (-12).dp)
                .size(58.dp)
                .shadow(
                    elevation = 12.dp,
                    shape = CircleShape,
                    ambientColor = GlassPrimary.copy(alpha = 0.42f),
                    spotColor = GlassPrimary.copy(alpha = 0.42f)
                )
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(GlassAccent, GlassPrimary)))
                .border(3.dp, Color.White, CircleShape)
                .clickable(onClick = onCenterAddClick),
            contentAlignment = Alignment.Center
        ) {
            MinimalPlusIcon(tint = Color.White, modifier = Modifier.size(26.dp))
        }
    }
}

@Composable
private fun DockTabItem(
    tab: NavTab,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pillBg by animateColorAsState(
        targetValue = if (selected) GlassPrimarySoft else Color.Transparent,
        animationSpec = tween(200),
        label = "pillBg"
    )
    val tintColor by animateColorAsState(
        targetValue = if (selected) GlassPrimary else InkSecondary.copy(alpha = 0.72f),
        animationSpec = tween(200),
        label = "tint"
    )
    val iconScale by animateFloatAsState(
        targetValue = if (selected) 1.08f else 1.0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "scale"
    )

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(pillBg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = tab.icon,
            contentDescription = tab.title,
            tint = tintColor,
            modifier = Modifier
                .size(21.dp)
                .scale(iconScale)
        )
        Text(
            text = tab.title,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = tintColor
        )
    }
}
