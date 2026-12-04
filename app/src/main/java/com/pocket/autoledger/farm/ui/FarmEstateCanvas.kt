package com.pocket.autoledger.farm.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.pocket.autoledger.farm.engine.PlotGrowthState
import com.pocket.autoledger.farm.model.ContractStatus
import com.pocket.autoledger.farm.model.FarmBuildingType
import com.pocket.autoledger.farm.model.FarmCatalog
import com.pocket.autoledger.farm.model.FarmWeather
import com.pocket.autoledger.farm.model.PlotSoilType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class EstateCameraState(
    val panX: Float = 0f,
    val panY: Float = 0f,
    val zoom: Float = 1.0f
)

private data class BuildingAnchor(
    val type: FarmBuildingType,
    val gridCol: Float,
    val gridRow: Float,
    val hitRadiusPx: Float = 96f
)

// Balanced, airy countryside layout across 26x26 core (central 3x3 field at cols 11..13, rows 11..13).
// Every building sits cleanly below the top HUD and well-spaced on initial load, with generous room to pan!
private val ESTATE_BUILDINGS = listOf(
    BuildingAnchor(FarmBuildingType.FARMHOUSE, gridCol = 8.4f, gridRow = 10.0f, hitRadiusPx = 102f),
    BuildingAnchor(FarmBuildingType.WISH_TREE, gridCol = 14.2f, gridRow = 7.6f, hitRadiusPx = 92f),
    BuildingAnchor(FarmBuildingType.BARN, gridCol = 16.6f, gridRow = 12.2f, hitRadiusPx = 102f),
    BuildingAnchor(FarmBuildingType.MARKET, gridCol = 11.4f, gridRow = 18.6f, hitRadiusPx = 92f),
    BuildingAnchor(FarmBuildingType.WEED_WELL, gridCol = 16.8f, gridRow = 18.2f, hitRadiusPx = 86f)
)

// Perimeter orchard trees framing the lush countryside
private val DECOR_TREES = listOf(
    Triple(4.8f, 9.2f, 288 to 2176),
    Triple(18.6f, 7.6f, 288 to 2176),
    Triple(6.4f, 14.2f, 288 to 0),
    Triple(20.2f, 14.6f, 768 to 2048),
    Triple(7.8f, 20.6f, 288 to 0),
    Triple(19.8f, 20.4f, 288 to 2176),
    Triple(10.6f, 5.2f, 288 to 512),
    Triple(14.0f, 22.6f, 288 to 0)
)

/**
 * Full-bleed spacious 2.5D Isometric Estate Canvas.
 * Uses pure 3-point affine parallelogram projection (Matrix.setPolyToPoly with pointCount=3)
 * for all 2.5D walls, pitched thatched roofs, canopies, well masonry, and bridge planks —
 * guaranteeing mathematically exact isometric perspective with zero projective distortion.
 */
@Composable
fun FarmEstateCanvas(
    state: FarmUiState,
    atlas: FarmAssetAtlas,
    camera: EstateCameraState,
    onCameraChange: (EstateCameraState) -> Unit,
    onPlotTapped: (PlotGrowthState) -> Unit,
    onBuildingTapped: (FarmBuildingType) -> Unit,
    isNightMode: Boolean,
    modifier: Modifier = Modifier
) {
    val groundKey = remember(state.plots) {
        state.plots.joinToString("|") { "${it.plot.plotIndex}:${it.plot.soilType}:${it.isWateredRecently}" }
    }
    val groundBitmap = remember(groundKey) { atlas.buildGroundBitmap(state.plots) }
    val meadowPaint = remember(atlas) {
        Paint().apply {
            isFilterBitmap = false
            isAntiAlias = false
            shader = BitmapShader(atlas.buildSeamlessMeadowTile(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }
    val streamPaint = remember(atlas) {
        val streamTop = (FarmAssetAtlas.STREAM_ROW * FarmAssetAtlas.CELL_PX) - FarmAssetAtlas.MAP_PX * 0.5f
        val shader = BitmapShader(atlas.buildSeamlessStreamStrip(), Shader.TileMode.REPEAT, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setTranslate(0f, streamTop) })
        }
        Paint().apply {
            isFilterBitmap = false
            isAntiAlias = false
            this.shader = shader
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "estateAnim")
    val animPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )
    val rainPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rain"
    )

    var canvasSize by remember { mutableStateOf(Size.Zero) }
    val currentCamera = remember { mutableStateOf(camera) }
    currentCamera.value = camera
    val currentPlots = remember { mutableStateOf(state.plots) }
    currentPlots.value = state.plots

    val isoSquash = 0.54f
    val cos45 = (sqrt(2.0) / 2.0).toFloat()

    // Generous 2x enlarged visual scale tuned for crisp framing on tall phones
    fun baseIsoScale(size: Size): Float {
        if (size.width <= 0f) return 1.8f
        return (size.width / 260f).coerceIn(1.45f, 3.35f)
    }

    fun mapToScreen(mx: Float, my: Float, size: Size, cam: EstateCameraState): Offset {
        val scale = baseIsoScale(size) * cam.zoom
        val cx = size.width * 0.50f + cam.panX
        val cy = size.height * 0.53f + cam.panY
        val centerMap = FarmAssetAtlas.MAP_PX * 0.5f
        val lx = (mx - centerMap) * scale
        val ly = (my - centerMap) * scale
        val rx = (lx - ly) * cos45
        val ry = (lx + ly) * cos45 * isoSquash
        return Offset(cx + rx, cy + ry)
    }

    fun screenToMap(tap: Offset, size: Size, cam: EstateCameraState): Offset {
        val scale = baseIsoScale(size) * cam.zoom
        val cx = size.width * 0.50f + cam.panX
        val cy = size.height * 0.53f + cam.panY
        val rx = tap.x - cx
        val ry = (tap.y - cy) / isoSquash
        val lx = (rx + ry) * cos45 / scale
        val ly = (ry - rx) * cos45 / scale
        val centerMap = FarmAssetAtlas.MAP_PX * 0.5f
        return Offset(lx + centerMap, ly + centerMap)
    }

    val labelTextPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 30f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val cur = currentCamera.value
                    val nextZoom = (cur.zoom * zoom).coerceIn(0.60f, 1.65f)
                    val maxPanX = (canvasSize.width * 0.95f * nextZoom).coerceAtLeast(320f)
                    val maxPanY = (canvasSize.height * 0.55f * nextZoom).coerceAtLeast(280f)
                    onCameraChange(
                        EstateCameraState(
                            panX = (cur.panX + pan.x).coerceIn(-maxPanX, maxPanX),
                            panY = (cur.panY + pan.y).coerceIn(-maxPanY, maxPanY),
                            zoom = nextZoom
                        )
                    )
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { tapOffset ->
                    val sz = canvasSize
                    if (sz.width <= 0f) return@detectTapGestures
                    val cam = currentCamera.value
                    val zoomScale = cam.zoom

                    val localMap = screenToMap(tapOffset, sz, cam)
                    val gc = (localMap.x / FarmAssetAtlas.CELL_PX).toInt()
                    val gr = (localMap.y / FarmAssetAtlas.CELL_PX).toInt()
                    val startC = FarmAssetAtlas.FARM_START_COL
                    val startR = FarmAssetAtlas.FARM_START_ROW
                    if (gc in startC..(startC + 2) && gr in startR..(startR + 2)) {
                        val plotIdx = (gr - startR) * 3 + (gc - startC)
                        val match = currentPlots.value.firstOrNull { it.plot.plotIndex == plotIdx }
                        if (match != null) {
                            onPlotTapped(match)
                            return@detectTapGestures
                        }
                    }

                    var bestBuilding: FarmBuildingType? = null
                    var bestDist = Float.MAX_VALUE
                    val widthFactor = (sz.width / 400f).coerceIn(0.9f, 2.8f)
                    ESTATE_BUILDINGS.forEach { anchor ->
                        val screenPos = mapToScreen(
                            anchor.gridCol * FarmAssetAtlas.CELL_PX,
                            anchor.gridRow * FarmAssetAtlas.CELL_PX,
                            sz,
                            cam
                        )
                        val visualCenter = Offset(screenPos.x, screenPos.y - 38f * zoomScale * (widthFactor * 0.52f))
                        val dist = hypot(tapOffset.x - visualCenter.x, tapOffset.y - visualCenter.y)
                        val hitR = anchor.hitRadiusPx * zoomScale * (widthFactor * 0.56f)
                        if (dist <= hitR && dist < bestDist) {
                            bestDist = dist
                            bestBuilding = anchor.type
                        }
                    }
                    if (bestBuilding != null) {
                        onBuildingTapped(bestBuilding!!)
                    }
                }
            }
    ) {
        canvasSize = size
        val cam = camera
        val scale = baseIsoScale(size) * cam.zoom
        val cx = size.width * 0.50f + cam.panX
        val cy = size.height * 0.53f + cam.panY
        val toScreen: (Float, Float) -> Offset = { col, row -> mapToScreen(col * 32f, row * 32f, size, cam) }

        // 1. Meadow Fallback
        drawRect(color = if (isNightMode) Color(0xFF1E3A2A) else Color(0xFF5D9647))

        // 2. Infinite Full-Bleed Seamless 2.5D Meadow + Stream + 26x26 Estate Ground
        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            nc.save()
            nc.translate(cx, cy)
            nc.scale(1f, isoSquash)
            nc.rotate(45f)
            nc.scale(scale, scale)
            nc.drawRect(-2200f, -2200f, 2200f, 2200f, meadowPaint)
            val half = FarmAssetAtlas.MAP_PX * 0.5f
            val streamY0 = FarmAssetAtlas.STREAM_ROW * FarmAssetAtlas.CELL_PX - half
            nc.drawRect(-2200f, streamY0, 2200f, streamY0 + FarmAssetAtlas.CELL_PX, streamPaint)
            nc.translate(-half, -half)
            drawImage(
                image = groundBitmap,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(groundBitmap.width, groundBitmap.height),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(groundBitmap.width, groundBitmap.height),
                filterQuality = FilterQuality.None
            )
            nc.restore()
        }

        drawStreamShimmer(animPhase, size, cam, ::mapToScreen)

        // 3. True 2.5D Isometric Wooden Bridge flush with cobblestone road at col 12.5, row 16.5
        drawIsometricBridge(atlas, 12.5f, FarmAssetAtlas.STREAM_ROW + 0.5f, scale, toScreen)

        // 4. Depth-sorted True 2.5D Isometric Buildings, Orchard Trees, 9 Farm Crops & Props
        val drawList = mutableListOf<Pair<Float, () -> Unit>>()

        DECOR_TREES.forEach { (tc, tr, spriteXY) ->
            drawList += (tc + tr) to {
                val pos = toScreen(tc, tr)
                drawGroundShadow(pos, 26f * scale, 10f * scale)
                val dw = (96f * scale * 0.78f).roundToInt()
                val dh = (128f * scale * 0.78f).roundToInt()
                drawImage(
                    image = atlas.trees,
                    srcOffset = IntOffset(spriteXY.first, spriteXY.second),
                    srcSize = IntSize(96, 128),
                    dstOffset = IntOffset((pos.x - dw / 2f).roundToInt(), (pos.y - dh + 14f * scale).roundToInt()),
                    dstSize = IntSize(dw, dh),
                    filterQuality = FilterQuality.None
                )
            }
        }

        // True 2.5D Isometric Farmhouse Cottage (col 8.4, row 10.0)
        drawList += (8.4f + 10.0f) to {
            val labelAnchor = drawIso25DFarmhouse(atlas, 8.4f, 10.0f, scale, isNightMode, toScreen)
            drawBuildingLabel(
                text = "农舍小屋",
                pos = labelAnchor,
                highlightDot = state.canSettleYesterday || state.canClaimZeroSpendToday,
                paint = labelTextPaint,
                density = density
            )
        }

        // Hero Wish Fruit Tree on North-East Stone Plaza (col 14.2, row 7.6)
        drawList += (14.2f + 7.6f) to {
            val pos = toScreen(14.2f, 7.6f)
            val treeRect = FarmCatalog.wishTreeRects[state.wishTreeStage.coerceIn(0, 4)]
            drawGroundShadow(pos, 32f * scale, 12f * scale)
            val dw = (96f * scale * 1.00f).roundToInt()
            val dh = (128f * scale * 1.00f).roundToInt()
            drawImage(
                image = atlas.trees,
                srcOffset = IntOffset(treeRect.x, treeRect.y),
                srcSize = IntSize(treeRect.w, treeRect.h),
                dstOffset = IntOffset((pos.x - dw / 2f).roundToInt(), (pos.y - dh + 14f * scale).roundToInt()),
                dstSize = IntSize(dw, dh),
                filterQuality = FilterQuality.None
            )
            drawBuildingLabel(
                text = "心愿果树",
                pos = Offset(pos.x, pos.y - dh + 4f * scale),
                highlightDot = false,
                paint = labelTextPaint,
                density = density
            )
        }

        // True 2.5D Isometric Wooden Barn (col 16.6, row 12.2)
        drawList += (16.6f + 12.2f) to {
            val labelAnchor = drawIso25DBarn(atlas, 16.6f, 12.2f, scale, isNightMode, toScreen)
            val badge = if (state.inventoryItemCount > 0) "丰收粮仓 (${state.inventoryItemCount})" else "丰收粮仓"
            drawBuildingLabel(
                text = badge,
                pos = labelAnchor,
                highlightDot = state.inventoryItemCount > 0,
                paint = labelTextPaint,
                density = density
            )
        }

        // Central 3x3 Enlarged Farm Crops (cols 11..13, rows 11..13)
        state.plots.forEach { ps ->
            val idx = ps.plot.plotIndex
            val gc = FarmAssetAtlas.FARM_START_COL + (idx % 3)
            val gr = FarmAssetAtlas.FARM_START_ROW + (idx / 3)
            drawList += (gc + gr + 0.5f) to {
                val pos = toScreen(gc + 0.5f, gr + 0.5f)
                drawPlotCropAndDome(atlas, ps, pos, scale, animPhase, isNightMode)
            }
        }

        // True 2.5D Isometric Seed Market Stall (col 11.4, row 18.6)
        drawList += (11.4f + 18.6f) to {
            val labelAnchor = drawIso25DMarketStall(atlas, 11.4f, 18.6f, scale, toScreen)
            drawBuildingLabel(
                text = "种子集市",
                pos = labelAnchor,
                highlightDot = state.emptyPlotIndex != null,
                paint = labelTextPaint,
                density = density
            )
        }

        // True 2.5D Isometric Stream-side Wishing Well (col 16.8, row 18.2)
        drawList += (16.8f + 18.2f) to {
            val labelAnchor = drawIso25DWishingWell(atlas, 16.8f, 18.2f, scale, animPhase, toScreen)
            drawBuildingLabel(
                text = "溪畔许愿井",
                pos = labelAnchor,
                highlightDot = false,
                paint = labelTextPaint,
                density = density
            )
        }

        drawList.sortBy { it.first }
        drawList.forEach { it.second.invoke() }

        // 5. Full-Screen Atmospheric Lighting Overlay
        if (isNightMode) {
            drawRect(color = Color(0x6E0B152C))
            drawFireflies(animPhase)
        } else if (state.weather == FarmWeather.RAINY) {
            drawRect(color = Color(0x281E3A5F))
            drawRainOverlay(rainPhase)
        } else {
            drawSunbeamOverlay()
            if (state.weather == FarmWeather.RAINBOW) {
                drawRainbowArc()
            }
        }
    }
}

// =============================================================================
// Pure 3-Point Affine Parallelogram Renderer (Zero Projective Blowup!)
// =============================================================================

/**
 * Maps a rectangular bitmap onto an EXACT parallelogram defined by (tl, tr, bl),
 * where br = tr + bl - tl. Uses 3-point affine setPolyToPoly which can never
 * produce projective horizon singularities in Skia hardware Canvas.
 */
private fun drawAffineParallelogram(
    nc: android.graphics.Canvas,
    bmp: Bitmap,
    tl: Offset,
    tr: Offset,
    bl: Offset,
    shadeArgb: Int = 0
) {
    val w = bmp.width.toFloat()
    val h = bmp.height.toFloat()
    val src = floatArrayOf(0f, 0f, w, 0f, 0f, h)
    val dst = floatArrayOf(tl.x, tl.y, tr.x, tr.y, bl.x, bl.y)
    val mat = Matrix()
    if (!mat.setPolyToPoly(src, 0, dst, 0, 3)) return
    val paint = Paint().apply {
        isFilterBitmap = false
        isAntiAlias = true
    }
    nc.drawBitmap(bmp, mat, paint)
    if (shadeArgb != 0) {
        val br = Offset(tr.x + bl.x - tl.x, tr.y + bl.y - tl.y)
        val path = android.graphics.Path().apply {
            moveTo(tl.x, tl.y)
            lineTo(tr.x, tr.y)
            lineTo(br.x, br.y)
            lineTo(bl.x, bl.y)
            close()
        }
        nc.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = shadeArgb })
    }
}

private fun lerpOffset(a: Offset, b: Offset, t: Float): Offset =
    Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)

private fun DrawScope.drawIsoQuad(
    tl: Offset,
    tr: Offset,
    br: Offset,
    bl: Offset,
    color: Color,
    strokeColor: Color? = null,
    strokeWidth: Float = 1.5f
) {
    val path = Path().apply {
        moveTo(tl.x, tl.y)
        lineTo(tr.x, tr.y)
        lineTo(br.x, br.y)
        lineTo(bl.x, bl.y)
        close()
    }
    drawPath(path, color = color)
    if (strokeColor != null) {
        drawPath(path, color = strokeColor, style = Stroke(width = strokeWidth))
    }
}

/**
 * True 2.5D Isometric Farmhouse Cottage (all walls & roof slopes are exact 3-point affine parallelograms).
 */
private fun DrawScope.drawIso25DFarmhouse(
    atlas: FarmAssetAtlas,
    gc: Float,
    gr: Float,
    scale: Float,
    isNightMode: Boolean,
    toScreen: (Float, Float) -> Offset
): Offset {
    val hw = 1.10f
    val hd = 0.88f
    val wallH = 32f * scale
    val roofH = 24f * scale

    val gBack = toScreen(gc - hw, gr - hd)
    val gRight = toScreen(gc + hw, gr - hd)
    val gFront = toScreen(gc + hw, gr + hd)
    val gLeft = toScreen(gc - hw, gr + hd)

    val tBack = Offset(gBack.x, gBack.y - wallH)
    val tRight = Offset(gRight.x, gRight.y - wallH)
    val tFront = Offset(gFront.x, gFront.y - wallH)
    val tLeft = Offset(gLeft.x, gLeft.y - wallH)

    val shOffset = Offset(12f * scale, 5f * scale)
    drawIsoQuad(gBack + shOffset, gRight + shOffset, gFront + shOffset, gLeft + shOffset, Color(0x360F172A))

    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        drawAffineParallelogram(nc, atlas.cottageWallTex, tLeft, tFront, gLeft, shadeArgb = 0x0AFFF8E7)
        drawAffineParallelogram(nc, atlas.cottageWallTex, tFront, tRight, gFront, shadeArgb = 0x3C1A1008)
    }

    // Isometric wooden door on Left-Front wall
    val dL0 = lerpOffset(gLeft, gFront, 0.36f)
    val dR0 = lerpOffset(gLeft, gFront, 0.60f)
    val dL1 = Offset(dL0.x, dL0.y - wallH * 0.62f)
    val dR1 = Offset(dR0.x, dR0.y - wallH * 0.62f)
    drawIsoQuad(dL1, dR1, dR0, dL0, Color(0xFF6B3E26), Color(0xFF3E2212), 1.4f * scale)
    drawCircle(Color(0xFFFDE68A), 1.6f * scale, lerpOffset(dL0, dR1, 0.72f))

    val winGlow = if (isNightMode) Color(0xFFFDE047) else Color(0xFFBAE6FD)
    val lw0 = lerpOffset(gLeft, gFront, 0.70f)
    val lw1 = lerpOffset(gLeft, gFront, 0.88f)
    drawIsoQuad(
        Offset(lw0.x, lw0.y - wallH * 0.70f),
        Offset(lw1.x, lw1.y - wallH * 0.70f),
        Offset(lw1.x, lw1.y - wallH * 0.34f),
        Offset(lw0.x, lw0.y - wallH * 0.34f),
        winGlow,
        Color(0xFF4A2B16),
        1.6f * scale
    )
    val rw0 = lerpOffset(gFront, gRight, 0.34f)
    val rw1 = lerpOffset(gFront, gRight, 0.66f)
    val rwCenter = Offset((rw0.x + rw1.x) * 0.5f, (rw0.y + rw1.y) * 0.5f - wallH * 0.52f)
    drawIsoQuad(
        Offset(rw0.x, rw0.y - wallH * 0.70f),
        Offset(rw1.x, rw1.y - wallH * 0.70f),
        Offset(rw1.x, rw1.y - wallH * 0.34f),
        Offset(rw0.x, rw0.y - wallH * 0.34f),
        winGlow,
        Color(0xFF3A2010),
        1.6f * scale
    )
    if (isNightMode) {
        drawCircle(
            brush = Brush.radialGradient(listOf(Color(0x66FDE047), Color.Transparent), center = rwCenter, radius = 24f * scale),
            radius = 24f * scale,
            center = rwCenter
        )
    }

    // Exact parallelogram roof eaves & ridge (ridgeL -> ridgeR == eaveLeft -> eaveFront == eaveBack -> eaveRight!)
    val over = 0.16f
    val eaveBack = toScreen(gc - hw - over, gr - hd - over).let { Offset(it.x, it.y - wallH + 3f * scale) }
    val eaveRight = toScreen(gc + hw + over, gr - hd - over).let { Offset(it.x, it.y - wallH + 3f * scale) }
    val eaveFront = toScreen(gc + hw + over, gr + hd + over).let { Offset(it.x, it.y - wallH + 3f * scale) }
    val eaveLeft = toScreen(gc - hw - over, gr + hd + over).let { Offset(it.x, it.y - wallH + 3f * scale) }
    val ridgeL = Offset((eaveBack.x + eaveLeft.x) * 0.5f, (eaveBack.y + eaveLeft.y) * 0.5f - roofH)
    val ridgeR = Offset((eaveRight.x + eaveFront.x) * 0.5f, (eaveRight.y + eaveFront.y) * 0.5f - roofH)

    // Right-Front plaster gable triangle
    val gablePeak = Offset((tRight.x + tFront.x) * 0.5f, (tRight.y + tFront.y) * 0.5f - roofH)
    val gablePath = Path().apply {
        moveTo(gablePeak.x, gablePeak.y)
        lineTo(tRight.x, tRight.y)
        lineTo(tFront.x, tFront.y)
        close()
    }
    drawPath(gablePath, color = Color(0xFFD9C7AE))
    drawPath(gablePath, color = Color(0xFF5C3A21), style = Stroke(width = 1.5f * scale))

    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        // Upper back slope (exact parallelogram: tl=ridgeL, tr=ridgeR, bl=eaveBack)
        drawAffineParallelogram(nc, atlas.goldenRoofTex, ridgeL, ridgeR, eaveBack, shadeArgb = 0x2620140A)
        // Main front sunlit thatched slope (exact parallelogram: tl=ridgeL, tr=ridgeR, bl=eaveLeft)
        drawAffineParallelogram(nc, atlas.goldenRoofTex, ridgeL, ridgeR, eaveLeft, shadeArgb = 0x08FFF4D4)
    }

    drawLine(Color(0xFF8C5A2B), ridgeL, ridgeR, strokeWidth = 2.4f * scale, cap = StrokeCap.Round)
    drawLine(Color(0xFF6B4220), ridgeR, eaveFront, strokeWidth = 2.2f * scale, cap = StrokeCap.Round)
    drawLine(Color(0xFF523015), ridgeR, eaveRight, strokeWidth = 2.0f * scale, cap = StrokeCap.Round)

    // Brick chimney
    val chBase = lerpOffset(ridgeL, ridgeR, 0.34f)
    val chW = 5.5f * scale
    val chH = 11f * scale
    drawIsoQuad(
        Offset(chBase.x - chW, chBase.y - chH),
        Offset(chBase.x, chBase.y - chH + 2.8f * scale),
        Offset(chBase.x, chBase.y + 2.8f * scale),
        Offset(chBase.x - chW, chBase.y),
        Color(0xFFB45309), Color(0xFF7C2D12), 1f * scale
    )
    drawIsoQuad(
        Offset(chBase.x, chBase.y - chH + 2.8f * scale),
        Offset(chBase.x + chW, chBase.y - chH),
        Offset(chBase.x + chW, chBase.y),
        Offset(chBase.x, chBase.y + 2.8f * scale),
        Color(0xFF92400E), Color(0xFF5C210C), 1f * scale
    )

    return Offset((ridgeL.x + ridgeR.x) * 0.5f, minOf(ridgeL.y, ridgeR.y) - 16f * scale)
}

/**
 * True 2.5D Isometric Wooden Barn (exact 3-point affine parallelograms).
 */
private fun DrawScope.drawIso25DBarn(
    atlas: FarmAssetAtlas,
    gc: Float,
    gr: Float,
    scale: Float,
    isNightMode: Boolean,
    toScreen: (Float, Float) -> Offset
): Offset {
    val hw = 1.00f
    val hd = 1.12f
    val wallH = 34f * scale
    val roofH = 26f * scale

    val gBack = toScreen(gc - hw, gr - hd)
    val gRight = toScreen(gc + hw, gr - hd)
    val gFront = toScreen(gc + hw, gr + hd)
    val gLeft = toScreen(gc - hw, gr + hd)

    val tBack = Offset(gBack.x, gBack.y - wallH)
    val tRight = Offset(gRight.x, gRight.y - wallH)
    val tFront = Offset(gFront.x, gFront.y - wallH)
    val tLeft = Offset(gLeft.x, gLeft.y - wallH)

    val shOffset = Offset(12f * scale, 5f * scale)
    drawIsoQuad(gBack + shOffset, gRight + shOffset, gFront + shOffset, gLeft + shOffset, Color(0x360F172A))

    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        drawAffineParallelogram(nc, atlas.barnWallTex, tLeft, tFront, gLeft, shadeArgb = 0x10FFF0D8)
        drawAffineParallelogram(nc, atlas.barnWallTex, tFront, tRight, gFront, shadeArgb = 0x42180C06)
    }

    // Wide isometric double barn door on Left-Front wall
    val dL0 = lerpOffset(gLeft, gFront, 0.25f)
    val dR0 = lerpOffset(gLeft, gFront, 0.75f)
    val dL1 = Offset(dL0.x, dL0.y - wallH * 0.72f)
    val dR1 = Offset(dR0.x, dR0.y - wallH * 0.72f)
    drawIsoQuad(dL1, dR1, dR0, dL0, Color(0xFF7C2D12), Color(0xFF451A03), 1.6f * scale)
    drawLine(Color(0xFFB45309), dL1, dR0, strokeWidth = 1.5f * scale)
    drawLine(Color(0xFFB45309), dR1, dL0, strokeWidth = 1.5f * scale)

    val over = 0.15f
    val eaveBack = toScreen(gc - hw - over, gr - hd - over).let { Offset(it.x, it.y - wallH + 3f * scale) }
    val eaveRight = toScreen(gc + hw + over, gr - hd - over).let { Offset(it.x, it.y - wallH + 3f * scale) }
    val eaveFront = toScreen(gc + hw + over, gr + hd + over).let { Offset(it.x, it.y - wallH + 3f * scale) }
    val eaveLeft = toScreen(gc - hw - over, gr + hd + over).let { Offset(it.x, it.y - wallH + 3f * scale) }
    val peakBack = Offset((eaveBack.x + eaveRight.x) * 0.5f, (eaveBack.y + eaveRight.y) * 0.5f - roofH)
    val peakFront = Offset((eaveLeft.x + eaveFront.x) * 0.5f, (eaveLeft.y + eaveFront.y) * 0.5f - roofH)

    val gablePeak = Offset((tLeft.x + tFront.x) * 0.5f, (tLeft.y + tFront.y) * 0.5f - roofH)
    val gable = Path().apply {
        moveTo(gablePeak.x, gablePeak.y)
        lineTo(tLeft.x, tLeft.y)
        lineTo(tFront.x, tFront.y)
        close()
    }
    drawPath(gable, color = Color(0xFFC89B6E))
    drawPath(gable, color = Color(0xFF5C3A21), style = Stroke(width = 1.5f * scale))
    val loftC = Offset(gablePeak.x, gablePeak.y + roofH * 0.52f)
    drawCircle(if (isNightMode) Color(0xFFFDE047) else Color(0xFF3E2212), 4.2f * scale, loftC)

    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        // Exact parallelograms: (tl=peakBack, tr=peakFront, bl=eaveBack) and (tl=peakBack, tr=peakFront, bl=eaveRight)
        drawAffineParallelogram(nc, atlas.brownRoofTex, peakBack, peakFront, eaveBack, shadeArgb = 0x10FFF0D8)
        drawAffineParallelogram(nc, atlas.brownRoofTex, peakBack, peakFront, eaveRight, shadeArgb = 0x36120804)
    }

    drawLine(Color(0xFF5C3A21), peakBack, peakFront, strokeWidth = 2.4f * scale, cap = StrokeCap.Round)
    drawLine(Color(0xFF6B4220), peakFront, eaveLeft, strokeWidth = 2.1f * scale, cap = StrokeCap.Round)
    drawLine(Color(0xFF4A2B14), peakFront, eaveFront, strokeWidth = 2.1f * scale, cap = StrokeCap.Round)

    val sackPos = toScreen(gc - hw - 0.25f, gr + hd + 0.22f)
    val sackSz = (36f * scale).roundToInt()
    drawImage(
        image = atlas.props,
        srcOffset = IntOffset(96, 64),
        srcSize = IntSize(64, 64),
        dstOffset = IntOffset((sackPos.x - sackSz / 2f).roundToInt(), (sackPos.y - sackSz * 0.72f).roundToInt()),
        dstSize = IntSize(sackSz, sackSz),
        filterQuality = FilterQuality.None
    )

    return Offset((peakBack.x + peakFront.x) * 0.5f, minOf(peakBack.y, peakFront.y) - 16f * scale)
}

/**
 * True 2.5D Isometric Seed Market Stall.
 */
private fun DrawScope.drawIso25DMarketStall(
    atlas: FarmAssetAtlas,
    gc: Float,
    gr: Float,
    scale: Float,
    toScreen: (Float, Float) -> Offset
): Offset {
    val hw = 1.00f
    val hd = 0.62f
    val counterH = 13f * scale
    val postH = 36f * scale

    val gBack = toScreen(gc - hw, gr - hd)
    val gRight = toScreen(gc + hw, gr - hd)
    val gFront = toScreen(gc + hw, gr + hd)
    val gLeft = toScreen(gc - hw, gr + hd)

    drawIsoQuad(
        gBack + Offset(8f * scale, 4f * scale),
        gRight + Offset(8f * scale, 4f * scale),
        gFront + Offset(8f * scale, 4f * scale),
        gLeft + Offset(8f * scale, 4f * scale),
        Color(0x300F172A)
    )

    drawLine(Color(0xFF6B3E26), gBack, Offset(gBack.x, gBack.y - postH), strokeWidth = 2.8f * scale)
    drawLine(Color(0xFF6B3E26), gRight, Offset(gRight.x, gRight.y - postH), strokeWidth = 2.8f * scale)

    val cBack = Offset(gBack.x, gBack.y - counterH)
    val cRight = Offset(gRight.x, gRight.y - counterH)
    val cFront = Offset(gFront.x, gFront.y - counterH)
    val cLeft = Offset(gLeft.x, gLeft.y - counterH)
    drawIsoQuad(cBack, cRight, cFront, cLeft, Color(0xFFE6C296), Color(0xFF8B5A2B), 1.2f * scale)
    drawIsoQuad(cLeft, cFront, gFront, gLeft, Color(0xFFC89660), Color(0xFF6B3E26), 1.3f * scale)
    drawIsoQuad(cFront, cRight, gRight, gFront, Color(0xFFA67442), Color(0xFF523015), 1.3f * scale)

    listOf(0.28f to 256, 0.52f to 288, 0.76f to 352).forEach { (t, sx) ->
        val p = lerpOffset(cLeft, cFront, t)
        val sz = (17f * scale).roundToInt()
        drawImage(
            image = atlas.props,
            srcOffset = IntOffset(sx, 288),
            srcSize = IntSize(32, 32),
            dstOffset = IntOffset((p.x - sz / 2f).roundToInt(), (p.y - sz * 0.75f).roundToInt()),
            dstSize = IntSize(sz, sz),
            filterQuality = FilterQuality.None
        )
    }

    drawLine(Color(0xFF7C4A2B), gLeft, Offset(gLeft.x, gLeft.y - postH * 0.84f), strokeWidth = 2.8f * scale)
    drawLine(Color(0xFF5C341C), gFront, Offset(gFront.x, gFront.y - postH * 0.84f), strokeWidth = 2.8f * scale)

    val aBack = toScreen(gc - hw - 0.14f, gr - hd - 0.14f).let { Offset(it.x, it.y - postH) }
    val aRight = toScreen(gc + hw + 0.14f, gr - hd - 0.14f).let { Offset(it.x, it.y - postH) }
    val aFront = toScreen(gc + hw + 0.14f, gr + hd + 0.16f).let { Offset(it.x, it.y - postH * 0.78f) }
    val aLeft = toScreen(gc - hw - 0.14f, gr + hd + 0.16f).let { Offset(it.x, it.y - postH * 0.78f) }

    val stripes = 6
    for (i in 0 until stripes) {
        val t0 = i.toFloat() / stripes
        val t1 = (i + 1).toFloat() / stripes
        val stripeColor = if (i % 2 == 0) Color(0xFF10B981) else Color(0xFFFFFBEB)
        val valColor = if (i % 2 == 0) Color(0xFF047857) else Color(0xFFE2E8F0)
        val sTL = lerpOffset(aBack, aRight, t0)
        val sTR = lerpOffset(aBack, aRight, t1)
        val sBR = lerpOffset(aLeft, aFront, t1)
        val sBL = lerpOffset(aLeft, aFront, t0)
        drawIsoQuad(sTL, sTR, sBR, sBL, stripeColor)
        val drop = 5f * scale
        drawIsoQuad(sBL, sBR, Offset(sBR.x, sBR.y + drop), Offset(sBL.x, sBL.y + drop), valColor)
    }
    drawIsoQuad(aBack, aRight, aFront, aLeft, Color.Transparent, Color(0xFF065F46), 1.3f * scale)

    return Offset((aBack.x + aRight.x) * 0.5f, minOf(aBack.y, aRight.y) - 16f * scale)
}

/**
 * True 2.5D Isometric Wishing Well (strictly 3-point affine parallelograms — zero blowup!).
 */
private fun DrawScope.drawIso25DWishingWell(
    atlas: FarmAssetAtlas,
    gc: Float,
    gr: Float,
    scale: Float,
    animPhase: Float,
    toScreen: (Float, Float) -> Offset
): Offset {
    val r = 0.62f
    val baseH = 15f * scale
    val postH = 36f * scale
    val roofH = 14f * scale

    val gBack = toScreen(gc - r, gr - r)
    val gRight = toScreen(gc + r, gr - r)
    val gFront = toScreen(gc + r, gr + r)
    val gLeft = toScreen(gc - r, gr + r)

    val tBack = Offset(gBack.x, gBack.y - baseH)
    val tRight = Offset(gRight.x, gRight.y - baseH)
    val tFront = Offset(gFront.x, gFront.y - baseH)
    val tLeft = Offset(gLeft.x, gLeft.y - baseH)

    drawGroundShadow(toScreen(gc, gr), 26f * scale, 12f * scale)

    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        drawAffineParallelogram(nc, atlas.stoneWallTex, tLeft, tFront, gLeft, shadeArgb = 0x10FFFFFF)
        drawAffineParallelogram(nc, atlas.stoneWallTex, tFront, tRight, gFront, shadeArgb = 0x3C0F172A)
    }
    drawIsoQuad(tBack, tRight, tFront, tLeft, Color(0xFF94A3B8), Color(0xFF475569), 1.4f * scale)
    val waterCenter = Offset((tBack.x + tFront.x) * 0.5f, (tBack.y + tFront.y) * 0.5f)
    drawOval(
        color = Color(0xFF0284C7),
        topLeft = Offset(waterCenter.x - 10f * scale, waterCenter.y - 5f * scale),
        size = Size(20f * scale, 10f * scale)
    )
    val shimmer = 0.4f + 0.5f * abs(sin(animPhase * 1.5f))
    drawLine(
        Color.White.copy(alpha = shimmer),
        Offset(waterCenter.x - 5f * scale, waterCenter.y),
        Offset(waterCenter.x + 3f * scale, waterCenter.y),
        strokeWidth = 1.6f * scale,
        cap = StrokeCap.Round
    )

    val postL = Offset((tBack.x + tLeft.x) * 0.5f, (tBack.y + tLeft.y) * 0.5f)
    val postR = Offset((tRight.x + tFront.x) * 0.5f, (tRight.y + tFront.y) * 0.5f)
    val topL = Offset(postL.x, postL.y - (postH - baseH))
    val topR = Offset(postR.x, postR.y - (postH - baseH))
    drawLine(Color(0xFF6B3E26), postL, topL, strokeWidth = 3f * scale)
    drawLine(Color(0xFF523015), postR, topR, strokeWidth = 3f * scale)
    val midBar = lerpOffset(topL, topR, 0.5f)
    drawLine(Color(0xFFD6B284), topL, topR, strokeWidth = 2f * scale)
    drawLine(Color(0xFFE5C89E), midBar, waterCenter, strokeWidth = 1.5f * scale)

    // Exact 3-point affine parallelograms for Wishing Well pitched roof!
    val over = 0.16f
    val eBack = toScreen(gc - r - over, gr - r - over).let { Offset(it.x, it.y - postH + 2f * scale) }
    val eRight = toScreen(gc + r + over, gr - r - over).let { Offset(it.x, it.y - postH + 2f * scale) }
    val eFront = toScreen(gc + r + over, gr + r + over).let { Offset(it.x, it.y - postH + 2f * scale) }
    val eLeft = toScreen(gc - r - over, gr + r + over).let { Offset(it.x, it.y - postH + 2f * scale) }
    val ridgeL = Offset((eBack.x + eLeft.x) * 0.5f, (eBack.y + eLeft.y) * 0.5f - roofH)
    val ridgeR = Offset((eRight.x + eFront.x) * 0.5f, (eRight.y + eFront.y) * 0.5f - roofH)

    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        drawAffineParallelogram(nc, atlas.brownRoofTex, ridgeL, ridgeR, eBack, shadeArgb = 0x26120804)
        drawAffineParallelogram(nc, atlas.brownRoofTex, ridgeL, ridgeR, eLeft, shadeArgb = 0x08FFEBD2)
    }
    drawLine(Color(0xFF5C3A21), ridgeL, ridgeR, strokeWidth = 2.2f * scale, cap = StrokeCap.Round)
    drawLine(Color(0xFF4A2B14), ridgeR, eFront, strokeWidth = 1.8f * scale, cap = StrokeCap.Round)
    drawLine(Color(0xFF4A2B14), ridgeR, eRight, strokeWidth = 1.8f * scale, cap = StrokeCap.Round)

    return Offset((ridgeL.x + ridgeR.x) * 0.5f, minOf(ridgeL.y, ridgeR.y) - 16f * scale)
}

/**
 * True 2.5D Isometric Wooden Bridge aligned strictly across the diagonal stream (3-point affine!).
 */
private fun DrawScope.drawIsometricBridge(
    atlas: FarmAssetAtlas,
    gc: Float,
    gr: Float,
    scale: Float,
    toScreen: (Float, Float) -> Offset
) {
    val hw = 0.68f
    val hd = 0.72f
    val pBack = toScreen(gc - hw, gr - hd)
    val pRight = toScreen(gc + hw, gr - hd)
    val pFront = toScreen(gc + hw, gr + hd)
    val pLeft = toScreen(gc - hw, gr + hd)

    drawIsoQuad(
        pBack + Offset(0f, 5f * scale),
        pRight + Offset(0f, 5f * scale),
        pFront + Offset(0f, 5f * scale),
        pLeft + Offset(0f, 5f * scale),
        Color(0x400C243B)
    )

    drawIntoCanvas { canvas ->
        drawAffineParallelogram(canvas.nativeCanvas, atlas.woodPlankTex, pBack, pRight, pLeft)
    }

    val railH = 8.5f * scale
    drawLine(Color(0xFF7C4A2B), pBack, Offset(pBack.x, pBack.y - railH), strokeWidth = 2.2f * scale)
    drawLine(Color(0xFF7C4A2B), pLeft, Offset(pLeft.x, pLeft.y - railH), strokeWidth = 2.2f * scale)
    drawLine(Color(0xFFD6A876), Offset(pBack.x, pBack.y - railH), Offset(pLeft.x, pLeft.y - railH), strokeWidth = 2.4f * scale, cap = StrokeCap.Round)

    drawLine(Color(0xFF5C341C), pRight, Offset(pRight.x, pRight.y - railH), strokeWidth = 2.2f * scale)
    drawLine(Color(0xFF5C341C), pFront, Offset(pFront.x, pFront.y - railH), strokeWidth = 2.2f * scale)
    drawLine(Color(0xFFB38252), Offset(pRight.x, pRight.y - railH), Offset(pFront.x, pFront.y - railH), strokeWidth = 2.4f * scale, cap = StrokeCap.Round)
}

// =============================================================================
// Shared Crops, Labels & Atmospheric Effects
// =============================================================================

private fun DrawScope.drawGroundShadow(center: Offset, rx: Float, ry: Float) {
    drawOval(
        color = Color(0x3A0F172A),
        topLeft = Offset(center.x - rx, center.y - ry * 0.4f),
        size = Size(rx * 2f, ry * 1.4f)
    )
}

private fun DrawScope.drawPlotCropAndDome(
    atlas: FarmAssetAtlas,
    ps: PlotGrowthState,
    pos: Offset,
    scale: Float,
    animPhase: Float,
    isNightMode: Boolean
) {
    val crop = ps.crop
    val soil = PlotSoilType.fromName(ps.plot.soilType)

    if (crop != null) {
        val sr = crop.stageRects[ps.stageIndex.coerceIn(0, 3)]
        val isTall = sr.h == 64
        val spriteScale = scale * 1.04f
        val dw = (sr.w * spriteScale).roundToInt()
        val dh = (sr.h * spriteScale).roundToInt()
        val swayX = if (ps.isMature) sin(animPhase + ps.plot.plotIndex) * 1.3f * scale else 0f

        drawGroundShadow(pos, 12f * scale, 5.5f * scale)
        drawImage(
            image = atlas.crops,
            srcOffset = IntOffset(sr.x, sr.y),
            srcSize = IntSize(sr.w, sr.h),
            dstOffset = IntOffset(
                (pos.x - dw / 2f + swayX).roundToInt(),
                (pos.y - dh + 8f * scale).roundToInt()
            ),
            dstSize = IntSize(dw, dh),
            filterQuality = FilterQuality.None
        )

        if (ps.isMature) {
            val bob = sin(animPhase * 2f + ps.plot.plotIndex) * 2.4f * scale
            val badgeY = pos.y - (if (isTall) 60f else 30f) * scale + bob
            val isGolden = ps.effectiveContractStatus == ContractStatus.GOLDEN || soil != PlotSoilType.NORMAL
            drawCircle(
                color = if (isGolden) Color(0xFFFEF3C7) else Color.White,
                radius = 6.2f * scale,
                center = Offset(pos.x, badgeY)
            )
            drawCircle(
                color = if (isGolden) Color(0xFFD97706) else Color(0xFF10B981),
                radius = 3.0f * scale,
                center = Offset(pos.x, badgeY)
            )
        } else if (!ps.isWateredRecently) {
            val bob = sin(animPhase * 1.6f + ps.plot.plotIndex) * 1.8f * scale
            drawCircle(
                color = Color(0xFF38BDF8),
                radius = 3.6f * scale,
                center = Offset(pos.x + 11f * scale, pos.y - 21f * scale + bob)
            )
        }
    } else {
        val r = 4.2f * scale
        drawLine(Color.White.copy(alpha = 0.42f), Offset(pos.x - r, pos.y), Offset(pos.x + r, pos.y), strokeWidth = 1.6f * scale, cap = StrokeCap.Round)
        drawLine(Color.White.copy(alpha = 0.42f), Offset(pos.x, pos.y - r), Offset(pos.x, pos.y + r), strokeWidth = 1.6f * scale, cap = StrokeCap.Round)
    }

    if (soil == PlotSoilType.GREENHOUSE) {
        val hw = 21f * scale
        val hh = 11f * scale
        if (isNightMode) {
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color(0x66FDE047), Color.Transparent),
                    center = Offset(pos.x, pos.y - 12f * scale),
                    radius = 28f * scale
                ),
                radius = 28f * scale,
                center = Offset(pos.x, pos.y - 12f * scale)
            )
        }
        val dome = Path().apply {
            moveTo(pos.x - hw, pos.y + 2f * scale)
            cubicTo(pos.x - hw, pos.y - 36f * scale, pos.x + hw, pos.y - 36f * scale, pos.x + hw, pos.y + 2f * scale)
            quadraticTo(pos.x, pos.y + hh + 2f * scale, pos.x - hw, pos.y + 2f * scale)
            close()
        }
        drawPath(
            path = dome,
            brush = Brush.verticalGradient(listOf(Color(0x78FFFFFF), Color(0x38BAE6FD), Color(0x55FFFFFF)))
        )
        drawPath(dome, color = Color.White.copy(alpha = 0.85f), style = Stroke(width = 1.4f * scale))
    }
}

private fun DrawScope.drawBuildingLabel(
    text: String,
    pos: Offset,
    highlightDot: Boolean,
    paint: Paint,
    density: Float
) {
    val textPx = 11.5f * density
    paint.textSize = textPx
    val textW = paint.measureText(text)
    val padX = 10f * density
    val dotSpace = if (highlightDot) 10f * density else 0f
    val pillW = textW + padX * 2 + dotSpace
    val pillH = textPx + 10f * density
    val left = pos.x - pillW / 2f
    val top = pos.y - pillH / 2f

    drawRoundRect(
        color = Color(0xECFFFFFF),
        topLeft = Offset(left, top),
        size = Size(pillW, pillH),
        cornerRadius = CornerRadius(pillH / 2f, pillH / 2f)
    )
    drawRoundRect(
        color = Color(0x382563EB),
        topLeft = Offset(left, top),
        size = Size(pillW, pillH),
        cornerRadius = CornerRadius(pillH / 2f, pillH / 2f),
        style = Stroke(width = 1f * density)
    )

    if (highlightDot) {
        drawCircle(
            color = Color(0xFF10B981),
            radius = 3.6f * density,
            center = Offset(left + 9.5f * density, pos.y)
        )
    }

    drawIntoCanvas { canvas ->
        paint.color = android.graphics.Color.rgb(15, 23, 42)
        val textX = pos.x + if (highlightDot) 4.5f * density else 0f
        val baseline = pos.y + textPx * 0.35f
        canvas.nativeCanvas.drawText(text, textX, baseline, paint)
    }
}

private fun DrawScope.drawStreamShimmer(
    animPhase: Float,
    size: Size,
    cam: EstateCameraState,
    mapToScreen: (Float, Float, Size, EstateCameraState) -> Offset
) {
    val streamY = (FarmAssetAtlas.STREAM_ROW + 0.48f) * 32f
    for (i in 0 until 14) {
        val col = (i * 1.9f + (animPhase / (2f * PI.toFloat())) * 1.8f) % 25f
        val p1 = mapToScreen(col * 32f, streamY, size, cam)
        val p2 = mapToScreen((col + 0.5f) * 32f, streamY, size, cam)
        drawLine(
            color = Color.White.copy(alpha = 0.55f),
            start = p1,
            end = p2,
            strokeWidth = 2.4f * cam.zoom,
            cap = StrokeCap.Round
        )
    }
}

private fun DrawScope.drawRainbowArc() {
    val colors = listOf(Color(0x2EFB7185), Color(0x2EFBBF24), Color(0x2E34D399), Color(0x2E38BDF8))
    colors.forEachIndexed { idx, color ->
        val inset = 24f + idx * 14f
        drawArc(
            color = color,
            startAngle = 195f,
            sweepAngle = 150f,
            useCenter = false,
            topLeft = Offset(inset, size.height * 0.08f + inset * 0.5f),
            size = Size(size.width - inset * 2, size.width * 0.85f),
            style = Stroke(width = 12f, cap = StrokeCap.Round)
        )
    }
}

private fun DrawScope.drawSunbeamOverlay() {
    val beam = Path().apply {
        moveTo(0f, 0f)
        lineTo(size.width * 0.42f, 0f)
        lineTo(size.width * 0.90f, size.height * 0.58f)
        lineTo(size.width * 0.25f, size.height * 0.58f)
        close()
    }
    drawPath(
        path = beam,
        brush = Brush.linearGradient(
            colors = listOf(Color(0x28FFFBE0), Color.Transparent),
            start = Offset.Zero,
            end = Offset(size.width * 0.80f, size.height * 0.58f)
        )
    )
}

private fun DrawScope.drawRainOverlay(rainPhase: Float) {
    val dropColor = Color(0x88BAE6FD)
    for (i in 0 until 40) {
        val seed = abs((i * 1973 + 9277) % 1000) / 1000f
        val x = ((seed * size.width * 1.25f) - rainPhase * 70f) % (size.width + 60f)
        val y = (((i * 0.073f + rainPhase) % 1f) * size.height)
        drawLine(
            color = dropColor,
            start = Offset(x, y),
            end = Offset(x - 7f, y + 24f),
            strokeWidth = 2.2f,
            cap = StrokeCap.Round
        )
    }
}

private fun DrawScope.drawFireflies(animPhase: Float) {
    for (i in 0 until 18) {
        val fx = size.width * (0.08f + ((i * 73) % 84) / 100f) + sin(animPhase + i) * 16f
        val fy = size.height * (0.18f + ((i * 41) % 64) / 100f) + sin(animPhase * 1.3f + i * 2) * 12f
        val glow = (0.3f + 0.7f * abs(sin(animPhase * 1.5f + i))).coerceIn(0f, 1f)
        drawCircle(color = Color(0xFFFDE047).copy(alpha = glow * 0.35f), radius = 13f, center = Offset(fx, fy))
        drawCircle(color = Color(0xFFFEF9C3).copy(alpha = glow), radius = 3.4f, center = Offset(fx, fy))
    }
}
