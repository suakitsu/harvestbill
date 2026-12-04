package com.pocket.autoledger.farm.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.pocket.autoledger.farm.engine.PlotGrowthState
import com.pocket.autoledger.farm.model.ContractStatus
import com.pocket.autoledger.farm.model.CropDef
import com.pocket.autoledger.farm.model.FarmBuildingType
import com.pocket.autoledger.farm.model.FarmWeather
import com.pocket.autoledger.farm.model.PlotSoilType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

enum class FarmToolMode {
    HAND,    // Pan/zoom + smart 1-tap (plant/water/harvest/buildings)
    WATER,   // Hay-Day continuous finger-swipe watering across iso plots
    HARVEST, // Hay-Day continuous finger-swipe harvesting across iso plots
    SEED     // Continuous finger-swipe planting selected seed across iso plots
}

data class EstateCameraState(
    val panX: Float = 0f,
    val panY: Float = 0f,
    val zoom: Float = 1.0f
)

fun isoToWorld(col: Float, row: Float): Offset = Offset(
    x = (col - row) * FarmAssetAtlas.ISO_DX,
    y = (col + row) * FarmAssetAtlas.ISO_DY
)

fun worldToIso(wx: Float, wy: Float): Pair<Float, Float> {
    val col = (wx / FarmAssetAtlas.ISO_DX + wy / FarmAssetAtlas.ISO_DY) * 0.5f
    val row = (wy / FarmAssetAtlas.ISO_DY - wx / FarmAssetAtlas.ISO_DX) * 0.5f
    return col to row
}

class WorldVfxController {
    data class Particle(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        val color: Color,
        val radius: Float,
        var age: Float = 0f,
        val maxAge: Float = 0.72f
    )

    data class FlyingCrop(
        val sx: Float,
        val sy: Float,
        val tx: Float,
        val ty: Float,
        val cropId: String,
        var t: Float = 0f
    )

    data class FloatingCallout(
        var x: Float,
        var y: Float,
        val text: String,
        val color: Int,
        var age: Float = 0f,
        val maxAge: Float = 1.35f
    )

    val particles = mutableStateListOf<Particle>()
    val flyingCrops = mutableStateListOf<FlyingCrop>()
    val callouts = mutableStateListOf<FloatingCallout>()

    // Farmer starts cleanly on the spacious south courtyard path
    var farmerTargetCol by mutableFloatStateOf(7.0f)
    var farmerTargetRow by mutableFloatStateOf(9.4f)

    fun sendFarmerToIso(col: Float, row: Float) {
        farmerTargetCol = col.coerceIn(-4f, 18f)
        farmerTargetRow = row.coerceIn(-4f, 18f)
    }

    fun spawnSplash(wx: Float, wy: Float, color: Color, count: Int = 10) {
        repeat(count) {
            val ang = Random.nextFloat() * (2f * PI.toFloat())
            val spd = 75f + Random.nextFloat() * 140f
            particles += Particle(
                x = wx,
                y = wy,
                vx = kotlin.math.cos(ang) * spd,
                vy = sin(ang) * spd - 95f,
                color = color,
                radius = 5.5f + Random.nextFloat() * 5.5f,
                maxAge = 0.45f + Random.nextFloat() * 0.35f
            )
        }
    }

    fun spawnFlyingCropToBarn(wx: Float, wy: Float, crop: CropDef) {
        // Barn sits at iso (12.5, 7.0) elevated to roof level
        val barnCenter = isoToWorld(12.5f, 7.0f)
        flyingCrops += FlyingCrop(
            sx = wx,
            sy = wy - 18f,
            tx = barnCenter.x,
            ty = barnCenter.y - 125f,
            cropId = crop.id
        )
    }

    fun spawnCallout(wx: Float, wy: Float, text: String, color: Int) {
        callouts += FloatingCallout(wx, wy, text, color)
    }

    fun step(dt: Float) {
        val pIt = particles.iterator()
        while (pIt.hasNext()) {
            val p = pIt.next()
            p.age += dt
            p.x += p.vx * dt
            p.y += p.vy * dt
            p.vy += 320f * dt
            if (p.age >= p.maxAge) pIt.remove()
        }
        val fIt = flyingCrops.iterator()
        while (fIt.hasNext()) {
            val fc = fIt.next()
            fc.t += dt * 1.45f
            if (fc.t >= 1f) {
                spawnSplash(fc.tx, fc.ty, Color(0xFFF59E0B), count = 10)
                fIt.remove()
            }
        }
        val cIt = callouts.iterator()
        while (cIt.hasNext()) {
            val c = cIt.next()
            c.age += dt
            c.y -= 54f * dt
            if (c.age >= c.maxAge) cIt.remove()
        }
    }
}

private data class IsoCritter(
    val isCow: Boolean,
    var col: Float,
    var row: Float,
    var targetCol: Float,
    var targetRow: Float,
    val minCol: Float,
    val maxCol: Float,
    val minRow: Float,
    val maxRow: Float,
    var facingRight: Boolean = true,
    var restTimer: Float = 0f,
    var animTimer: Float = 0f
)

private data class IsoBuildingHit(
    val type: FarmBuildingType,
    val minCol: Float,
    val maxCol: Float,
    val minRow: Float,
    val maxRow: Float
)

// Spacious 16x16 estate landmark hitboxes with generous open meadow between zones!
private val ISO_BUILDINGS = listOf(
    IsoBuildingHit(FarmBuildingType.FARMHOUSE, 1.5f, 3.6f, 1.4f, 2.8f),
    IsoBuildingHit(FarmBuildingType.WISH_TREE, 8.3f, 9.8f, 1.3f, 2.8f),
    IsoBuildingHit(FarmBuildingType.BARN, 11.4f, 13.7f, 4.4f, 7.8f),
    IsoBuildingHit(FarmBuildingType.MARKET, 3.5f, 5.7f, 12.4f, 13.8f),
    IsoBuildingHit(FarmBuildingType.WEED_WELL, 9.4f, 10.8f, 12.4f, 13.8f)
)

// Clean airy footpath network linking all spacious estate zones without dead-ends:
// North Avenue (row 3, cols 2..9) -> North Garden Walk (col 7, rows 3..5)
// East Barn Lane (row 7, cols 9..11) -> Barn (12,7)
// South Walk (col 7, rows 9..14 crossing Bridge at 7,11) -> South Riverside Lane (row 14, cols 4..10)
private fun isEstatePath(col: Int, row: Int): Boolean {
    if (row == FarmAssetAtlas.RIVER_ROW) return false
    val northAve = row == 3 && col in 2..9
    val northWalk = col == 7 && row in 3..5
    val eastBarnLane = row == 7 && col in 9..11
    val southWalk = col == 7 && row in 9..14
    val southLane = row == 14 && col in 4..10
    return northAve || northWalk || eastBarnLane || southWalk || southLane
}

private fun isPathConnector(col: Int, row: Int): Boolean =
    isEstatePath(col, row) || (col == 7 && row == FarmAssetAtlas.RIVER_ROW)

// Curated, uncrowded framing groves (10 tasteful trees around the estate outskirts — airy & breathable!)
private val SCENIC_TREES: Map<Pair<Int, Int>, Int> = mapOf(
    (0 to 1) to 2,
    (5 to 1) to 10,
    (11 to 1) to 11,
    (0 to 6) to 10,
    (1 to 10) to 2,
    (14 to 4) to 3,
    (14 to 9) to 12,
    (2 to 13) to 11,
    (12 to 13) to 10,
    (8 to 15) to 0
)

// Tasteful wildflower accent spots (10 gentle clusters instead of cluttering every tile)
private val WILDFLOWER_SPOTS: List<Triple<Float, Float, Int>> = listOf(
    Triple(4.4f, 2.2f, 0),
    Triple(8.0f, 2.1f, 1),
    Triple(10.2f, 2.4f, 2),
    Triple(3.6f, 5.4f, 3),
    Triple(2.4f, 8.6f, 0),
    Triple(10.6f, 5.4f, 1),
    Triple(10.5f, 8.8f, 2),
    Triple(5.4f, 10.2f, 0),
    Triple(9.2f, 10.2f, 3),
    Triple(8.4f, 12.6f, 1)
)

// 3 cozy wooden lantern posts (Farmhouse courtyard, Wooden Bridge, Wishing Well)
private val LANTERN_POSTS: List<Pair<Float, Float>> = listOf(
    3.6f to 3.4f,
    7.6f to 10.4f,
    9.4f to 13.4f
)

/**
 * Rich, Colorful, Portrait-Framed 2.5D Isometric Living Storybook Farm
 * powered by Kenney Sketch Town (CC0) + seamless sunlit meadow + rotating Windmill Silo,
 * 2-story colorful Farmhouse, Blossom & Apple orchard trees, wildflowers, lanterns, butterflies & chibi Farmer!
 */
@Composable
fun FarmEstateCanvas(
    state: FarmUiState,
    atlas: FarmAssetAtlas,
    camera: EstateCameraState,
    toolMode: FarmToolMode,
    selectedSeedId: String,
    vfx: WorldVfxController,
    onCameraChange: (EstateCameraState) -> Unit,
    onPlotInteracted: (PlotGrowthState, Offset) -> Unit,
    onBuildingTapped: (FarmBuildingType, Offset) -> Unit,
    isNightMode: Boolean,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current

    val farmerCol = remember { mutableFloatStateOf(7.0f) }
    val farmerRow = remember { mutableFloatStateOf(9.4f) }
    val farmerFacingRight = remember { mutableStateOf(true) }
    val farmerMoving = remember { mutableStateOf(false) }

    // 2 plump wandering chickens + 1 peaceful cow grazing in the spacious west meadow
    val critters = remember {
        listOf(
            IsoCritter(false, 5.2f, 3.5f, 6.2f, 3.8f, 4.4f, 6.4f, 3.2f, 4.3f),
            IsoCritter(false, 10.4f, 8.4f, 11.2f, 9.2f, 9.8f, 11.5f, 8.2f, 9.8f),
            IsoCritter(true, 2.8f, 7.4f, 3.5f, 8.1f, 2.0f, 3.8f, 6.6f, 8.8f)
        )
    }

    var simTimeSec by remember { mutableFloatStateOf(0f) }
    var frameTick by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (lastNanos == 0L) 0.016f else ((now - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                lastNanos = now
                simTimeSec += dt
                frameTick++

                val dCol = vfx.farmerTargetCol - farmerCol.floatValue
                val dRow = vfx.farmerTargetRow - farmerRow.floatValue
                val dist = hypot(dCol, dRow)
                if (dist > 0.06f) {
                    val step = (2.8f * dt).coerceAtMost(dist)
                    val moveCol = (dCol / dist) * step
                    val moveRow = (dRow / dist) * step
                    farmerCol.floatValue += moveCol
                    farmerRow.floatValue += moveRow
                    val screenDx = (moveCol - moveRow)
                    if (abs(screenDx) > 0.005f) farmerFacingRight.value = screenDx > 0f
                    farmerMoving.value = true
                } else {
                    farmerMoving.value = false
                }

                critters.forEach { cr ->
                    cr.animTimer += dt
                    if (cr.restTimer > 0f) {
                        cr.restTimer -= dt
                        if (cr.restTimer <= 0f) {
                            cr.targetCol = cr.minCol + Random.nextFloat() * (cr.maxCol - cr.minCol)
                            cr.targetRow = cr.minRow + Random.nextFloat() * (cr.maxRow - cr.minRow)
                        }
                    } else {
                        val dc = cr.targetCol - cr.col
                        val dr = cr.targetRow - cr.row
                        val d = hypot(dc, dr)
                        if (d < 0.06f) {
                            cr.restTimer = 2.0f + Random.nextFloat() * 3.0f
                        } else {
                            val spd = if (cr.isCow) 0.34f else 0.72f
                            val st = (spd * dt).coerceAtMost(d)
                            val mc = (dc / d) * st
                            val mr = (dr / d) * st
                            cr.col += mc
                            cr.row += mr
                            val sdx = mc - mr
                            if (abs(sdx) > 0.003f) cr.facingRight = sdx > 0f
                        }
                    }
                }

                vfx.step(dt)
            }
        }
    }

    var canvasSize by remember { mutableStateOf(Size.Zero) }
    val currentCamera = remember { mutableStateOf(camera) }
    currentCamera.value = camera
    val currentPlots = remember { mutableStateOf(state.plots) }
    currentPlots.value = state.plots
    val currentTool = remember { mutableStateOf(toolMode) }
    currentTool.value = toolMode
    val lastSwipedPlot = remember { mutableStateOf(-1) }

    fun baseScale(size: Size): Float {
        if (size.width <= 0f) return 0.82f
        // Airy, relaxed scale (~1380 world px across) with generous room to pan and explore the full-domain countryside!
        return (size.width / 1380f).coerceIn(0.42f, 1.85f)
    }

    fun worldToScreen(wx: Float, wy: Float, size: Size, cam: EstateCameraState): Offset {
        val sc = baseScale(size) * cam.zoom
        // Focus right on the central 3x3 garden (iso 7,7 -> world 0, 700)
        val focusX = 0f
        val focusY = 720f
        return Offset(
            x = size.width * 0.5f + cam.panX + (wx - focusX) * sc,
            y = size.height * 0.50f + cam.panY + (wy - focusY) * sc
        )
    }

    fun screenToWorld(pt: Offset, size: Size, cam: EstateCameraState): Offset {
        val sc = baseScale(size) * cam.zoom
        val focusX = 0f
        val focusY = 720f
        return Offset(
            x = focusX + (pt.x - (size.width * 0.5f + cam.panX)) / sc,
            y = focusY + (pt.y - (size.height * 0.50f + cam.panY)) / sc
        )
    }

    fun trySwipePlotAt(screenPt: Offset) {
        if (canvasSize.width <= 0f) return
        val wp = screenToWorld(screenPt, canvasSize, currentCamera.value)
        val (colF, rowF) = worldToIso(wp.x, wp.y)
        val col = floor(colF + 0.5f).toInt()
        val row = floor(rowF + 0.5f).toInt()
        val sc = FarmAssetAtlas.FARM_START_COL
        val sr = FarmAssetAtlas.FARM_START_ROW
        if (col in sc..(sc + 2) && row in sr..(sr + 2)) {
            val idx = (row - sr) * 3 + (col - sc)
            if (idx != lastSwipedPlot.value) {
                lastSwipedPlot.value = idx
                val ps = currentPlots.value.firstOrNull { it.plot.plotIndex == idx } ?: return
                val centerW = isoToWorld(col.toFloat(), row.toFloat())
                vfx.sendFarmerToIso(col.toFloat() + 0.35f, row.toFloat() + 0.55f)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onPlotInteracted(ps, centerW)
            }
        } else {
            lastSwipedPlot.value = -1
        }
    }

    val calloutPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 36f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
    }

    val gestureModifier = if (toolMode == FarmToolMode.HAND) {
        Modifier
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val cur = currentCamera.value
                    val nextZoom = (cur.zoom * zoom).coerceIn(0.55f, 2.20f)
                    // Wide full-domain pan bounds so the user can freely explore the whole countryside!
                    val maxPanX = (canvasSize.width * 1.45f * nextZoom).coerceAtLeast(1100f)
                    val maxPanY = (canvasSize.height * 0.95f * nextZoom).coerceAtLeast(1100f)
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
                detectTapGestures { tap ->
                    if (canvasSize.width <= 0f) return@detectTapGestures
                    val wp = screenToWorld(tap, canvasSize, currentCamera.value)
                    val (colF, rowF) = worldToIso(wp.x, wp.y)
                    val col = floor(colF + 0.5f).toInt()
                    val row = floor(rowF + 0.5f).toInt()
                    val sc = FarmAssetAtlas.FARM_START_COL
                    val sr = FarmAssetAtlas.FARM_START_ROW

                    if (col in sc..(sc + 2) && row in sr..(sr + 2)) {
                        val idx = (row - sr) * 3 + (col - sc)
                        val ps = currentPlots.value.firstOrNull { it.plot.plotIndex == idx }
                        if (ps != null) {
                            val centerW = isoToWorld(col.toFloat(), row.toFloat())
                            vfx.sendFarmerToIso(col.toFloat() + 0.35f, row.toFloat() + 0.55f)
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onPlotInteracted(ps, centerW)
                            return@detectTapGestures
                        }
                    }

                    val (bColF, bRowF) = worldToIso(wp.x, wp.y + 65f)
                    val hit = ISO_BUILDINGS.firstOrNull {
                        (colF in it.minCol..it.maxCol && rowF in it.minRow..it.maxRow) ||
                            (bColF in it.minCol..it.maxCol && bRowF in it.minRow..it.maxRow)
                    }
                    if (hit != null) {
                        val midC = (hit.minCol + hit.maxCol) * 0.5f
                        val midR = (hit.minRow + hit.maxRow) * 0.5f
                        val centerW = isoToWorld(midC, midR)
                        vfx.sendFarmerToIso(midC, hit.maxRow + 0.4f)
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onBuildingTapped(hit.type, Offset(centerW.x, centerW.y - 95f))
                    } else {
                        vfx.sendFarmerToIso(colF, rowF)
                    }
                }
            }
    } else {
        Modifier
            .pointerInput(toolMode, selectedSeedId) {
                detectTapGestures { tap ->
                    lastSwipedPlot.value = -1
                    trySwipePlotAt(tap)
                }
            }
            .pointerInput(toolMode, selectedSeedId) {
                detectDragGestures(
                    onDragStart = { start ->
                        lastSwipedPlot.value = -1
                        trySwipePlotAt(start)
                    },
                    onDragEnd = { lastSwipedPlot.value = -1 },
                    onDragCancel = { lastSwipedPlot.value = -1 }
                ) { change, _ ->
                    change.consume()
                    trySwipePlotAt(change.position)
                }
            }
    }

    Canvas(modifier = modifier.fillMaxSize().then(gestureModifier)) {
        val tick = frameTick
        val t = simTimeSec
        canvasSize = size
        val cam = camera
        val sc = baseScale(size) * cam.zoom

        // Bright sunny spring meadow base (matches Sketch Town native #A7D65A!)
        drawRect(if (isNightMode) Color(0xFF1A283A) else Color(0xFFA7D65A))

        fun drawIsoTile(img: ImageBitmap, col: Int, row: Int, z: Int = 0) {
            val wx = (col - row) * FarmAssetAtlas.ISO_DX - FarmAssetAtlas.ANCHOR_X
            val wy = (col + row) * FarmAssetAtlas.ISO_DY - z * FarmAssetAtlas.ISO_DZ - FarmAssetAtlas.ANCHOR_Y
            val tl = worldToScreen(wx, wy, size, cam)
            val dw = FarmAssetAtlas.TILE_W * sc
            val dh = FarmAssetAtlas.TILE_H * sc
            if (tl.x + dw < -40f || tl.x > size.width + 40f || tl.y + dh < -40f || tl.y > size.height + 40f) return
            drawImage(
                image = img,
                dstOffset = IntOffset(tl.x.roundToInt(), tl.y.roundToInt()),
                dstSize = IntSize(dw.roundToInt().coerceAtLeast(1), dh.roundToInt().coerceAtLeast(1))
            )
        }

        // 1. TRUE INFINITE FULL-DOMAIN PAINTERLY MEADOW, SEAMLESS ROADS & SILKY RIVER!
        // Zero 3D cube walls, zero tile seams, zero cross-bars, zero black river edges!
        val cTL = screenToWorld(Offset(0f, 0f), size, cam).let { worldToIso(it.x, it.y) }
        val cTR = screenToWorld(Offset(size.width, 0f), size, cam).let { worldToIso(it.x, it.y) }
        val cBL = screenToWorld(Offset(0f, size.height), size, cam).let { worldToIso(it.x, it.y) }
        val cBR = screenToWorld(Offset(size.width, size.height), size, cam).let { worldToIso(it.x, it.y) }
        val visMinCol = (minOf(cTL.first, cTR.first, cBL.first, cBR.first).toInt() - 3)
        val visMaxCol = (maxOf(cTL.first, cTR.first, cBL.first, cBR.first).toInt() + 3)
        val visMinRow = (minOf(cTL.second, cTR.second, cBL.second, cBR.second).toInt() - 3)
        val visMaxRow = (maxOf(cTL.second, cTR.second, cBL.second, cBR.second).toInt() + 4)

        // 1a. Soft rolling sunlit lawn dapples anchored in infinite world space (gives painterly meadow depth!)
        for (r in (visMinRow / 2 - 1)..(visMaxRow / 2 + 1)) {
            for (c in (visMinCol / 2 - 1)..(visMaxCol / 2 + 1)) {
                val h = abs((c * 73856093) xor (r * 19349663)) % 100
                if (h < 42) {
                    val pW = isoToWorld(c * 2f + 0.5f, r * 2f + 0.5f)
                    val pS = worldToScreen(pW.x, pW.y, size, cam)
                    val col = if (h % 2 == 0) Color(0x45B7E36B) else Color(0x2E8CC248)
                    val rw = (170f + (h % 5) * 32f) * sc
                    val rh = rw * 0.46f
                    drawOval(col, Offset(pS.x - rw * 0.5f, pS.y - rh * 0.5f), Size(rw, rh))
                }
            }
        }

        // 1b. Silky-smooth continuous isometric village footpath network (zero cross-bars, zero broken junctions!)
        val roadSegments = listOf(
            (2.0f to 3.0f) to (9.0f to 3.0f),   // North Avenue: Farmhouse <-> North Walk <-> Wish Tree
            (7.0f to 3.0f) to (7.0f to 5.4f),   // North Garden approach
            (8.6f to 7.0f) to (11.8f to 7.0f),  // East Barn Lane
            (7.0f to 8.6f) to (7.0f to 14.0f),  // South Walk straight across the Wooden Bridge
            (4.0f to 14.0f) to (10.0f to 14.0f) // South Riverside Lane: Market <-> Bridge <-> Wishing Well
        )
        // Outer soft grass-edge shadow trim -> Warm sandy border -> Bright sunlit ochre road center!
        roadSegments.forEach { (a, b) ->
            val sA = isoToWorld(a.first, a.second).let { worldToScreen(it.x, it.y, size, cam) }
            val sB = isoToWorld(b.first, b.second).let { worldToScreen(it.x, it.y, size, cam) }
            drawLine(Color(0xFF8CC04B), sA, sB, strokeWidth = 66f * sc, cap = StrokeCap.Round)
        }
        roadSegments.forEach { (a, b) ->
            val sA = isoToWorld(a.first, a.second).let { worldToScreen(it.x, it.y, size, cam) }
            val sB = isoToWorld(b.first, b.second).let { worldToScreen(it.x, it.y, size, cam) }
            drawLine(Color(0xFFD5A16A), sA, sB, strokeWidth = 54f * sc, cap = StrokeCap.Round)
        }
        roadSegments.forEach { (a, b) ->
            val sA = isoToWorld(a.first, a.second).let { worldToScreen(it.x, it.y, size, cam) }
            val sB = isoToWorld(b.first, b.second).let { worldToScreen(it.x, it.y, size, cam) }
            drawLine(Color(0xFFEDC694), sA, sB, strokeWidth = 42f * sc, cap = StrokeCap.Round)
        }
        // Subtle warm stepping pebbles scattered delicately along the smooth footpaths
        listOf(
            3.2f to 3.0f, 5.4f to 3.0f, 8.1f to 3.0f,
            7.0f to 4.2f, 10.2f to 7.0f, 7.0f to 9.8f,
            7.0f to 12.6f, 5.5f to 14.0f, 8.6f to 14.0f
        ).forEachIndexed { idx, (pc, pr) ->
            val pW = isoToWorld(pc, pr)
            val pS = worldToScreen(pW.x + (if (idx % 2 == 0) 8f else -9f), pW.y + 3f, size, cam)
            drawOval(Color(0x66B8824C), Offset(pS.x - 10f * sc, pS.y - 4.5f * sc), Size(20f * sc, 9f * sc))
        }

        // 1c. Silky-smooth continuous crystal-blue isometric river extending infinitely along row = 11!
        val rStart = isoToWorld(visMinCol - 3f, FarmAssetAtlas.RIVER_ROW.toFloat()).let { worldToScreen(it.x, it.y, size, cam) }
        val rEnd = isoToWorld(visMaxCol + 3f, FarmAssetAtlas.RIVER_ROW.toFloat()).let { worldToScreen(it.x, it.y, size, cam) }
        // Layered riverbank -> warm sandy shore -> shallow turquoise -> sparkling azure stream core!
        drawLine(Color(0xFF88BE4A), rStart, rEnd, strokeWidth = 104f * sc, cap = StrokeCap.Square)
        drawLine(Color(0xFFE4D5A3), rStart, rEnd, strokeWidth = 88f * sc, cap = StrokeCap.Square)
        drawLine(Color(0xFF86DCF7), rStart, rEnd, strokeWidth = 72f * sc, cap = StrokeCap.Square)
        drawLine(Color(0xFF56C6EE), rStart, rEnd, strokeWidth = 46f * sc, cap = StrokeCap.Square)

        // Subtle animated white water-foam glints gliding smoothly downstream
        val riverSpan = (visMaxCol - visMinCol + 4).coerceAtLeast(8)
        for (i in 0 until riverSpan) {
            val cf = visMinCol - 1f + ((i * 1.45f + t * 0.45f) % riverSpan.toFloat())
            if (cf in 6.35f..7.65f) continue // hide cleanly beneath wooden arch footbridge
            val laneOff = if (i % 2 == 0) -0.10f else 0.12f
            val p1 = isoToWorld(cf, FarmAssetAtlas.RIVER_ROW.toFloat() + laneOff)
            val p2 = isoToWorld(cf + 0.36f, FarmAssetAtlas.RIVER_ROW.toFloat() + laneOff)
            drawLine(
                color = Color.White.copy(alpha = 0.68f),
                start = worldToScreen(p1.x, p1.y, size, cam),
                end = worldToScreen(p2.x, p2.y, size, cam),
                strokeWidth = (3.4f * sc).coerceAtLeast(1.4f),
                cap = StrokeCap.Round
            )
        }

        // Subtle wildflower accent spots on sunlit grass
        WILDFLOWER_SPOTS.forEach { (wc, wr, variant) ->
            val pW = isoToWorld(wc, wr)
            val pS = worldToScreen(pW.x, pW.y, size, cam)
            drawCelWildflowers(pS, 1.9f * sc, variant)
        }

        // 2. Depth-Sorted 2.5D Architecture, Wooden Arch Bridge, Curated Trees, Garden, Critters & Farmer!
        val drawList = mutableListOf<Pair<Float, () -> Unit>>()

        // 2-bridge: Crisp 2.5D Cel-Shaded Wooden Arch Footbridge seamlessly spanning river at (7, 11)!
        drawList += (7 + FarmAssetAtlas.RIVER_ROW + 0.06f) to {
            val brW = isoToWorld(7.0f, FarmAssetAtlas.RIVER_ROW.toFloat())
            drawCelIsoBridge(worldToScreen(brW.x, brW.y, size, cam), sc)
        }

        // 2a. Curated estate perimeter trees + sparse natural countryside groves across infinite outer world
        for (r in visMinRow..visMaxRow) {
            for (c in visMinCol..visMaxCol) {
                val inCore = c in 0..15 && r in 0..15
                val treeType = if (inCore) {
                    SCENIC_TREES[c to r]
                } else if (r != FarmAssetAtlas.RIVER_ROW) {
                    val h = abs((c * 73856093) xor (r * 19349663)) % 100
                    when {
                        h > 96 -> 10 + (h % 3)
                        h > 92 -> h % 4
                        else -> null
                    }
                } else null

                if (treeType != null) {
                    val depth = c + r + 0.16f
                    drawList += depth to {
                        if (treeType >= 10) {
                            val bW = isoToWorld(c.toFloat(), r.toFloat())
                            val bS = worldToScreen(bW.x, bW.y + 12f, size, cam)
                            drawCelBlossomTree(bS, 2.3f * sc, treeType - 10, t)
                        } else {
                            val bmp = when (treeType) {
                                0 -> atlas.treeSingle
                                1 -> atlas.treeMultiple
                                2 -> atlas.treePine
                                else -> atlas.treePineLarge
                            }
                            drawIsoTile(bmp, c, r, z = 1)
                        }
                    }
                }
            }
        }

        // Subtle mossy stones near Wish Tree & Wishing Well
        listOf(
            Triple(10, 2, atlas.rocksGrassN),
            Triple(11, 13, atlas.rocksGrassE)
        ).forEach { (rc, rr, bmp) ->
            drawList += (rc + rr + 0.05f) to { drawIsoTile(bmp, rc, rr, z = 1) }
        }

        // 2b. Cozy Wooden Fence Courtyard around 3x3 Garden (cols 5..9, rows 5..9) with 3 open path gates!
        val fenceItems = listOf(
            Triple(5, 5, atlas.fenceCornerN),
            Triple(9, 5, atlas.fenceCornerE),
            Triple(9, 9, atlas.fenceCornerS),
            Triple(5, 9, atlas.fenceCornerW),
            Triple(6, 5, atlas.fenceWoodE),
            Triple(8, 5, atlas.fenceWoodE), // North gate open at (7,5)
            Triple(6, 9, atlas.fenceWoodE),
            Triple(8, 9, atlas.fenceWoodE), // South gate open at (7,9)
            Triple(5, 6, atlas.fenceWoodN),
            Triple(5, 7, atlas.fenceWoodN),
            Triple(5, 8, atlas.fenceWoodN),
            Triple(9, 6, atlas.fenceWoodN),
            Triple(9, 8, atlas.fenceWoodN)  // East gate open at (9,7)
        )
        fenceItems.forEach { (fc, fr, bmp) ->
            drawList += (fc + fr + 0.08f) to { drawIsoTile(bmp, fc, fr, z = 1) }
        }

        // 2c. Hero Building 1: Colorful 2-Story Storybook Farmhouse (cols 2..3, row 2) + Balcony + Smoke
        drawList += (2 + 2 + 0.25f) to {
            drawIsoTile(atlas.buildingWindowsBeigeS, 2, 2, z = 1)
            drawIsoTile(atlas.buildingStackBeigeE, 2, 2, z = 2)
            drawIsoTile(atlas.balconyWoodE, 2, 2, z = 2)
            drawIsoTile(atlas.roofGablePurpleN, 2, 2, z = 3)
            if (isNightMode) {
                val w1 = isoToWorld(2.0f, 2.0f)
                val s1 = worldToScreen(w1.x - 16f, w1.y - 105f, size, cam)
                drawCircle(Brush.radialGradient(listOf(Color(0x99FFB347), Color.Transparent), s1, 64f * sc), 64f * sc, s1)
            }
        }
        drawList += (3 + 2 + 0.25f) to {
            drawIsoTile(atlas.buildingDoorBeigeE, 3, 2, z = 1)
            drawIsoTile(atlas.roofGableGreenN, 3, 2, z = 2)
            if (isNightMode) {
                val w2 = isoToWorld(3.0f, 2.0f)
                val s2 = worldToScreen(w2.x - 8f, w2.y - 55f, size, cam)
                drawCircle(Brush.radialGradient(listOf(Color(0xAAFFB347), Color.Transparent), s2, 68f * sc), 68f * sc, s2)
            }
            val roofTop = isoToWorld(2.2f, 1.9f)
            for (sIdx in 0 until 3) {
                val p = ((t * 0.42f + sIdx * 0.33f) % 1f)
                val smPos = worldToScreen(roofTop.x + sin(t * 2f + sIdx) * 16f, roofTop.y - 310f - p * 95f, size, cam)
                drawCircle(Color.White.copy(alpha = (1f - p) * 0.65f), (12f + p * 20f) * sc, smPos)
            }
            if (state.canSettleYesterday || state.canClaimZeroSpendToday) {
                val bob = sin(t * 5f) * 8f
                val front = isoToWorld(3.0f, 2.2f)
                val badgePos = worldToScreen(front.x, front.y - 255f + bob, size, cam)
                drawDiegeticBadge(badgePos, Color(0xFF10B981), Color(0xFFFEF3C7), sc)
            }
        }

        // 2d. Hero Building 2: Serene 5-Stage Wish Tree Sanctuary (col 9, row 2 -> spacious open hillside!)
        drawList += (9 + 2 + 0.28f) to {
            val baseW = isoToWorld(9.0f, 2.0f)
            val baseS = worldToScreen(baseW.x, baseW.y + 12f, size, cam)
            drawCelWishTree(
                stageIndex = state.wishTreeStage,
                baseCenter = baseS,
                unit = 2.85f * sc,
                swayTime = t
            )
        }

        // 2e. Hero Building 3: Tall Rotating Windmill Silo (12,5) + Wheat (12..13, 6) + Rustic Barn (12..13, 7)
        drawList += (12 + 5 + 0.25f) to {
            drawIsoTile(atlas.castleTowerBaseN, 12, 5, z = 1)
            drawIsoTile(atlas.castleTowerTopN, 12, 5, z = 2)
            drawIsoTile(atlas.roofPointGreenN, 12, 5, z = 3)
            val hubW = isoToWorld(12.0f, 5.0f)
            val hubS = worldToScreen(hubW.x - 40f, hubW.y - 252f, size, cam)
            drawCelWindmillSails(hubS, 1.85f * sc, t * 0.72f)
        }
        drawList += (12 + 7 + 0.25f) to {
            drawIsoTile(atlas.buildingDoorBarnE, 12, 7, z = 1)
            drawIsoTile(atlas.roofRoundBrownN, 12, 7, z = 2)
            if (isNightMode) {
                val bw = isoToWorld(12.0f, 7.0f)
                val bs = worldToScreen(bw.x - 10f, bw.y - 52f, size, cam)
                drawCircle(Brush.radialGradient(listOf(Color(0x99FFB347), Color.Transparent), bs, 64f * sc), 64f * sc, bs)
            }
        }
        drawList += (13 + 7 + 0.25f) to {
            drawIsoTile(atlas.buildingWindowBarnE, 13, 7, z = 1)
            drawIsoTile(atlas.roofRoundBrownN, 13, 7, z = 2)
            if (state.inventoryItemCount > 0) {
                val bob = sin(t * 4.6f) * 8f
                val bCenter = isoToWorld(12.5f, 7.0f)
                val badgePos = worldToScreen(bCenter.x, bCenter.y - 255f + bob, size, cam)
                drawDiegeticBadge(badgePos, Color(0xFFF59E0B), Color(0xFFFEF3C7), sc)
            }
        }
        drawList += (12 + 6 + 0.10f) to { drawIsoTile(atlas.furrowWheatE, 12, 6, z = 1) }
        drawList += (13 + 6 + 0.10f) to { drawIsoTile(atlas.furrowWheatE, 13, 6, z = 1) }
        drawList += (12.4f + 8.3f) to {
            val hW = isoToWorld(12.4f, 8.3f)
            drawCelHayBales(worldToScreen(hW.x, hW.y, size, cam), 2.05f * sc)
        }
        drawList += (13.2f + 5.8f) to {
            val scW = isoToWorld(13.2f, 5.8f)
            drawCelScarecrow(worldToScreen(scW.x, scW.y, size, cam), 1.9f * sc, t)
        }

        // 2f. Hero Building 4: Riverside Farmers' Market Stall (cols 4..5, row 13) + Produce Baskets
        drawList += (4 + 13 + 0.25f) to {
            drawIsoTile(atlas.structureHighN, 4, 13, z = 1)
            val basketW = isoToWorld(4.05f, 13.12f)
            drawCelMarketBaskets(worldToScreen(basketW.x, basketW.y - 6f, size, cam), 2.15f * sc)
            drawIsoTile(atlas.roofSlantGreenN, 4, 13, z = 2)
        }
        drawList += (5 + 13 + 0.25f) to {
            drawIsoTile(atlas.structureArchE, 5, 13, z = 1)
            val basketW = isoToWorld(5.05f, 13.12f)
            drawCelMarketBaskets(worldToScreen(basketW.x, basketW.y - 6f, size, cam), 2.15f * sc)
            drawIsoTile(atlas.roofSlantPurpleN, 5, 13, z = 2)
        }

        // 2g. Hero Building 5: Mossy Stone Wishing Well (col 10, row 13)
        drawList += (10 + 13 + 0.25f) to {
            drawIsoTile(atlas.wellS, 10, 13, z = 1)
        }

        // 2h. Cozy Wooden Lantern Posts along the paths & bridge
        LANTERN_POSTS.forEach { (lc, lr) ->
            drawList += (lc + lr + 0.26f) to {
                val lW = isoToWorld(lc, lr)
                drawCelLanternPost(worldToScreen(lW.x, lW.y, size, cam), 2.0f * sc, isNightMode)
            }
        }

        // 2i. Central 3x3 Interactive Farm Plots (cols 5..7, rows 5..7)
        state.plots.forEach { ps ->
            val idx = ps.plot.plotIndex
            val gc = FarmAssetAtlas.FARM_START_COL + (idx % 3)
            val gr = FarmAssetAtlas.FARM_START_ROW + (idx / 3)
            val depth = gc + gr + 0.12f

            drawList += depth to {
                val soil = PlotSoilType.fromName(ps.plot.soilType)
                drawIsoTile(atlas.furrowE, gc, gr, z = 1)

                val centerW = isoToWorld(gc.toFloat(), gr.toFloat())
                val centerS = worldToScreen(centerW.x, centerW.y, size, cam)

                if (ps.isWateredRecently || soil != PlotSoilType.NORMAL) {
                    val rx = 74f * sc
                    val ry = 34f * sc
                    val diamond = Path().apply {
                        moveTo(centerS.x, centerS.y - ry)
                        lineTo(centerS.x + rx, centerS.y)
                        lineTo(centerS.x, centerS.y + ry)
                        lineTo(centerS.x - rx, centerS.y)
                        close()
                    }
                    val alpha = if (ps.isWateredRecently) 0.28f else 0.16f
                    drawPath(diamond, Color(0xFF2D1608).copy(alpha = alpha))
                }

                val crop = ps.crop
                if (crop != null) {
                    val sway = if (ps.isMature) sin(t * 2.5f + idx) * 2.2f else 0f
                    val isGolden = ps.effectiveContractStatus == ContractStatus.GOLDEN || soil != PlotSoilType.NORMAL
                    drawCelCrop(
                        cropId = crop.id,
                        stageIndex = ps.stageIndex,
                        baseCenter = Offset(centerS.x, centerS.y + 8f * sc),
                        unit = 2.6f * sc,
                        sway = sway,
                        isGolden = isGolden
                    )
                    if (ps.isMature) {
                        val bob = sin(t * 4.8f + idx) * 6f
                        val starPos = worldToScreen(centerW.x, centerW.y - 100f + bob, size, cam)
                        drawDiegeticBadge(
                            center = starPos,
                            accent = if (isGolden) Color(0xFFD97706) else Color(0xFF10B981),
                            bg = Color(0xFFFEF9C3),
                            sc = sc * 0.80f
                        )
                    } else if (!ps.isWateredRecently) {
                        // Delicate diegetic shimmering water-need glints instead of stark 2D HUD badge!
                        val pulse = 0.45f + 0.55f * abs(sin(t * 2.8f + idx))
                        val gPos = worldToScreen(centerW.x + 28f, centerW.y - 18f, size, cam)
                        drawCircle(Color(0xFF38BDF8).copy(alpha = 0.35f * pulse), 12f * sc, gPos)
                        drawCircle(Color(0xFFBAE6FD).copy(alpha = 0.85f * pulse), 5f * sc, gPos)
                    }
                }

                if (soil == PlotSoilType.GREENHOUSE) {
                    val hw = 78f * sc
                    val dome = Path().apply {
                        moveTo(centerS.x - hw, centerS.y + 6f * sc)
                        cubicTo(
                            centerS.x - hw, centerS.y - 110f * sc,
                            centerS.x + hw, centerS.y - 110f * sc,
                            centerS.x + hw, centerS.y + 6f * sc
                        )
                        quadraticTo(centerS.x, centerS.y + 34f * sc, centerS.x - hw, centerS.y + 6f * sc)
                        close()
                    }
                    drawPath(dome, Brush.verticalGradient(listOf(Color(0x66FFFFFF), Color(0x28BAE6FD))))
                    drawPath(dome, Color(0xCCFFFFFF), style = Stroke((3.2f * sc).coerceAtLeast(1.5f)))
                }
            }
        }

        // 2j. Living Plump Chickens (scaled up 1.6x, off fences!) & Visible Grazing Cow!
        critters.forEach { cr ->
            drawList += (cr.col + cr.row + 0.24f) to {
                val posW = isoToWorld(cr.col, cr.row)
                val posS = worldToScreen(posW.x, posW.y, size, cam)
                if (cr.isCow) {
                    drawCelCow(posS, 2.35f * sc, cr.facingRight, cr.animTimer, cr.restTimer > 0f)
                } else {
                    drawCelChicken(posS, 2.75f * sc, cr.facingRight, cr.animTimer, cr.restTimer > 0f)
                }
            }
        }

        // 2k. Adorable Chibi Straw-Hat Farmer (higher depth bias so never clipped behind sprouts!)
        drawList += (farmerCol.floatValue + farmerRow.floatValue + 0.38f) to {
            val fW = isoToWorld(farmerCol.floatValue, farmerRow.floatValue)
            val fS = worldToScreen(fW.x, fW.y, size, cam)
            drawCelFarmer(fS, 2.35f * sc, farmerFacingRight.value, t, farmerMoving.value)
        }

        drawList.sortBy { it.first }
        drawList.forEach { it.second.invoke() }

        // 3. In-World Flying Cel-Shaded Crops arcing into the Barn!
        vfx.flyingCrops.forEach { fc ->
            val p = fc.t.coerceIn(0f, 1f)
            val wx = fc.sx + (fc.tx - fc.sx) * p
            val wy = fc.sy + (fc.ty - fc.sy) * p - sin(p * PI.toFloat()) * 210f
            val sPos = worldToScreen(wx, wy, size, cam)
            drawCelCrop(fc.cropId, 3, sPos, 2.0f * sc, 0f, isGolden = false)
        }

        // 4. Particles (water splashes, harvest bursts, emerald weeding sparkles)
        vfx.particles.forEach { pt ->
            val alpha = (1f - pt.age / pt.maxAge).coerceIn(0f, 1f)
            val sPos = worldToScreen(pt.x, pt.y, size, cam)
            drawCircle(pt.color.copy(alpha = alpha), pt.radius * sc, sPos)
        }

        // 5. Atmosphere: Sunlit Butterflies & Warm Sunbeam / Rain / Glowing Fireflies Night Mode!
        if (isNightMode) {
            drawRect(color = Color(0x4E0F1D3A))
            // Re-bloom warm lantern halos above night tint so lights truly shine!
            LANTERN_POSTS.forEach { (lc, lr) ->
                val lW = isoToWorld(lc, lr)
                val lS = worldToScreen(lW.x + 14f, lW.y - 54f, size, cam)
                drawCircle(
                    Brush.radialGradient(listOf(Color(0x66FFB347), Color(0x20FDE047), Color.Transparent), lS, 92f * sc),
                    92f * sc,
                    lS
                )
            }
            for (i in 0 until 20) {
                val fx = size.width * (0.08f + ((i * 73) % 84) / 100f) + sin(t * 1.1f + i) * 18f
                val fy = size.height * (0.18f + ((i * 41) % 64) / 100f) + sin(t * 1.4f + i * 2) * 14f
                val glow = (0.3f + 0.7f * abs(sin(t * 1.8f + i))).coerceIn(0f, 1f)
                drawCircle(Color(0xFFFDE047).copy(alpha = glow * 0.40f), 15f, Offset(fx, fy))
                drawCircle(Color(0xFFFEF9C3).copy(alpha = glow), 3.8f, Offset(fx, fy))
            }
        } else if (state.weather == FarmWeather.RAINY) {
            drawRect(color = Color(0x261E3A5F))
            val rainCycle = (t * 1.25f) % 1f
            for (i in 0 until 38) {
                val seed = abs((i * 1973 + 9277) % 1000) / 1000f
                val rx = ((seed * size.width * 1.25f) - rainCycle * 70f) % (size.width + 60f)
                val ry = (((i * 0.073f + rainCycle) % 1f) * size.height)
                drawLine(Color(0x88BAE6FD), Offset(rx, ry), Offset(rx - 7f, ry + 24f), 2.2f, StrokeCap.Round)
            }
        } else {
            // Warm golden sunlight wash + 5 colorful fluttering butterflies + drifting sakura petals!
            drawRect(
                Brush.linearGradient(
                    listOf(Color(0x28FFF7CC), Color.Transparent),
                    start = Offset.Zero,
                    end = Offset(size.width * 0.80f, size.height * 0.65f)
                )
            )
            val butterflyColors = listOf(Color(0xFFFDE047), Color(0xFFF472B6))
            for (b in 0 until 2) {
                val bc = 5.2f + b * 2.8f + sin(t * (0.42f + b * 0.1f) + b * 2f) * 1.1f
                val br = 5.0f + b * 2.4f + kotlin.math.cos(t * (0.36f + b * 0.08f) + b) * 1.0f
                val bW = isoToWorld(bc, br)
                val bS = worldToScreen(bW.x, bW.y - 55f + sin(t * 4f + b) * 12f, size, cam)
                drawCelButterfly(bS, 1.55f * sc, t * 14f + b * 2.1f, butterflyColors[b])
            }
            for (i in 0 until 10) {
                val px = ((i * 137f + t * 22f) % (size.width + 40f)) - 20f
                val py = ((i * 211f + t * 18f) % (size.height + 40f)) - 20f
                drawCircle(Color(0x99FBCFE8), 4.2f, Offset(px + sin(t * 2f + i) * 8f, py))
            }
        }

        // 6. Floating In-World Callout Texts
        vfx.callouts.forEach { c ->
            val alpha = (1f - (c.age / c.maxAge) * (c.age / c.maxAge)).coerceIn(0f, 1f)
            val sPos = worldToScreen(c.x, c.y, size, cam)
            calloutPaint.textSize = 13.5f * density
            val tw = calloutPaint.measureText(c.text)
            val padX = 10f * density
            val pillH = 24f * density
            drawRoundRect(
                color = Color.White.copy(alpha = 0.94f * alpha),
                topLeft = Offset(sPos.x - tw / 2f - padX, sPos.y - pillH / 2f),
                size = Size(tw + padX * 2f, pillH),
                cornerRadius = CornerRadius(pillH / 2f, pillH / 2f)
            )
            drawIntoCanvas { canvas ->
                calloutPaint.color = c.color
                calloutPaint.alpha = (alpha * 255).toInt()
                canvas.nativeCanvas.drawText(c.text, sPos.x, sPos.y + 4.5f * density, calloutPaint)
            }
        }
    }
}

private fun DrawScope.drawDiegeticBadge(center: Offset, accent: Color, bg: Color, sc: Float) {
    drawCircle(Color(0x2B0F172A), radius = 25f * sc, center = Offset(center.x, center.y + 4f * sc))
    drawCircle(Color(0xFF2B2320), radius = 24f * sc, center = center)
    drawCircle(bg, radius = 21f * sc, center = center)
    drawCircle(accent, radius = 10.5f * sc, center = center)
}
