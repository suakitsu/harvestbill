package com.pocket.autoledger.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocket.autoledger.ui.theme.GlassCardBg
import com.pocket.autoledger.ui.theme.GlassCardBorder
import com.pocket.autoledger.ui.theme.GlassPrimary
import com.pocket.autoledger.ui.theme.InkSecondary

/**
 * Reusable frosted liquid-glass segmented pill control with:
 * - Spring-physics gliding active pill indicator
 * - Smooth color morphing across tabs
 * - Subtle label color + micro-scale transition (zero harsh flicker)
 */
@Composable
fun <T> GlassSegmentedControl(
    items: List<T>,
    selectedItem: T,
    labelProvider: (T) -> String,
    activeColorProvider: (T) -> Color = { GlassPrimary },
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 40.dp,
    containerColor: Color = GlassCardBg,
    borderColor: Color = GlassCardBorder,
    fontSize: TextUnit = 13.sp
) {
    if (items.isEmpty()) return
    val selectedIndex = items.indexOf(selectedItem).coerceAtLeast(0)
    val outerRadius = height / 2
    val innerHeight = height - 6.dp
    val innerRadius = innerHeight / 2

    val indicatorColor by animateColorAsState(
        targetValue = activeColorProvider(selectedItem),
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "segmented_pill_color"
    )

    Surface(
        shape = RoundedCornerShape(outerRadius),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .height(height)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(3.dp)
        ) {
            val slotWidth = maxWidth / items.size
            val indicatorOffset by animateDpAsState(
                targetValue = slotWidth * selectedIndex,
                animationSpec = spring(
                    dampingRatio = 0.80f,
                    stiffness = 460f
                ),
                label = "segmented_pill_offset"
            )

            // Gliding frosted pill indicator
            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(slotWidth)
                    .fillMaxHeight()
                    .shadow(
                        elevation = 4.dp,
                        shape = RoundedCornerShape(innerRadius),
                        ambientColor = indicatorColor.copy(alpha = 0.28f),
                        spotColor = indicatorColor.copy(alpha = 0.28f)
                    )
                    .clip(RoundedCornerShape(innerRadius))
                    .background(indicatorColor)
            )

            // Foreground interactive labels
            Row(modifier = Modifier.fillMaxSize()) {
                items.forEach { item ->
                    val active = item == selectedItem
                    val textColor by animateColorAsState(
                        targetValue = if (active) Color.White else InkSecondary,
                        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                        label = "segmented_label_color"
                    )
                    val labelScale by animateFloatAsState(
                        targetValue = if (active) 1.03f else 0.98f,
                        animationSpec = spring(dampingRatio = 0.78f, stiffness = 520f),
                        label = "segmented_label_scale"
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(innerRadius))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onSelect(item) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = labelProvider(item),
                            fontSize = fontSize,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = textColor,
                            modifier = Modifier.graphicsLayer {
                                scaleX = labelScale
                                scaleY = labelScale
                            }
                        )
                    }
                }
            }
        }
    }
}
