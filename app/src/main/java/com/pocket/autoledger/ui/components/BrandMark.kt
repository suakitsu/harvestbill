package com.pocket.autoledger.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Bespoke HarvestBill Geometric Brand Logo:
 * Deep Sapphire-Cobalt glass squircle + sculpted white 'H' bill monogram + golden harvest sprout.
 */
@Composable
fun GlassBrandLogo(
    size: Dp = 34.dp,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height

        // Deep Sapphire -> Cobalt -> Sky Glass squircle backdrop
        drawRoundRect(
            brush = Brush.linearGradient(
                listOf(Color(0xFF172554), Color(0xFF2563EB), Color(0xFF38BDF8))
            ),
            topLeft = Offset.Zero,
            size = Size(w, h),
            cornerRadius = CornerRadius(w * 0.28f, h * 0.28f)
        )

        // Inner frosted highlight rim
        drawRoundRect(
            color = Color.White.copy(alpha = 0.28f),
            topLeft = Offset(w * 0.05f, h * 0.05f),
            size = Size(w * 0.90f, h * 0.90f),
            cornerRadius = CornerRadius(w * 0.24f, h * 0.24f),
            style = Stroke(width = (w * 0.03f).coerceAtLeast(1f))
        )

        // Left pillar of 'H'
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(w * 0.25f, h * 0.25f),
            size = Size(w * 0.145f, h * 0.50f),
            cornerRadius = CornerRadius(w * 0.06f, h * 0.06f)
        )

        // Right lower pillar of 'H'
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(w * 0.605f, h * 0.44f),
            size = Size(w * 0.145f, h * 0.31f),
            cornerRadius = CornerRadius(w * 0.06f, h * 0.06f)
        )

        // Crossbar of 'H'
        drawRoundRect(
            color = Color(0xFFE0F2FE),
            topLeft = Offset(w * 0.34f, h * 0.47f),
            size = Size(w * 0.32f, h * 0.115f),
            cornerRadius = CornerRadius(w * 0.05f, h * 0.05f)
        )

        // Primary golden harvest leaf rising from top-right of 'H'
        val primaryLeaf = Path().apply {
            moveTo(w * 0.61f, h * 0.41f)
            cubicTo(w * 0.61f, h * 0.27f, w * 0.68f, h * 0.19f, w * 0.80f, h * 0.18f)
            cubicTo(w * 0.80f, h * 0.31f, w * 0.73f, h * 0.40f, w * 0.61f, h * 0.41f)
            close()
        }
        drawPath(primaryLeaf, color = Color(0xFFFBBF24))

        // Secondary delicate golden grain accent
        val secondaryLeaf = Path().apply {
            moveTo(w * 0.57f, h * 0.39f)
            cubicTo(w * 0.50f, h * 0.35f, w * 0.46f, h * 0.29f, w * 0.48f, h * 0.22f)
            cubicTo(w * 0.55f, h * 0.24f, w * 0.59f, h * 0.31f, w * 0.57f, h * 0.39f)
            close()
        }
        drawPath(secondaryLeaf, color = Color(0xFFFDE68A))
    }
}

@Composable
fun MinimalPlusIcon(
    tint: Color = Color.White,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(24.dp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val arm = size.minDimension * 0.34f
        val stroke = size.minDimension * 0.11f
        drawLine(tint, Offset(cx - arm, cy), Offset(cx + arm, cy), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(cx, cy - arm), Offset(cx, cy + arm), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}
