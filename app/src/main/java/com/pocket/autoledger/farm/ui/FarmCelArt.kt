package com.pocket.autoledger.farm.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Clean dark-outlined cel-shaded 2.5D storybook vector art designed to blend natively
 * with Kenney Sketch Town's crisp ink-outlined palette (#2B2320 outline, warm matte fills).
 */
private val InkOutline = Color(0xFF2B2320)
private val LeafDark = Color(0xFF3E8E41)
private val LeafMid = Color(0xFF65B741)
private val LeafBright = Color(0xFF9AD95A)
private val SoilMound = Color(0xFF7B4B2A)

@Composable
fun CelCropIcon(cropId: String, size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val u = this.size.minDimension / 64f
        drawCelCrop(
            cropId = cropId,
            stageIndex = 3,
            baseCenter = Offset(this.size.width * 0.5f, this.size.height * 0.82f),
            unit = u,
            sway = 0f,
            isGolden = false
        )
    }
}

@Composable
fun CelWishTreeIcon(stageIndex: Int, size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val u = this.size.minDimension / 120f
        drawCelWishTree(
            stageIndex = stageIndex,
            baseCenter = Offset(this.size.width * 0.5f, this.size.height * 0.90f),
            unit = u,
            swayTime = 0f
        )
    }
}

fun DrawScope.drawCelCrop(
    cropId: String,
    stageIndex: Int,
    baseCenter: Offset,
    unit: Float,
    sway: Float,
    isGolden: Boolean
) {
    val st = stageIndex.coerceIn(0, 3)
    val strokeW = (2.1f * unit).coerceAtLeast(1.1f)
    val ox = baseCenter.x + sway * unit
    val oy = baseCenter.y

    if (st == 0) {
        // Stage 0: Cute little planted seed mounds + tiny peeking seed
        listOf(-11f to 2f, 0f to -3f, 11f to 3f).forEach { (dx, dy) ->
            val cx = baseCenter.x + dx * unit
            val cy = oy + dy * unit
            drawOval(SoilMound, Offset(cx - 6f * unit, cy - 3.5f * unit), Size(12f * unit, 7f * unit))
            drawOval(InkOutline, Offset(cx - 6f * unit, cy - 3.5f * unit), Size(12f * unit, 7f * unit), style = Stroke(strokeW * 0.85f))
            drawCircle(Color(0xFFE7C88B), 2.4f * unit, Offset(cx, cy - 2.5f * unit))
        }
        return
    }

    if (st == 1) {
        // Stage 1: Tender twin cel-shaded green sprouts
        listOf(-10f to 2f, 8f to -1f).forEach { (dx, dy) ->
            val sx = baseCenter.x + dx * unit
            val sy = oy + dy * unit
            drawLine(LeafDark, Offset(sx, sy), Offset(sx + sway * 0.5f * unit, sy - 11f * unit), strokeWidth = 2.6f * unit, cap = StrokeCap.Round)
            drawOval(LeafBright, Offset(sx - 9f * unit, sy - 16f * unit), Size(9f * unit, 6f * unit))
            drawOval(InkOutline, Offset(sx - 9f * unit, sy - 16f * unit), Size(9f * unit, 6f * unit), style = Stroke(strokeW * 0.75f))
            drawOval(LeafMid, Offset(sx, sy - 15f * unit), Size(9f * unit, 6f * unit))
            drawOval(InkOutline, Offset(sx, sy - 15f * unit), Size(9f * unit, 6f * unit), style = Stroke(strokeW * 0.75f))
        }
        return
    }

    if (st == 2) {
        // Stage 2: Lush growing leafy bush with tiny hint of crop color
        drawOval(Color(0x281E293B), Offset(ox - 18f * unit, oy - 4f * unit), Size(36f * unit, 11f * unit))
        val puffs = listOf(-10f to -10f to 11f, 10f to -9f to 10.5f, 0f to -16f to 12.5f)
        puffs.forEach { (xy, r) ->
            val c = Offset(ox + xy.first * unit, oy + xy.second * unit)
            drawCircle(LeafMid, r * unit, c)
            drawCircle(LeafBright, r * 0.55f * unit, Offset(c.x - r * 0.22f * unit, c.y - r * 0.22f * unit))
            drawCircle(InkOutline, r * unit, c, style = Stroke(strokeW))
        }
        val budCol = when (cropId) {
            "strawberry", "tomato" -> Color(0xFFF43F5E)
            "corn", "wheat" -> Color(0xFFFBBF24)
            "carrot", "pumpkin" -> Color(0xFFF97316)
            "radish" -> Color(0xFFFB7185)
            else -> Color(0xFFBEF264)
        }
        drawCircle(budCol, 3.6f * unit, Offset(ox - 4f * unit, oy - 15f * unit))
        drawCircle(budCol, 3.2f * unit, Offset(ox + 6f * unit, oy - 11f * unit))
        return
    }

    // Stage 3: Plump, lush, unmistakable ripe 2.5D storybook crops!
    drawOval(Color(0x301E293B), Offset(ox - 20f * unit, oy - 4f * unit), Size(40f * unit, 12f * unit))
    if (isGolden) {
        drawCircle(Color(0x44FDE047), 26f * unit, Offset(ox, oy - 16f * unit))
    }

    when (cropId) {
        "radish" -> {
            // Plump rosy-white turnip/radish with leafy green crown
            drawLeafCrown(Offset(ox, oy - 22f * unit), unit, strokeW)
            drawCircle(Color(0xFFFB7185), 14f * unit, Offset(ox, oy - 13f * unit))
            drawOval(Color(0xFFFFF1F2), Offset(ox - 10f * unit, oy - 11f * unit), Size(20f * unit, 11f * unit))
            drawCircle(Color(0xFFFFE4E6), 4.5f * unit, Offset(ox - 5f * unit, oy - 17f * unit))
            drawCircle(InkOutline, 14f * unit, Offset(ox, oy - 13f * unit), style = Stroke(strokeW))
        }
        "cabbage" -> {
            // Layered crisp pastel-green cabbage head
            listOf(-12f to -11f to 11f, 12f to -11f to 11f, 0f to -16f to 12f).forEach { (xy, r) ->
                val c = Offset(ox + xy.first * unit, oy + xy.second * unit)
                drawCircle(LeafDark, r * unit, c)
                drawCircle(InkOutline, r * unit, c, style = Stroke(strokeW))
            }
            drawCircle(Color(0xFFA3E635), 12.5f * unit, Offset(ox, oy - 13f * unit))
            drawCircle(Color(0xFFD9F99D), 7f * unit, Offset(ox - 2.5f * unit, oy - 15.5f * unit))
            drawCircle(InkOutline, 12.5f * unit, Offset(ox, oy - 13f * unit), style = Stroke(strokeW))
        }
        "strawberry" -> {
            // Leafy berry bush studded with glossy red strawberries
            listOf(-10f to -13f to 11f, 10f to -12f to 11f, 0f to -19f to 12f).forEach { (xy, r) ->
                val c = Offset(ox + xy.first * unit, oy + xy.second * unit)
                drawCircle(LeafMid, r * unit, c)
                drawCircle(InkOutline, r * unit, c, style = Stroke(strokeW))
            }
            listOf(-9f to -8f, 9f to -9f, 0f to -15f).forEach { (bx, by) ->
                val bc = Offset(ox + bx * unit, oy + by * unit)
                drawCircle(Color(0xFFEF4444), 6.2f * unit, bc)
                drawCircle(Color(0xFFFCA5A5), 2f * unit, Offset(bc.x - 2f * unit, bc.y - 2f * unit))
                drawCircle(InkOutline, 6.2f * unit, bc, style = Stroke(strokeW * 0.85f))
                drawCircle(Color(0xFFFEF08A), 1.1f * unit, Offset(bc.x + 1.5f * unit, bc.y + 1.2f * unit))
            }
        }
        "corn" -> {
            // Tall golden corn stalks with plump yellow cobs
            listOf(-9f to 0f, 8f to 2f, 0f to -3f).forEach { (cx, cy) ->
                val x0 = ox + cx * unit
                val y0 = oy + cy * unit
                drawOval(Color(0xFFFACC15), Offset(x0 - 6f * unit, y0 - 34f * unit), Size(12f * unit, 24f * unit))
                drawOval(Color(0xFFFEF08A), Offset(x0 - 3.5f * unit, y0 - 30f * unit), Size(4f * unit, 14f * unit))
                drawOval(InkOutline, Offset(x0 - 6f * unit, y0 - 34f * unit), Size(12f * unit, 24f * unit), style = Stroke(strokeW))
                // Green husk wrapping base
                val husk = Path().apply {
                    moveTo(x0 - 8f * unit, y0 - 15f * unit)
                    quadraticTo(x0, y0 - 6f * unit, x0 + 8f * unit, y0 - 15f * unit)
                    lineTo(x0 + 4f * unit, y0 - 2f * unit)
                    lineTo(x0 - 4f * unit, y0 - 2f * unit)
                    close()
                }
                drawPath(husk, LeafMid)
                drawPath(husk, InkOutline, style = Stroke(strokeW * 0.9f, join = StrokeJoin.Round))
            }
        }
        "tomato" -> {
            // Vine bush laden with plump glossy cherry tomatoes
            listOf(-11f to -14f to 11f, 11f to -13f to 11f, 0f to -21f to 13f).forEach { (xy, r) ->
                val c = Offset(ox + xy.first * unit, oy + xy.second * unit)
                drawCircle(LeafDark, r * unit, c)
                drawCircle(InkOutline, r * unit, c, style = Stroke(strokeW))
            }
            listOf(-10f to -9f, 9f to -10f, 1f to -19f).forEach { (tx, ty) ->
                val tc = Offset(ox + tx * unit, oy + ty * unit)
                drawCircle(Color(0xFFDC2626), 7.2f * unit, tc)
                drawCircle(Color(0xFFFCA5A5), 2.4f * unit, Offset(tc.x - 2.2f * unit, tc.y - 2.2f * unit))
                drawCircle(InkOutline, 7.2f * unit, tc, style = Stroke(strokeW * 0.85f))
            }
        }
        "carrot" -> {
            // Cluster of bright orange carrots peeking out of soil with feathery green tops
            listOf(-8f to 1f, 7f to 2f, 0f to -2f).forEach { (cx, cy) ->
                val x0 = ox + cx * unit
                val y0 = oy + cy * unit
                drawLeafCrown(Offset(x0, y0 - 16f * unit), unit * 0.72f, strokeW * 0.8f)
                val body = Path().apply {
                    moveTo(x0 - 6.5f * unit, y0 - 16f * unit)
                    lineTo(x0 + 6.5f * unit, y0 - 16f * unit)
                    lineTo(x0 + 1.5f * unit, y0 - 1f * unit)
                    lineTo(x0 - 1.5f * unit, y0 - 1f * unit)
                    close()
                }
                drawPath(body, Color(0xFFF97316))
                drawPath(body, InkOutline, style = Stroke(strokeW * 0.9f, join = StrokeJoin.Round))
            }
        }
        "pumpkin" -> {
            // Iconic cozy ribbed golden-orange pumpkin!
            drawOval(Color(0xFFEA580C), Offset(ox - 18f * unit, oy - 24f * unit), Size(36f * unit, 24f * unit))
            drawOval(InkOutline, Offset(ox - 18f * unit, oy - 24f * unit), Size(36f * unit, 24f * unit), style = Stroke(strokeW))
            drawOval(Color(0xFFF97316), Offset(ox - 11f * unit, oy - 25f * unit), Size(22f * unit, 25f * unit))
            drawOval(Color(0xFFFDBA74), Offset(ox - 6f * unit, oy - 22f * unit), Size(6f * unit, 12f * unit))
            drawOval(InkOutline, Offset(ox - 11f * unit, oy - 25f * unit), Size(22f * unit, 25f * unit), style = Stroke(strokeW))
            // Curled green stem
            drawRoundRect(
                color = LeafDark,
                topLeft = Offset(ox - 3.5f * unit, oy - 31f * unit),
                size = Size(7f * unit, 9f * unit),
                cornerRadius = CornerRadius(3f * unit, 3f * unit)
            )
            drawRoundRect(
                color = InkOutline,
                topLeft = Offset(ox - 3.5f * unit, oy - 31f * unit),
                size = Size(7f * unit, 9f * unit),
                cornerRadius = CornerRadius(3f * unit, 3f * unit),
                style = Stroke(strokeW * 0.85f)
            )
        }
        else -> {
            // Golden Wheat sheaf!
            listOf(-11f, -4f, 4f, 11f).forEachIndexed { i, wx ->
                val x0 = ox + wx * unit
                val topX = x0 + (wx * 0.35f + sway * 1.4f) * unit
                val h = (26f + (i % 2) * 5f) * unit
                drawLine(Color(0xFFD97706), Offset(x0, oy), Offset(topX, oy - h), strokeWidth = 3f * unit, cap = StrokeCap.Round)
                drawOval(Color(0xFFFBBF24), Offset(topX - 4.5f * unit, oy - h - 10f * unit), Size(9f * unit, 15f * unit))
                drawOval(Color(0xFFFEF08A), Offset(topX - 2f * unit, oy - h - 8f * unit), Size(3.5f * unit, 9f * unit))
                drawOval(InkOutline, Offset(topX - 4.5f * unit, oy - h - 10f * unit), Size(9f * unit, 15f * unit), style = Stroke(strokeW * 0.85f))
            }
        }
    }
}

private fun DrawScope.drawLeafCrown(center: Offset, unit: Float, strokeW: Float) {
    listOf(-8f to -4f, 8f to -4f, 0f to -8f).forEach { (dx, dy) ->
        val p = Offset(center.x + dx * unit, center.y + dy * unit)
        drawOval(LeafBright, Offset(p.x - 6f * unit, p.y - 4f * unit), Size(12f * unit, 8f * unit))
        drawOval(InkOutline, Offset(p.x - 6f * unit, p.y - 4f * unit), Size(12f * unit, 8f * unit), style = Stroke(strokeW * 0.8f))
    }
}

/**
 * 5-Stage Hero Storybook Wish Tree matching Kenney Sketch Town's cel-shaded outlined aesthetic.
 * Strictly grows from cute sapling (0) -> young tree (1) -> lush oak (2) -> cherry blossom (3) -> golden citrus (4).
 */
fun DrawScope.drawCelWishTree(
    stageIndex: Int,
    baseCenter: Offset,
    unit: Float,
    swayTime: Float
) {
    val st = stageIndex.coerceIn(0, 4)
    val scale = when (st) {
        0 -> 0.68f
        1 -> 0.80f
        2 -> 0.92f
        3 -> 1.02f
        else -> 1.12f
    } * unit
    val sw = (2.4f * unit).coerceAtLeast(1.3f)
    val swayX = sin(swayTime * 1.4f) * 2.2f * scale
    val bx = baseCenter.x
    val by = baseCenter.y

    // Soft ground ambient occlusion oval + cozy stone wish shrine border ring!
    drawOval(
        Color(0x301E293B),
        Offset(bx - 36f * scale, by - 11f * scale),
        Size(72f * scale, 24f * scale)
    )
    drawOval(
        Color(0xFFE7DFD3),
        Offset(bx - 30f * scale, by - 9f * scale),
        Size(60f * scale, 19f * scale)
    )
    drawOval(
        InkOutline,
        Offset(bx - 30f * scale, by - 9f * scale),
        Size(60f * scale, 19f * scale),
        style = Stroke(sw * 0.85f)
    )

    // Warm cel-shaded tree trunk with flared roots
    val trunk = Path().apply {
        moveTo(bx - 12f * scale, by + 2f * scale)
        quadraticTo(bx - 8f * scale, by - 22f * scale, bx - 7f * scale + swayX * 0.3f, by - 46f * scale)
        lineTo(bx + 7f * scale + swayX * 0.3f, by - 46f * scale)
        quadraticTo(bx + 8f * scale, by - 22f * scale, bx + 13f * scale, by + 2f * scale)
        close()
    }
    drawPath(trunk, Color(0xFF8C5332))
    drawPath(trunk, InkOutline, style = Stroke(sw, join = StrokeJoin.Round))

    val baseLeaf = when (st) {
        3 -> Color(0xFFF472B6) // Cherry Blossom
        4 -> Color(0xFF4CAF50) // Lush emerald hosting radiant golden citrus
        else -> Color(0xFF56AB3F)
    }
    val hiLeaf = when (st) {
        3 -> Color(0xFFFBCFE8)
        4 -> Color(0xFF8CE05F)
        else -> Color(0xFF8AD85B)
    }
    val shadowLeaf = when (st) {
        3 -> Color(0xFFDB2777)
        4 -> Color(0xFF2E7D32)
        else -> Color(0xFF3A7F31)
    }

    // Layered storybook foliage puffs
    val puffs = if (st == 0) {
        listOf(
            Triple(-10f, -54f, 16f),
            Triple(10f, -54f, 16f),
            Triple(0f, -66f, 18f)
        )
    } else {
        listOf(
            Triple(-24f, -58f, 22f),
            Triple(24f, -56f, 22f),
            Triple(-14f, -78f, 24f),
            Triple(16f, -76f, 23f),
            Triple(0f, -86f, 26f),
            Triple(0f, -54f, 24f)
        )
    }

    // Shadow layer first
    puffs.forEach { (px, py, r) ->
        val c = Offset(bx + px * scale + swayX, by + py * scale)
        drawCircle(shadowLeaf, r * scale, Offset(c.x, c.y + 3f * scale))
    }
    // Main canopy puffs with crisp Sketch Town outline
    puffs.forEach { (px, py, r) ->
        val c = Offset(bx + px * scale + swayX, by + py * scale)
        drawCircle(baseLeaf, r * scale, c)
        drawCircle(hiLeaf, r * 0.56f * scale, Offset(c.x - r * 0.25f * scale, c.y - r * 0.25f * scale))
        drawCircle(InkOutline, r * scale, c, style = Stroke(sw))
    }

    // Stage 3 blossoms / Stage 4 glowing golden oranges!
    if (st == 3) {
        val petals = listOf(-18f to -64f, 14f to -72f, -4f to -82f, 20f to -54f, -8f to -50f, 6f to -60f)
        petals.forEach { (fx, fy) ->
            drawCircle(Color.White, 4.2f * scale, Offset(bx + fx * scale + swayX, by + fy * scale))
            drawCircle(Color(0xFFFDE047), 1.8f * scale, Offset(bx + fx * scale + swayX, by + fy * scale))
        }
    } else if (st == 4) {
        val fruits = listOf(-20f to -58f, 18f to -60f, -8f to -78f, 12f to -78f, 0f to -54f, -14f to -46f, 10f to -48f)
        fruits.forEach { (fx, fy) ->
            val fc = Offset(bx + fx * scale + swayX, by + fy * scale)
            drawCircle(Color(0x55FDE047), 9.5f * scale, fc)
            drawCircle(Color(0xFFF59E0B), 6.2f * scale, fc)
            drawCircle(Color(0xFFFEF08A), 2.3f * scale, Offset(fc.x - 1.8f * scale, fc.y - 1.8f * scale))
            drawCircle(InkOutline, 6.2f * scale, fc, style = Stroke(sw * 0.8f))
        }
    }
}

/**
 * Adorable chibi straw-hat cel-shaded farmer matching Kenney Sketch Town's crisp storybook look.
 */
fun DrawScope.drawCelFarmer(
    footPos: Offset,
    unit: Float,
    facingRight: Boolean,
    walkTime: Float,
    isMoving: Boolean
) {
    val sw = (2.1f * unit).coerceAtLeast(1.1f)
    val hop = if (isMoving) abs(sin(walkTime * 11f)) * 5.5f * unit else sin(walkTime * 2.5f) * 0.8f * unit
    val stepSwing = if (isMoving) sin(walkTime * 11f) * 4.5f * unit else 0f
    val fx = footPos.x
    val fy = footPos.y - hop
    val dir = if (facingRight) 1f else -1f

    // Ground shadow
    drawOval(Color(0x341E293B), Offset(fx - 13f * unit, footPos.y - 4f * unit), Size(26f * unit, 9f * unit))

    // Cute boots
    drawOval(Color(0xFF6B3E26), Offset(fx - 8f * unit + stepSwing, fy - 7f * unit), Size(7.5f * unit, 6.5f * unit))
    drawOval(InkOutline, Offset(fx - 8f * unit + stepSwing, fy - 7f * unit), Size(7.5f * unit, 6.5f * unit), style = Stroke(sw * 0.85f))
    drawOval(Color(0xFF6B3E26), Offset(fx + 0.5f * unit - stepSwing, fy - 7f * unit), Size(7.5f * unit, 6.5f * unit))
    drawOval(InkOutline, Offset(fx + 0.5f * unit - stepSwing, fy - 7f * unit), Size(7.5f * unit, 6.5f * unit), style = Stroke(sw * 0.85f))

    // White shirt sleeves + Denim blue overalls body
    drawRoundRect(
        color = Color(0xFFFFFBF0),
        topLeft = Offset(fx - 11f * unit, fy - 24f * unit),
        size = Size(22f * unit, 16f * unit),
        cornerRadius = CornerRadius(7f * unit, 7f * unit)
    )
    drawRoundRect(
        color = InkOutline,
        topLeft = Offset(fx - 11f * unit, fy - 24f * unit),
        size = Size(22f * unit, 16f * unit),
        cornerRadius = CornerRadius(7f * unit, 7f * unit),
        style = Stroke(sw)
    )
    // Denim overalls bib & trousers
    drawRoundRect(
        color = Color(0xFF3B82F6),
        topLeft = Offset(fx - 8.5f * unit, fy - 20f * unit),
        size = Size(17f * unit, 15f * unit),
        cornerRadius = CornerRadius(5f * unit, 5f * unit)
    )
    drawRoundRect(
        color = InkOutline,
        topLeft = Offset(fx - 8.5f * unit, fy - 20f * unit),
        size = Size(17f * unit, 15f * unit),
        cornerRadius = CornerRadius(5f * unit, 5f * unit),
        style = Stroke(sw * 0.9f)
    )
    // Brass buttons
    drawCircle(Color(0xFFFDE047), 1.6f * unit, Offset(fx - 4f * unit, fy - 17f * unit))
    drawCircle(Color(0xFFFDE047), 1.6f * unit, Offset(fx + 4f * unit, fy - 17f * unit))

    // Warm smiling chibi head
    val headC = Offset(fx, fy - 33f * unit)
    drawCircle(Color(0xFFFDE2C4), 11.5f * unit, headC)
    drawCircle(InkOutline, 11.5f * unit, headC, style = Stroke(sw))
    // Rosy cheeks + cheerful eyes
    drawCircle(Color(0x66FB7185), 2.5f * unit, Offset(headC.x + (dir * 2f - 4.5f) * unit, headC.y + 3f * unit))
    drawCircle(Color(0x66FB7185), 2.5f * unit, Offset(headC.x + (dir * 2f + 4.5f) * unit, headC.y + 3f * unit))
    drawCircle(InkOutline, 1.7f * unit, Offset(headC.x + (dir * 2f - 3.2f) * unit, headC.y + 0.2f * unit))
    drawCircle(InkOutline, 1.7f * unit, Offset(headC.x + (dir * 2f + 3.2f) * unit, headC.y + 0.2f * unit))

    // Wide-brimmed golden straw farmer hat with red ribbon!
    drawOval(Color(0xFFFBBF24), Offset(headC.x - 19f * unit, headC.y - 12f * unit), Size(38f * unit, 11f * unit))
    drawOval(InkOutline, Offset(headC.x - 19f * unit, headC.y - 12f * unit), Size(38f * unit, 11f * unit), style = Stroke(sw))
    // Hat crown
    drawOval(Color(0xFFFDE047), Offset(headC.x - 11f * unit, headC.y - 19f * unit), Size(22f * unit, 13f * unit))
    drawOval(InkOutline, Offset(headC.x - 11f * unit, headC.y - 19f * unit), Size(22f * unit, 13f * unit), style = Stroke(sw))
    // Red ribbon band
    drawRoundRect(
        color = Color(0xFFEF4444),
        topLeft = Offset(headC.x - 10.5f * unit, headC.y - 10.5f * unit),
        size = Size(21f * unit, 3.6f * unit),
        cornerRadius = CornerRadius(2f * unit, 2f * unit)
    )
}

/**
 * Plump cel-shaded storybook hen matching Sketch Town's crisp ink style.
 */
fun DrawScope.drawCelChicken(
    footPos: Offset,
    unit: Float,
    facingRight: Boolean,
    animTime: Float,
    isPecking: Boolean
) {
    val sw = (1.8f * unit).coerceAtLeast(1.0f)
    val dir = if (facingRight) 1f else -1f
    val bob = if (isPecking) abs(sin(animTime * 7f)) * 2.5f * unit else abs(sin(animTime * 9f)) * 2f * unit
    val cx = footPos.x
    val cy = footPos.y - bob

    drawOval(Color(0x2A1E293B), Offset(cx - 9f * unit, footPos.y - 3f * unit), Size(18f * unit, 6f * unit))
    // Tiny orange feet
    drawLine(Color(0xFFF59E0B), Offset(cx - 2.5f * unit, footPos.y), Offset(cx - 2.5f * unit, cy - 4f * unit), 1.8f * unit)
    drawLine(Color(0xFFF59E0B), Offset(cx + 2.5f * unit, footPos.y), Offset(cx + 2.5f * unit, cy - 4f * unit), 1.8f * unit)
    // Plump cream-white body
    drawOval(Color(0xFFFFFBEB), Offset(cx - 9.5f * unit, cy - 15f * unit), Size(19f * unit, 13f * unit))
    drawOval(InkOutline, Offset(cx - 9.5f * unit, cy - 15f * unit), Size(19f * unit, 13f * unit), style = Stroke(sw))
    // Head (dips down when pecking!)
    val hx = cx + dir * 7.5f * unit
    val hy = cy - (if (isPecking) 10.5f else 15.5f) * unit
    drawCircle(Color(0xFFFFFBEB), 5.6f * unit, Offset(hx, hy))
    drawCircle(InkOutline, 5.6f * unit, Offset(hx, hy), style = Stroke(sw))
    // Red comb + orange beak + tiny eye
    drawCircle(Color(0xFFEF4444), 2.4f * unit, Offset(hx - dir * 1f * unit, hy - 5.5f * unit))
    drawCircle(Color(0xFFF97316), 2.2f * unit, Offset(hx + dir * 5.2f * unit, hy + 0.5f * unit))
    drawCircle(InkOutline, 1.1f * unit, Offset(hx + dir * 1.8f * unit, hy - 0.8f * unit))
}

/**
 * Cute chubby cel-shaded spotted milk cow matching Sketch Town's storybook palette.
 */
fun DrawScope.drawCelCow(
    footPos: Offset,
    unit: Float,
    facingRight: Boolean,
    animTime: Float,
    isGrazing: Boolean
) {
    val sw = (2.1f * unit).coerceAtLeast(1.1f)
    val dir = if (facingRight) 1f else -1f
    val bob = if (isGrazing) 0f else abs(sin(animTime * 6f)) * 2f * unit
    val cx = footPos.x
    val cy = footPos.y - bob

    drawOval(Color(0x2E1E293B), Offset(cx - 21f * unit, footPos.y - 5f * unit), Size(42f * unit, 12f * unit))
    // 4 short legs
    listOf(-12f, -4f, 6f, 13f).forEach { lx ->
        drawRoundRect(
            color = Color(0xFFFFFBF0),
            topLeft = Offset(cx + lx * unit - 2.5f * unit, cy - 11f * unit),
            size = Size(5f * unit, 11f * unit),
            cornerRadius = CornerRadius(2f * unit, 2f * unit)
        )
        drawRoundRect(
            color = InkOutline,
            topLeft = Offset(cx + lx * unit - 2.5f * unit, cy - 11f * unit),
            size = Size(5f * unit, 11f * unit),
            cornerRadius = CornerRadius(2f * unit, 2f * unit),
            style = Stroke(sw * 0.85f)
        )
    }
    // Chubby body with dark brown-charcoal spots
    drawRoundRect(
        color = Color(0xFFFFFBF0),
        topLeft = Offset(cx - 19f * unit, cy - 28f * unit),
        size = Size(38f * unit, 21f * unit),
        cornerRadius = CornerRadius(10f * unit, 10f * unit)
    )
    drawCircle(Color(0xFF443731), 5.5f * unit, Offset(cx - 5f * unit, cy - 21f * unit))
    drawCircle(Color(0xFF443731), 4.2f * unit, Offset(cx + 8f * unit, cy - 15f * unit))
    drawRoundRect(
        color = InkOutline,
        topLeft = Offset(cx - 19f * unit, cy - 28f * unit),
        size = Size(38f * unit, 21f * unit),
        cornerRadius = CornerRadius(10f * unit, 10f * unit),
        style = Stroke(sw)
    )
    // Head + pink snout + tiny horns
    val hx = cx + dir * 18f * unit
    val hy = cy - (if (isGrazing) 13f else 24f) * unit
    drawCircle(Color(0xFFFFFBF0), 9.5f * unit, Offset(hx, hy))
    drawCircle(InkOutline, 9.5f * unit, Offset(hx, hy), style = Stroke(sw))
    // Pink muzzle
    drawOval(Color(0xFFFBCFE8), Offset(hx + dir * 2f * unit - 6f * unit, hy + 1f * unit), Size(12f * unit, 8f * unit))
    drawOval(InkOutline, Offset(hx + dir * 2f * unit - 6f * unit, hy + 1f * unit), Size(12f * unit, 8f * unit), style = Stroke(sw * 0.8f))
    // Tiny horns & eye
    drawCircle(Color(0xFFE7C88B), 2.5f * unit, Offset(hx - 4f * unit, hy - 8.5f * unit))
    drawCircle(Color(0xFFE7C88B), 2.5f * unit, Offset(hx + 4f * unit, hy - 8.5f * unit))
    drawCircle(InkOutline, 1.5f * unit, Offset(hx + dir * 2.2f * unit, hy - 2f * unit))
}

/**
 * Colorful cel-shaded wooden produce baskets sitting neatly under the Market Stall pavilion.
 */
fun DrawScope.drawCelMarketBaskets(center: Offset, unit: Float) {
    val sw = (1.8f * unit).coerceAtLeast(1.0f)
    val baskets = listOf(
        Triple(-20f, 4f, Color(0xFFEF4444)),   // tomatoes
        Triple(0f, 10f, Color(0xFFFACC15)),    // corn/citrus
        Triple(20f, 2f, Color(0xFFF97316))     // pumpkins/carrots
    )
    baskets.forEach { (dx, dy, produceCol) ->
        val bx = center.x + dx * unit
        val by = center.y + dy * unit
        drawRoundRect(
            color = Color(0xFFC28246),
            topLeft = Offset(bx - 10f * unit, by - 7f * unit),
            size = Size(20f * unit, 12f * unit),
            cornerRadius = CornerRadius(4f * unit, 4f * unit)
        )
        drawRoundRect(
            color = InkOutline,
            topLeft = Offset(bx - 10f * unit, by - 7f * unit),
            size = Size(20f * unit, 12f * unit),
            cornerRadius = CornerRadius(4f * unit, 4f * unit),
            style = Stroke(sw)
        )
        listOf(-4.5f, 0f, 4.5f).forEach { px ->
            drawCircle(produceCol, 3.8f * unit, Offset(bx + px * unit, by - 7.5f * unit))
            drawCircle(InkOutline, 3.8f * unit, Offset(bx + px * unit, by - 7.5f * unit), style = Stroke(sw * 0.75f))
        }
    }
}

/**
 * Colorful cel-shaded wildflower meadow clusters breaking up bare grass tiles.
 */
fun DrawScope.drawCelWildflowers(center: Offset, unit: Float, variant: Int) {
    val palette = when (variant % 4) {
        0 -> listOf(Color(0xFFFDE047), Color(0xFFFFFFFF), Color(0xFFFBBF24))
        1 -> listOf(Color(0xFFF472B6), Color(0xFFFBCFE8), Color(0xFFFFFFFF))
        2 -> listOf(Color(0xFFA78BFA), Color(0xFFC4B5FD), Color(0xFFFDE047))
        else -> listOf(Color(0xFFFB7185), Color(0xFFFDE047), Color(0xFFFFFFFF))
    }
    val spots = listOf(-16f to -4f, -3f to 6f, 13f to -2f, 5f to -10f, -10f to 8f)
    spots.forEachIndexed { idx, (dx, dy) ->
        val p = Offset(center.x + dx * unit, center.y + dy * unit)
        drawOval(LeafDark.copy(alpha = 0.72f), Offset(p.x - 5f * unit, p.y - 1.5f * unit), Size(10f * unit, 5f * unit))
        val col = palette[idx % palette.size]
        drawCircle(InkOutline, 3.8f * unit, Offset(p.x, p.y - 2.4f * unit))
        drawCircle(col, 2.9f * unit, Offset(p.x, p.y - 2.4f * unit))
        drawCircle(Color(0xFFF59E0B), 1.1f * unit, Offset(p.x, p.y - 2.4f * unit))
    }
}

/**
 * Vibrant broadleaf orchard & cherry blossom trees (Sakura pink / Red apple / Golden maple)
 * mixed with Sketch Town pines for warm Miyazaki color richness.
 */
fun DrawScope.drawCelBlossomTree(baseCenter: Offset, unit: Float, variant: Int, swayTime: Float) {
    val sw = (2.1f * unit).coerceAtLeast(1.1f)
    val sway = sin(swayTime * 1.5f + variant * 1.7f) * 2.0f * unit
    val bx = baseCenter.x
    val by = baseCenter.y

    drawOval(Color(0x281E293B), Offset(bx - 22f * unit, by - 7f * unit), Size(44f * unit, 14f * unit))
    val trunk = Path().apply {
        moveTo(bx - 7f * unit, by)
        lineTo(bx - 5f * unit + sway * 0.25f, by - 32f * unit)
        lineTo(bx + 5f * unit + sway * 0.25f, by - 32f * unit)
        lineTo(bx + 7f * unit, by)
        close()
    }
    drawPath(trunk, Color(0xFF8C5332))
    drawPath(trunk, InkOutline, style = Stroke(sw, join = StrokeJoin.Round))

    val (baseCol, hiCol, dotCol) = when (variant % 3) {
        0 -> Triple(Color(0xFFF9A8D4), Color(0xFFFCE7F3), Color(0xFFFFFFFF))
        1 -> Triple(Color(0xFF4ADE80), Color(0xFF86EFAC), Color(0xFFEF4444))
        else -> Triple(Color(0xFFFBBF24), Color(0xFFFEF08A), Color(0xFFF97316))
    }
    val puffs = listOf(
        Triple(-14f, -40f, 15f),
        Triple(14f, -38f, 15f),
        Triple(-6f, -54f, 16f),
        Triple(9f, -52f, 15f),
        Triple(0f, -42f, 16f)
    )
    puffs.forEach { (px, py, r) ->
        val c = Offset(bx + px * unit + sway, by + py * unit)
        drawCircle(baseCol, r * unit, c)
        drawCircle(hiCol, r * 0.52f * unit, Offset(c.x - r * 0.24f * unit, c.y - r * 0.24f * unit))
        drawCircle(InkOutline, r * unit, c, style = Stroke(sw))
    }
    listOf(-12f to -42f, 10f to -46f, 0f to -54f, -3f to -36f, 14f to -36f).forEach { (dx, dy) ->
        val dc = Offset(bx + dx * unit + sway, by + dy * unit)
        drawCircle(dotCol, 3.2f * unit, dc)
        if (variant % 3 == 1) drawCircle(InkOutline, 3.2f * unit, dc, style = Stroke(sw * 0.65f))
    }
}

/**
 * Live rotating 4-blade wooden & cream-canvas Windmill Sails mounted on the Silo Tower!
 */
fun DrawScope.drawCelWindmillSails(hub: Offset, unit: Float, angleRad: Float) {
    val sw = (2.2f * unit).coerceAtLeast(1.2f)
    for (i in 0 until 4) {
        val a = angleRad + i * (PI.toFloat() * 0.5f)
        val ca = cos(a)
        val sa = sin(a)
        val px = -sa
        val py = ca
        val len = 43f * unit
        val tip = Offset(hub.x + ca * len, hub.y + sa * len)
        val sail = Path().apply {
            moveTo(hub.x + ca * 11f * unit, hub.y + sa * 11f * unit)
            lineTo(tip.x, tip.y)
            lineTo(tip.x + px * 12f * unit, tip.y + py * 12f * unit)
            lineTo(hub.x + ca * 11f * unit + px * 10f * unit, hub.y + sa * 11f * unit + py * 10f * unit)
            close()
        }
        drawPath(sail, Color(0xFFFFFBEB))
        drawPath(sail, InkOutline, style = Stroke(sw * 0.9f, join = StrokeJoin.Round))
        drawLine(Color(0xFF7C4A27), hub, tip, strokeWidth = 4.0f * unit, cap = StrokeCap.Round)
        drawLine(InkOutline, hub, tip, strokeWidth = 1.5f * unit, cap = StrokeCap.Round)
    }
    drawCircle(Color(0xFF8C5332), 7.5f * unit, hub)
    drawCircle(InkOutline, 7.5f * unit, hub, style = Stroke(sw))
    drawCircle(Color(0xFFFDE047), 3.0f * unit, hub)
}

/**
 * Cozy wooden countryside lantern post with warm golden light pool in Night Mode.
 */
fun DrawScope.drawCelLanternPost(footPos: Offset, unit: Float, isNight: Boolean) {
    val sw = (1.8f * unit).coerceAtLeast(1.0f)
    val fx = footPos.x
    val fy = footPos.y
    val lampCenter = Offset(fx + 7f * unit, fy - 28f * unit)

    if (isNight) {
        drawCircle(
            brush = androidx.compose.ui.graphics.Brush.radialGradient(
                listOf(Color(0x78FFB347), Color(0x2CFDE047), Color.Transparent),
                center = Offset(fx, fy - 6f * unit),
                radius = 58f * unit
            ),
            radius = 58f * unit,
            center = Offset(fx, fy - 6f * unit)
        )
        drawCircle(
            brush = androidx.compose.ui.graphics.Brush.radialGradient(
                listOf(Color(0xCCFEF08A), Color(0x50FFB347), Color.Transparent),
                center = lampCenter,
                radius = 30f * unit
            ),
            radius = 30f * unit,
            center = lampCenter
        )
    }

    drawOval(Color(0x281E293B), Offset(fx - 6f * unit, fy - 2.5f * unit), Size(12f * unit, 5f * unit))
    drawLine(Color(0xFF6B3E26), Offset(fx, fy), Offset(fx, fy - 34f * unit), strokeWidth = 3.8f * unit, cap = StrokeCap.Round)
    drawLine(InkOutline, Offset(fx, fy), Offset(fx, fy - 34f * unit), strokeWidth = 1.3f * unit, cap = StrokeCap.Round)
    drawLine(Color(0xFF6B3E26), Offset(fx, fy - 33f * unit), Offset(fx + 8f * unit, fy - 33f * unit), strokeWidth = 3.0f * unit, cap = StrokeCap.Round)
    drawRoundRect(
        color = if (isNight) Color(0xFFFEF08A) else Color(0xFFFDE68A),
        topLeft = Offset(lampCenter.x - 4.2f * unit, lampCenter.y - 4.5f * unit),
        size = Size(8.4f * unit, 9.5f * unit),
        cornerRadius = CornerRadius(3f * unit, 3f * unit)
    )
    drawRoundRect(
        color = InkOutline,
        topLeft = Offset(lampCenter.x - 4.2f * unit, lampCenter.y - 4.5f * unit),
        size = Size(8.4f * unit, 9.5f * unit),
        cornerRadius = CornerRadius(3f * unit, 3f * unit),
        style = Stroke(sw * 0.85f)
    )
}

/**
 * Golden hay bales & cute red-scarf scarecrow beside the Barn & Wheat patch.
 */
fun DrawScope.drawCelHayBales(center: Offset, unit: Float) {
    val sw = (1.9f * unit).coerceAtLeast(1.0f)
    listOf(-12f to 4f, 11f to 6f, 0f to -6f).forEach { (dx, dy) ->
        val cx = center.x + dx * unit
        val cy = center.y + dy * unit
        drawRoundRect(
            color = Color(0xFFF59E0B),
            topLeft = Offset(cx - 12f * unit, cy - 8f * unit),
            size = Size(24f * unit, 15f * unit),
            cornerRadius = CornerRadius(5f * unit, 5f * unit)
        )
        drawOval(Color(0xFFFDE047), Offset(cx - 11f * unit, cy - 7f * unit), Size(10f * unit, 13f * unit))
        drawRoundRect(
            color = InkOutline,
            topLeft = Offset(cx - 12f * unit, cy - 8f * unit),
            size = Size(24f * unit, 15f * unit),
            cornerRadius = CornerRadius(5f * unit, 5f * unit),
            style = Stroke(sw)
        )
        drawLine(Color(0xFF92400E), Offset(cx + 2f * unit, cy - 8f * unit), Offset(cx + 2f * unit, cy + 7f * unit), 1.8f * unit)
    }
}

fun DrawScope.drawCelScarecrow(footPos: Offset, unit: Float, swayTime: Float) {
    val sw = (1.9f * unit).coerceAtLeast(1.0f)
    val tilt = sin(swayTime * 1.8f) * 2.0f * unit
    val fx = footPos.x
    val fy = footPos.y
    drawOval(Color(0x2A1E293B), Offset(fx - 9f * unit, fy - 3f * unit), Size(18f * unit, 6f * unit))
    drawLine(Color(0xFF7C4A27), Offset(fx, fy), Offset(fx + tilt, fy - 34f * unit), 3.6f * unit, cap = StrokeCap.Round)
    drawLine(Color(0xFF7C4A27), Offset(fx - 15f * unit + tilt, fy - 22f * unit), Offset(fx + 15f * unit + tilt, fy - 22f * unit), 3.2f * unit, cap = StrokeCap.Round)
    drawRoundRect(Color(0xFF38BDF8), Offset(fx - 8f * unit + tilt, fy - 25f * unit), Size(16f * unit, 14f * unit), CornerRadius(4f * unit, 4f * unit))
    drawRoundRect(InkOutline, Offset(fx - 8f * unit + tilt, fy - 25f * unit), Size(16f * unit, 14f * unit), CornerRadius(4f * unit, 4f * unit), style = Stroke(sw * 0.85f))
    drawRoundRect(Color(0xFFEF4444), Offset(fx - 7f * unit + tilt, fy - 27f * unit), Size(14f * unit, 4.5f * unit), CornerRadius(2f * unit, 2f * unit))
    drawCircle(Color(0xFFFDE68A), 7f * unit, Offset(fx + tilt, fy - 32f * unit))
    drawCircle(InkOutline, 7f * unit, Offset(fx + tilt, fy - 32f * unit), style = Stroke(sw * 0.85f))
    drawOval(Color(0xFFD97706), Offset(fx - 12f * unit + tilt, fy - 39f * unit), Size(24f * unit, 7f * unit))
    drawOval(InkOutline, Offset(fx - 12f * unit + tilt, fy - 39f * unit), Size(24f * unit, 7f * unit), style = Stroke(sw * 0.85f))
}

/**
 * Fluttering colorful butterfly drifting lazily over sunlit wildflowers & crops.
 */
fun DrawScope.drawCelButterfly(pos: Offset, unit: Float, wingPhase: Float, color: Color) {
    val flap = 0.35f + 0.65f * abs(sin(wingPhase))
    val w = 7.5f * unit * flap
    val h = 6.5f * unit
    drawOval(color, Offset(pos.x - w - 1f * unit, pos.y - h * 0.5f), Size(w, h))
    drawOval(InkOutline, Offset(pos.x - w - 1f * unit, pos.y - h * 0.5f), Size(w, h), style = Stroke((1.2f * unit).coerceAtLeast(0.8f)))
    drawOval(color, Offset(pos.x + 1f * unit, pos.y - h * 0.5f), Size(w, h))
    drawOval(InkOutline, Offset(pos.x + 1f * unit, pos.y - h * 0.5f), Size(w, h), style = Stroke((1.2f * unit).coerceAtLeast(0.8f)))
}

/**
 * Clean 2.5D isometric wooden arch footbridge spanning NE <-> SW across the river at (7, 11),
 * matching Sketch Town's crisp #2B2320 ink-outlined storybook style with zero sunken cube walls.
 */
fun DrawScope.drawCelIsoBridge(
    centerScreen: Offset,
    sc: Float
) {
    // Basis vectors for 1 isometric tile in screen space:
    // +col (SE): (+110, +50) * sc ; +row (SW, bridge span direction): (-110, +50) * sc
    val colVec = Offset(FarmAssetAtlas.ISO_DX * sc, FarmAssetAtlas.ISO_DY * sc)
    val rowVec = Offset(-FarmAssetAtlas.ISO_DX * sc, FarmAssetAtlas.ISO_DY * sc)
    val sw = (2.8f * sc).coerceAtLeast(1.4f)

    fun pt(dc: Float, dr: Float, lift: Float = 0f): Offset = Offset(
        centerScreen.x + colVec.x * dc + rowVec.x * dr,
        centerScreen.y + colVec.y * dc + rowVec.y * dr - lift * sc
    )

    // Soft water shadow directly underneath the bridge span
    val shadow = Path().apply {
        moveTo(pt(-0.32f, -0.58f, -6f).x, pt(-0.32f, -0.58f, -6f).y)
        lineTo(pt(0.36f, -0.58f, -6f).x, pt(0.36f, -0.58f, -6f).y)
        lineTo(pt(0.36f, 0.58f, -6f).x, pt(0.36f, 0.58f, -6f).y)
        lineTo(pt(-0.32f, 0.58f, -6f).x, pt(-0.32f, 0.58f, -6f).y)
        close()
    }
    drawPath(shadow, Color(0x30164E63))

    // Back-left railing (NW edge, dc = -0.32) drawn BEFORE deck so deck overlaps its base cleanly
    val backPosts = listOf(-0.56f, -0.18f, 0.20f, 0.56f)
    backPosts.forEach { dr ->
        val arch = (1f - (dr / 0.62f) * (dr / 0.62f)).coerceAtLeast(0f) * 14f
        val b = pt(-0.30f, dr, arch)
        val t = pt(-0.30f, dr, arch + 24f)
        drawLine(Color(0xFF7C4A27), b, t, strokeWidth = 6.5f * sc, cap = StrokeCap.Round)
        drawLine(InkOutline, b, t, strokeWidth = 2.0f * sc, cap = StrokeCap.Round)
    }
    val backRail = Path().apply {
        val p0 = pt(-0.30f, -0.56f, 24f)
        val pm = pt(-0.30f, 0f, 38f)
        val p1 = pt(-0.30f, 0.56f, 24f)
        moveTo(p0.x, p0.y)
        quadraticTo(pm.x, pm.y, p1.x, p1.y)
    }
    drawPath(backRail, InkOutline, style = Stroke(8.5f * sc, cap = StrokeCap.Round))
    drawPath(backRail, Color(0xFFB47442), style = Stroke(4.5f * sc, cap = StrokeCap.Round))

    // Gently arched wooden plank bridge deck (spans dr = -0.62..+0.62 seamlessly meeting road on both banks!)
    val deck = Path().apply {
        val a0 = pt(-0.30f, -0.62f, 0f)
        val a1 = pt(0.30f, -0.62f, 0f)
        val m1 = pt(0.30f, 0f, 16f)
        val b1 = pt(0.30f, 0.62f, 0f)
        val b0 = pt(-0.30f, 0.62f, 0f)
        val m0 = pt(-0.30f, 0f, 16f)
        moveTo(a0.x, a0.y)
        lineTo(a1.x, a1.y)
        quadraticTo(m1.x, m1.y, b1.x, b1.y)
        lineTo(b0.x, b0.y)
        quadraticTo(m0.x, m0.y, a0.x, a0.y)
        close()
    }
    drawPath(deck, Color(0xFFD69E68))
    // Side beam thickness along front-right edge (dc = +0.30)
    val sideBeam = Path().apply {
        val a1 = pt(0.30f, -0.62f, 0f)
        val m1 = pt(0.30f, 0f, 16f)
        val b1 = pt(0.30f, 0.62f, 0f)
        val b1d = pt(0.30f, 0.62f, -10f)
        val m1d = pt(0.30f, 0f, 4f)
        val a1d = pt(0.30f, -0.62f, -10f)
        moveTo(a1.x, a1.y)
        quadraticTo(m1.x, m1.y, b1.x, b1.y)
        lineTo(b1d.x, b1d.y)
        quadraticTo(m1d.x, m1d.y, a1d.x, a1d.y)
        close()
    }
    drawPath(sideBeam, Color(0xFF9C6234))
    drawPath(sideBeam, InkOutline, style = Stroke(sw * 0.85f, join = StrokeJoin.Round))

    // Individual wooden deck plank lines
    for (k in -4..4) {
        val dr = k * 0.13f
        val arch = (1f - (dr / 0.65f) * (dr / 0.65f)).coerceAtLeast(0f) * 14f
        drawLine(
            color = Color(0xFF8C5332).copy(alpha = 0.72f),
            start = pt(-0.29f, dr, arch),
            end = pt(0.29f, dr, arch),
            strokeWidth = (2.1f * sc).coerceAtLeast(1.1f)
        )
    }
    drawPath(deck, InkOutline, style = Stroke(sw, join = StrokeJoin.Round))

    // Front-right railing (SE edge, dc = +0.30) drawn IN FRONT of deck
    backPosts.forEach { dr ->
        val arch = (1f - (dr / 0.62f) * (dr / 0.62f)).coerceAtLeast(0f) * 14f
        val b = pt(0.30f, dr, arch)
        val t = pt(0.30f, dr, arch + 26f)
        drawLine(InkOutline, b, t, strokeWidth = 9.0f * sc, cap = StrokeCap.Round)
        drawLine(Color(0xFFA06436), b, t, strokeWidth = 5.0f * sc, cap = StrokeCap.Round)
    }
    val frontRail = Path().apply {
        val p0 = pt(0.30f, -0.56f, 26f)
        val pm = pt(0.30f, 0f, 40f)
        val p1 = pt(0.30f, 0.56f, 26f)
        moveTo(p0.x, p0.y)
        quadraticTo(pm.x, pm.y, p1.x, p1.y)
    }
    drawPath(frontRail, InkOutline, style = Stroke(9.2f * sc, cap = StrokeCap.Round))
    drawPath(frontRail, Color(0xFFC88A52), style = Stroke(5.0f * sc, cap = StrokeCap.Round))
}

/**
 * Custom 2.5D Isometric Raised Timber-Framed Garden Bed with sculpted tilled soil furrows
 * (replaces narrow Sketch Town furrow strip with a lush, tactile Hay-Day / Townscaper planter bed).
 */
fun DrawScope.drawCelGardenPlot(
    centerScreen: Offset,
    sc: Float,
    isFertileOrGreenhouse: Boolean,
    isWatered: Boolean
) {
    val colVec = Offset(FarmAssetAtlas.ISO_DX * sc, FarmAssetAtlas.ISO_DY * sc)
    val rowVec = Offset(-FarmAssetAtlas.ISO_DX * sc, FarmAssetAtlas.ISO_DY * sc)
    val sw = (2.2f * sc).coerceAtLeast(1.2f)
    val half = 0.43f
    val inner = 0.355f
    val wallH = 12f * sc

    fun pt(dc: Float, dr: Float, lift: Float = 0f): Offset = Offset(
        centerScreen.x + colVec.x * dc + rowVec.x * dr,
        centerScreen.y + colVec.y * dc + rowVec.y * dr - lift
    )

    val topN = pt(-half, -half, wallH)
    val topE = pt(half, -half, wallH)
    val topS = pt(half, half, wallH)
    val topW = pt(-half, half, wallH)
    val botE = pt(half, -half, 0f)
    val botS = pt(half, half, 0f)
    val botW = pt(-half, half, 0f)

    // Soft ground ambient occlusion shadow right beneath the raised timber bed
    val shadow = Path().apply {
        val sh = half + 0.04f
        val sN = pt(-sh, -sh, -2f * sc)
        val sE = pt(sh, -sh, -2f * sc)
        val sS = pt(sh, sh, -2f * sc)
        val sW = pt(-sh, sh, -2f * sc)
        moveTo(sN.x, sN.y); lineTo(sE.x, sE.y); lineTo(sS.x, sS.y); lineTo(sW.x, sW.y); close()
    }
    drawPath(shadow, Color(0x281E293B))

    // 3D front-left (SW) & front-right (SE) timber side walls
    val rimLight = if (isFertileOrGreenhouse) Color(0xFFB37448) else Color(0xFFD89E63)
    val wallLeftCol = if (isFertileOrGreenhouse) Color(0xFF7D4B2B) else Color(0xFFB37640)
    val wallRightCol = if (isFertileOrGreenhouse) Color(0xFF60371E) else Color(0xFF935B2D)

    val leftWall = Path().apply {
        moveTo(topW.x, topW.y); lineTo(topS.x, topS.y); lineTo(botS.x, botS.y); lineTo(botW.x, botW.y); close()
    }
    drawPath(leftWall, wallLeftCol)
    drawPath(leftWall, InkOutline, style = Stroke(sw * 0.9f, join = StrokeJoin.Round))

    val rightWall = Path().apply {
        moveTo(topS.x, topS.y); lineTo(topE.x, topE.y); lineTo(botE.x, botE.y); lineTo(botS.x, botS.y); close()
    }
    drawPath(rightWall, wallRightCol)
    drawPath(rightWall, InkOutline, style = Stroke(sw * 0.9f, join = StrokeJoin.Round))

    // Top bevelled timber frame diamond
    val topFrame = Path().apply {
        moveTo(topN.x, topN.y); lineTo(topE.x, topE.y); lineTo(topS.x, topS.y); lineTo(topW.x, topW.y); close()
    }
    drawPath(topFrame, rimLight)
    drawPath(topFrame, InkOutline, style = Stroke(sw, join = StrokeJoin.Round))

    // Rich tilled soil bed interior
    val inN = pt(-inner, -inner, wallH)
    val inE = pt(inner, -inner, wallH)
    val inS = pt(inner, inner, wallH)
    val inW = pt(-inner, inner, wallH)
    val soilBase = when {
        isFertileOrGreenhouse && isWatered -> Color(0xFF3E2212)
        isFertileOrGreenhouse -> Color(0xFF56311B)
        isWatered -> Color(0xFF6A3D21)
        else -> Color(0xFF9E643D)
    }
    val ridgeHi = when {
        isFertileOrGreenhouse && isWatered -> Color(0xFF54301B)
        isFertileOrGreenhouse -> Color(0xFF6F4226)
        isWatered -> Color(0xFF834E2D)
        else -> Color(0xFFB77B50)
    }
    val grooveDark = when {
        isFertileOrGreenhouse -> Color(0xFF2D170B)
        isWatered -> Color(0xFF472713)
        else -> Color(0xFF744425)
    }

    val soilPoly = Path().apply {
        moveTo(inN.x, inN.y); lineTo(inE.x, inE.y); lineTo(inS.x, inS.y); lineTo(inW.x, inW.y); close()
    }
    drawPath(soilPoly, soilBase)

    // 3 sculpted parallel isometric soil furrows (running NW <-> SE along +col)
    for (k in -1..1) {
        val dr = k * 0.21f
        val rA = pt(-inner + 0.05f, dr, wallH + 1.5f * sc)
        val rB = pt(inner - 0.05f, dr, wallH + 1.5f * sc)
        drawLine(ridgeHi, rA, rB, strokeWidth = 8.5f * sc, cap = StrokeCap.Round)
        val gA = pt(-inner + 0.05f, dr + 0.07f, wallH)
        val gB = pt(inner - 0.05f, dr + 0.07f, wallH)
        drawLine(grooveDark, gA, gB, strokeWidth = 2.8f * sc, cap = StrokeCap.Round)
    }
    drawPath(soilPoly, Color(0xFF5B341B), style = Stroke(sw * 0.72f, join = StrokeJoin.Round))

    // 4 cute bevelled wooden corner pegs
    val pegCol = if (isFertileOrGreenhouse) Color(0xFFC98A58) else Color(0xFFE7B67D)
    listOf(topN, topE, topS, topW).forEach { peg ->
        drawCircle(InkOutline, 4.6f * sc, peg)
        drawCircle(pegCol, 3.2f * sc, peg)
    }

    // Subtle rich golden-emerald nutrient flecks on Fertile/Greenhouse soil
    if (isFertileOrGreenhouse) {
        listOf(-0.14f to -0.10f, 0.16f to 0.08f, -0.05f to 0.16f).forEach { (fc, fr) ->
            drawCircle(Color(0x99FDE047), 2.4f * sc, pt(fc, fr, wallH + 1f * sc))
        }
    }
}

/**
 * Calm, inviting uncultivated / locked meadow plot reserved for future 5x5 expansion gameplay:
 * soft sage fallow patch, 4 tiny wooden survey stakes, dashed rope border, and subtle lock medallion.
 */
fun DrawScope.drawCelLockedPlot(
    centerScreen: Offset,
    sc: Float,
    seed: Int
) {
    val colVec = Offset(FarmAssetAtlas.ISO_DX * sc, FarmAssetAtlas.ISO_DY * sc)
    val rowVec = Offset(-FarmAssetAtlas.ISO_DX * sc, FarmAssetAtlas.ISO_DY * sc)
    val sw = (1.9f * sc).coerceAtLeast(1.0f)
    val half = 0.41f

    fun pt(dc: Float, dr: Float, lift: Float = 0f): Offset = Offset(
        centerScreen.x + colVec.x * dc + rowVec.x * dr,
        centerScreen.y + colVec.y * dc + rowVec.y * dr - lift
    )

    val pN = pt(-half, -half)
    val pE = pt(half, -half)
    val pS = pt(half, half)
    val pW = pt(-half, half)

    // Soft muted uncultivated fallow grass diamond
    val fallow = Path().apply {
        moveTo(pN.x, pN.y); lineTo(pE.x, pE.y); lineTo(pS.x, pS.y); lineTo(pW.x, pW.y); close()
    }
    drawPath(fallow, Color(0xFF97C950))
    drawPath(
        fallow,
        Color(0x807A8B45),
        style = Stroke(
            width = (2.2f * sc).coerceAtLeast(1.1f),
            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f * sc, 8f * sc), 0f)
        )
    )

    // Tiny wild grass tuft / pebble detail so uncultivated plots feel natural
    val tuftOff = if (seed % 2 == 0) pt(-0.16f, 0.12f) else pt(0.16f, -0.10f)
    drawOval(Color(0xFF7BB340), Offset(tuftOff.x - 8f * sc, tuftOff.y - 3.5f * sc), Size(16f * sc, 7f * sc))
    if (seed % 3 == 0) {
        val fl = pt(0.15f, 0.14f)
        drawCircle(Color(0xDDFFFBEB), 2.8f * sc, fl)
        drawCircle(Color(0xFFFBBF24), 1.2f * sc, fl)
    }

    // 4 tiny wooden survey corner stakes
    listOf(pN, pE, pS, pW).forEach { stake ->
        val top = Offset(stake.x, stake.y - 10f * sc)
        drawLine(InkOutline, stake, top, strokeWidth = 5.4f * sc, cap = StrokeCap.Round)
        drawLine(Color(0xFFA67449), stake, top, strokeWidth = 3.0f * sc, cap = StrokeCap.Round)
    }

    // Delicate wooden padlock badge in center signaling future unlockable plot
    val c = centerScreen
    drawCircle(Color(0x221E293B), 13.5f * sc, Offset(c.x, c.y + 2f * sc))
    drawCircle(Color(0xCCF5EFE6), 12.5f * sc, c)
    drawCircle(Color(0x998C6D4F), 12.5f * sc, c, style = Stroke(sw * 0.8f))
    // Padlock shackle arc + body
    drawArc(
        color = Color(0xFF7C5C3E),
        startAngle = 180f,
        sweepAngle = 180f,
        useCenter = false,
        topLeft = Offset(c.x - 4.2f * sc, c.y - 7.5f * sc),
        size = Size(8.4f * sc, 7.5f * sc),
        style = Stroke(2.2f * sc, cap = StrokeCap.Round)
    )
    drawRoundRect(
        color = Color(0xFF9C7248),
        topLeft = Offset(c.x - 5.8f * sc, c.y - 3.0f * sc),
        size = Size(11.6f * sc, 8.8f * sc),
        cornerRadius = CornerRadius(2.4f * sc, 2.4f * sc)
    )
    drawCircle(Color(0xFFFFFBEB), 1.4f * sc, Offset(c.x, c.y + 1.2f * sc))
}

/**
 * Hand-drawn cel-shaded burlap Seed Pouch icon (top-left HUD button).
 */
@Composable
fun CelSeedPouchIcon(size: Dp, isOpen: Boolean = false, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val u = this.size.minDimension / 64f
        val sw = (2.4f * u).coerceAtLeast(1.3f)
        val cx = this.size.width * 0.5f
        val cy = this.size.height * 0.54f

        // Soft shadow
        drawOval(Color(0x281E293B), Offset(cx - 20f * u, cy + 16f * u), Size(40f * u, 10f * u))

        // Peeking golden wheat & green sprout when pouch is open
        if (isOpen) {
            drawOval(Color(0xFFFBBF24), Offset(cx - 11f * u, cy - 29f * u), Size(9f * u, 14f * u))
            drawOval(InkOutline, Offset(cx - 11f * u, cy - 29f * u), Size(9f * u, 14f * u), style = Stroke(sw * 0.8f))
            drawOval(LeafBright, Offset(cx + 1f * u, cy - 28f * u), Size(11f * u, 10f * u))
            drawOval(InkOutline, Offset(cx + 1f * u, cy - 28f * u), Size(11f * u, 10f * u), style = Stroke(sw * 0.8f))
        }

        // Flared ruffled burlap sack top
        val neck = Path().apply {
            moveTo(cx - 12f * u, cy - 22f * u)
            lineTo(cx + 12f * u, cy - 22f * u)
            lineTo(cx + 8f * u, cy - 11f * u)
            lineTo(cx - 8f * u, cy - 11f * u)
            close()
        }
        drawPath(neck, Color(0xFFD9A66C))
        drawPath(neck, InkOutline, style = Stroke(sw, join = StrokeJoin.Round))

        // Plump stitched burlap pouch belly
        val belly = Path().apply {
            moveTo(cx - 9f * u, cy - 12f * u)
            cubicTo(cx - 24f * u, cy - 4f * u, cx - 23f * u, cy + 20f * u, cx, cy + 21f * u)
            cubicTo(cx + 23f * u, cy + 20f * u, cx + 24f * u, cy - 4f * u, cx + 9f * u, cy - 12f * u)
            close()
        }
        drawPath(belly, Color(0xFFE7BA82))
        // Warm shaded right crescent
        drawOval(Color(0x359C6234), Offset(cx - 2f * u, cy - 6f * u), Size(18f * u, 24f * u))
        drawPath(belly, InkOutline, style = Stroke(sw, join = StrokeJoin.Round))

        // Green ribbon tie at pouch neck
        drawRoundRect(
            color = Color(0xFF10B981),
            topLeft = Offset(cx - 10f * u, cy - 14f * u),
            size = Size(20f * u, 5.5f * u),
            cornerRadius = CornerRadius(3f * u, 3f * u)
        )
        drawRoundRect(
            color = InkOutline,
            topLeft = Offset(cx - 10f * u, cy - 14f * u),
            size = Size(20f * u, 5.5f * u),
            cornerRadius = CornerRadius(3f * u, 3f * u),
            style = Stroke(sw * 0.8f)
        )

        // Cute cream stitched emblem patch + twin sprout leaves on the sack belly
        drawCircle(Color(0xFFFFFBEB), 9.5f * u, Offset(cx, cy + 5f * u))
        drawCircle(Color(0xFFB57F47), 9.5f * u, Offset(cx, cy + 5f * u), style = Stroke(1.5f * u))
        drawOval(LeafMid, Offset(cx - 6.5f * u, cy + 1f * u), Size(7f * u, 5f * u))
        drawOval(LeafBright, Offset(cx - 0.5f * u, cy + 0.5f * u), Size(7f * u, 5f * u))
        drawLine(LeafDark, Offset(cx, cy + 11f * u), Offset(cx, cy + 4f * u), 2.0f * u, cap = StrokeCap.Round)
    }
}

/**
 * Hand-drawn cel-shaded sky-blue Watering Can icon (right-side draggable tool & drag ghost).
 */
@Composable
fun CelWateringCanIcon(size: Dp, isPouring: Boolean = false, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val u = this.size.minDimension / 64f
        val sw = (2.4f * u).coerceAtLeast(1.3f)
        val cx = this.size.width * 0.52f
        val cy = this.size.height * 0.56f

        // Curved rear/top handle
        drawArc(
            color = InkOutline,
            startAngle = -140f,
            sweepAngle = 215f,
            useCenter = false,
            topLeft = Offset(cx - 4f * u, cy - 23f * u),
            size = Size(24f * u, 26f * u),
            style = Stroke(5.8f * u, cap = StrokeCap.Round)
        )
        drawArc(
            color = Color(0xFF0284C7),
            startAngle = -140f,
            sweepAngle = 215f,
            useCenter = false,
            topLeft = Offset(cx - 4f * u, cy - 23f * u),
            size = Size(24f * u, 26f * u),
            style = Stroke(3.0f * u, cap = StrokeCap.Round)
        )

        // Long angled pouring spout pointing bottom-left (natural for dragging onto plots!)
        val spout = Path().apply {
            moveTo(cx - 10f * u, cy + 4f * u)
            lineTo(cx - 26f * u, cy - (if (isPouring) 2f else 11f) * u)
            lineTo(cx - 23f * u, cy - (if (isPouring) 7f else 16f) * u)
            lineTo(cx - 7f * u, cy - 4f * u)
            close()
        }
        drawPath(spout, Color(0xFF38BDF8))
        drawPath(spout, InkOutline, style = Stroke(sw, join = StrokeJoin.Round))

        // Golden brass sprinkler rose head at spout tip
        val tipX = cx - 26f * u
        val tipY = cy - (if (isPouring) 4f else 13f) * u
        drawOval(Color(0xFFFBBF24), Offset(tipX - 5f * u, tipY - 5f * u), Size(9f * u, 11f * u))
        drawOval(InkOutline, Offset(tipX - 5f * u, tipY - 5f * u), Size(9f * u, 11f * u), style = Stroke(sw * 0.85f))

        // Main sky-blue rounded can body
        drawRoundRect(
            color = Color(0xFF38BDF8),
            topLeft = Offset(cx - 12f * u, cy - 12f * u),
            size = Size(24f * u, 25f * u),
            cornerRadius = CornerRadius(6f * u, 6f * u)
        )
        // Bright highlight stripe
        drawRoundRect(
            color = Color(0xFFBAE6FD),
            topLeft = Offset(cx - 8f * u, cy - 8f * u),
            size = Size(6f * u, 16f * u),
            cornerRadius = CornerRadius(3f * u, 3f * u)
        )
        drawRoundRect(
            color = InkOutline,
            topLeft = Offset(cx - 12f * u, cy - 12f * u),
            size = Size(24f * u, 25f * u),
            cornerRadius = CornerRadius(6f * u, 6f * u),
            style = Stroke(sw)
        )
        // Top brass rim oval
        drawOval(Color(0xFF0284C7), Offset(cx - 11f * u, cy - 15f * u), Size(22f * u, 7f * u))
        drawOval(InkOutline, Offset(cx - 11f * u, cy - 15f * u), Size(22f * u, 7f * u), style = Stroke(sw * 0.85f))

        // Sparkling water droplets when actively pouring!
        if (isPouring) {
            listOf(-30f to 6f, -24f to 13f, -33f to 15f).forEach { (dx, dy) ->
                drawCircle(Color(0xFF38BDF8), 3.2f * u, Offset(cx + dx * u, cy + dy * u))
                drawCircle(Color.White, 1.1f * u, Offset(cx + (dx - 0.8f) * u, cy + (dy - 0.8f) * u))
            }
        }
    }
}

/**
 * Hand-drawn cel-shaded curved Harvest Sickle icon (right-side draggable tool & drag ghost).
 */
@Composable
fun CelSickleIcon(size: Dp, isSwinging: Boolean = false, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val u = this.size.minDimension / 64f
        val sw = (2.4f * u).coerceAtLeast(1.3f)
        val cx = this.size.width * 0.50f
        val cy = this.size.height * 0.50f

        // Golden harvest motion swoosh when actively dragging to harvest!
        if (isSwinging) {
            drawArc(
                color = Color(0x88FBBF24),
                startAngle = 150f,
                sweepAngle = 135f,
                useCenter = false,
                topLeft = Offset(cx - 28f * u, cy - 26f * u),
                size = Size(54f * u, 50f * u),
                style = Stroke(5.5f * u, cap = StrokeCap.Round)
            )
        }

        // Gleaming curved crescent blade
        val blade = Path().apply {
            moveTo(cx + 8f * u, cy + 2f * u)
            cubicTo(cx + 22f * u, cy - 18f * u, cx - 8f * u, cy - 28f * u, cx - 22f * u, cy - 6f * u)
            cubicTo(cx - 12f * u, cy - 16f * u, cx + 8f * u, cy - 12f * u, cx + 1f * u, cy + 4f * u)
            close()
        }
        drawPath(blade, Color(0xFFE2E8F0))
        // Bright silver-gold cutting bevel highlight
        val edge = Path().apply {
            moveTo(cx + 5f * u, cy - 2f * u)
            cubicTo(cx + 14f * u, cy - 15f * u, cx - 6f * u, cy - 22f * u, cx - 18f * u, cy - 8f * u)
        }
        drawPath(edge, Color.White, style = Stroke(2.2f * u, cap = StrokeCap.Round))
        drawPath(blade, InkOutline, style = Stroke(sw, join = StrokeJoin.Round))

        // Brass collar ferrule
        drawCircle(Color(0xFFF59E0B), 4.6f * u, Offset(cx + 4f * u, cy + 4f * u))
        drawCircle(InkOutline, 4.6f * u, Offset(cx + 4f * u, cy + 4f * u), style = Stroke(sw * 0.8f))

        // Warm wooden ergonomic handle extending down-right
        val handle = Path().apply {
            moveTo(cx + 1f * u, cy + 7f * u)
            lineTo(cx + 8f * u, cy + 3f * u)
            lineTo(cx + 20f * u, cy + 19f * u)
            lineTo(cx + 12f * u, cy + 23f * u)
            close()
        }
        drawPath(handle, Color(0xFFA66232))
        drawPath(handle, InkOutline, style = Stroke(sw, join = StrokeJoin.Round))
    }
}
