package com.pocket.autoledger.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocket.autoledger.ui.theme.GlassAccent
import com.pocket.autoledger.ui.theme.GlassPrimary
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private val OrbSmoothEasing = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)

/**
 * Lightweight, zero-idle-CPU in-app draggable Liquid-Glass AI floating orb.
 * - Lives strictly inside HarvestBill's Compose root (no SYSTEM_ALERT_WINDOW needed, 0 background power).
 * - Drag freely anywhere; snaps smoothly (critically damped, no jelly bounce) to left/right edge.
 * - Softly dims & tucks 7dp into the screen edge after 3s idle so it never obstructs bill rows.
 * - Short tap opens the Dual-Mode AI Workbench; long press jumps straight into Bookkeeping mode.
 */
@Composable
fun InAppFloatingAiOrb(
    initialRightSide: Boolean,
    initialYFraction: Float,
    onPositionSaved: (rightSide: Boolean, yFraction: Float) -> Unit,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val orbSizeDp = 50.dp
    val orbSizePx = with(density) { orbSizeDp.toPx() }
    val edgeMarginPx = with(density) { 10.dp.toPx() }
    val tuckOffsetPx = with(density) { 7.dp.toPx() }
    val topSafePx = with(density) { 78.dp.toPx() }
    val bottomSafePx = with(density) { 132.dp.toPx() }
    val touchSlopPx = with(density) { 8.dp.toPx() }

    val latestOnTap by rememberUpdatedState(onTap)
    val latestOnLongPress by rememberUpdatedState(onLongPress)
    val latestOnPositionSaved by rememberUpdatedState(onPositionSaved)

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val parentW = constraints.maxWidth.toFloat().coerceAtLeast(orbSizePx + edgeMarginPx * 2)
        val parentH = constraints.maxHeight.toFloat().coerceAtLeast(orbSizePx + topSafePx + bottomSafePx)

        val minX = edgeMarginPx
        val maxX = (parentW - orbSizePx - edgeMarginPx).coerceAtLeast(minX)
        val minY = topSafePx
        val maxY = (parentH - orbSizePx - bottomSafePx).coerceAtLeast(minY)

        var isRightSide by remember { mutableStateOf(initialRightSide) }
        var isDragging by remember { mutableStateOf(false) }
        var isIdle by remember { mutableStateOf(false) }
        var interactionTick by remember { mutableIntStateOf(0) }

        val offsetX = remember {
            Animatable(if (initialRightSide) maxX else minX)
        }
        val offsetY = remember {
            Animatable((parentH * initialYFraction).coerceIn(minY, maxY))
        }

        // Keep docked cleanly when foldable/tablet resizes OR when DataStore hydrates saved position on cold start
        LaunchedEffect(initialRightSide, initialYFraction, parentW, parentH) {
            if (!isDragging) {
                isRightSide = initialRightSide
                offsetX.snapTo(if (initialRightSide) maxX else minX)
                offsetY.snapTo((parentH * initialYFraction).coerceIn(minY, maxY))
            }
        }

        // Single one-shot idle fade/tuck timer (ZERO infinite animations -> 0% idle CPU!)
        LaunchedEffect(interactionTick, isDragging) {
            if (isDragging) {
                isIdle = false
            } else {
                isIdle = false
                delay(3200L)
                isIdle = true
            }
        }

        val visualAlpha by animateFloatAsState(
            targetValue = if (isIdle && !isDragging) 0.58f else 0.98f,
            animationSpec = tween(260, easing = OrbSmoothEasing),
            label = "orbIdleAlpha"
        )
        val visualScale by animateFloatAsState(
            targetValue = if (isDragging) 1.07f else 1f,
            animationSpec = tween(160, easing = OrbSmoothEasing),
            label = "orbDragScale"
        )
        val tuckShiftX by animateFloatAsState(
            targetValue = when {
                !isIdle || isDragging -> 0f
                isRightSide -> tuckOffsetPx
                else -> -tuckOffsetPx
            },
            animationSpec = tween(260, easing = OrbSmoothEasing),
            label = "orbEdgeTuck"
        )

        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        x = (offsetX.value + tuckShiftX).roundToInt(),
                        y = offsetY.value.roundToInt()
                    )
                }
                .size(orbSizeDp)
                .graphicsLayer {
                    alpha = visualAlpha
                    scaleX = visualScale
                    scaleY = visualScale
                }
                .shadow(
                    elevation = if (isDragging) 12.dp else 7.dp,
                    shape = CircleShape,
                    ambientColor = GlassPrimary.copy(alpha = 0.35f),
                    spotColor = GlassPrimary.copy(alpha = 0.35f)
                )
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(GlassAccent, GlassPrimary)))
                .border(
                    width = 1.2.dp,
                    brush = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.92f), Color.White.copy(alpha = 0.35f))),
                    shape = CircleShape
                )
                .pointerInput(parentW, parentH) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        down.consume()
                        interactionTick++
                        val downTime = System.currentTimeMillis()
                        var curX = offsetX.value
                        var curY = offsetY.value
                        var totalDx = 0f
                        var totalDy = 0f
                        var moved = false
                        var longPressFired = false

                        val longPressJob = scope.launch {
                            delay(420L)
                            if (!moved && !longPressFired) {
                                longPressFired = true
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                latestOnLongPress()
                            }
                        }

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: event.changes.firstOrNull()
                                    ?: break
                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }

                                val dx = change.position.x - change.previousPosition.x
                                val dy = change.position.y - change.previousPosition.y
                                totalDx += dx
                                totalDy += dy

                                if (!moved && hypot(totalDx.toDouble(), totalDy.toDouble()) > touchSlopPx) {
                                    moved = true
                                    longPressJob.cancel()
                                    isDragging = true
                                }

                                if (moved) {
                                    change.consume()
                                    curX = (curX + dx).coerceIn(minX, maxX)
                                    curY = (curY + dy).coerceIn(minY, maxY)
                                    val snapX = curX
                                    val snapY = curY
                                    scope.launch {
                                        offsetX.snapTo(snapX)
                                        offsetY.snapTo(snapY)
                                    }
                                }
                            }
                        } finally {
                            longPressJob.cancel()
                            isDragging = false
                        }

                        if (moved) {
                            val snapRight = (curX + orbSizePx / 2f) >= parentW / 2f
                            isRightSide = snapRight
                            val targetX = if (snapRight) maxX else minX
                            val clampedY = curY.coerceIn(minY, maxY)
                            val yFrac = (clampedY / parentH).coerceIn(0.14f, 0.84f)
                            latestOnPositionSaved(snapRight, yFrac)
                            scope.launch {
                                offsetX.animateTo(targetX, tween(240, easing = OrbSmoothEasing))
                            }
                            if (abs(curY - clampedY) > 1f) {
                                scope.launch {
                                    offsetY.animateTo(clampedY, tween(200, easing = OrbSmoothEasing))
                                }
                            }
                            interactionTick++
                        } else if (!longPressFired && (System.currentTimeMillis() - downTime) < 420L) {
                            interactionTick++
                            latestOnTap()
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = "AI 记账与小管家",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "AI",
                    fontSize = 9.sp,
                    lineHeight = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White
                )
            }
        }
    }
}
