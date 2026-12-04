package com.pocket.autoledger.farm.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.pocket.autoledger.R
import com.pocket.autoledger.farm.engine.PlotGrowthState
import com.pocket.autoledger.farm.model.PlotSoilType
import kotlin.math.abs

/**
 * Holds decoded LPC open-source pixel art sheets (inScaled = false) plus pre-cropped
 * seamless architectural textures for true 2.5D isometric projected buildings & spacious 26x26 world.
 */
class FarmAssetAtlas(
    val terrainRaw: Bitmap,
    val plowedRaw: Bitmap,
    val cottageWallTex: Bitmap,
    val barnWallTex: Bitmap,
    val goldenRoofTex: Bitmap,
    val brownRoofTex: Bitmap,
    val stoneWallTex: Bitmap,
    val woodPlankTex: Bitmap,
    val crops: ImageBitmap,
    val trees: ImageBitmap,
    val props: ImageBitmap,
    val village: ImageBitmap,
    val wheat: ImageBitmap
) {
    companion object {
        const val GRID_N = 26
        const val CELL_PX = 32
        const val MAP_PX = GRID_N * CELL_PX // 832x832 spacious estate core
        const val FARM_START_COL = 11       // Central 3x3 plots at cols 11..13, rows 11..13
        const val FARM_START_ROW = 11
        const val STREAM_ROW = 16           // Scenic sparkling stream running along row 16

        fun load(context: Context): FarmAssetAtlas {
            val res = context.resources
            val opts = BitmapFactory.Options().apply { inScaled = false }
            fun decode(id: Int): Bitmap = BitmapFactory.decodeResource(res, id, opts)

            val terrainRaw = decode(R.drawable.farm_lpc_terrain)
            val plowedRaw = decode(R.drawable.farm_lpc_plowed)
            val cottageRaw = decode(R.drawable.farm_lpc_cottage)
            val roofRaw = decode(R.drawable.farm_lpc_roof)
            val propsRaw = decode(R.drawable.farm_lpc_props)

            val cottageWallTex = Bitmap.createBitmap(cottageRaw, 288, 128, 96, 96)
            val barnWallTex = Bitmap.createBitmap(cottageRaw, 96, 0, 96, 96)
            val stoneWallTex = Bitmap.createBitmap(cottageRaw, 288, 256, 96, 96)
            val goldenRoofTex = Bitmap.createBitmap(roofRaw, 0, 160, 96, 64)
            val brownRoofTex = Bitmap.createBitmap(roofRaw, 0, 384, 96, 64)
            val woodPlankTex = Bitmap.createBitmap(propsRaw, 480, 112, 32, 64)

            return FarmAssetAtlas(
                terrainRaw = terrainRaw,
                plowedRaw = plowedRaw,
                cottageWallTex = cottageWallTex,
                barnWallTex = barnWallTex,
                goldenRoofTex = goldenRoofTex,
                brownRoofTex = brownRoofTex,
                stoneWallTex = stoneWallTex,
                woodPlankTex = woodPlankTex,
                crops = decode(R.drawable.farm_lpc_crops).asImageBitmap(),
                trees = decode(R.drawable.farm_lpc_trees).asImageBitmap(),
                props = propsRaw.asImageBitmap(),
                village = decode(R.drawable.farm_lpc_village).asImageBitmap(),
                wheat = decode(R.drawable.farm_lpc_wheat).asImageBitmap()
            )
        }
    }

    /**
     * Builds a 192x192 seamless tileable LPC meadow patch for infinite full-bleed world backdrop.
     */
    fun buildSeamlessMeadowTile(): Bitmap {
        val tileSize = 6 * CELL_PX
        val out = Bitmap.createBitmap(tileSize, tileSize, Bitmap.Config.ARGB_8888)
        val c = AndroidCanvas(out)
        val p = Paint().apply { isFilterBitmap = false; isAntiAlias = false }
        val grassCoords = arrayOf(288 to 1856, 320 to 1856, 352 to 1856)
        val flowerCoords = arrayOf(608 to 1824, 640 to 1824, 672 to 1824)
        for (r in 0 until 6) {
            for (col in 0 until 6) {
                val h = abs((col * 73856093) xor (r * 19349663)) % 100
                val g = grassCoords[h % 3]
                val dx = col * CELL_PX
                val dy = r * CELL_PX
                c.drawBitmap(terrainRaw, Rect(g.first, g.second, g.first + 32, g.second + 32), Rect(dx, dy, dx + 32, dy + 32), p)
                if (h > 84) {
                    val fl = flowerCoords[h % 3]
                    c.drawBitmap(terrainRaw, Rect(fl.first, fl.second, fl.first + 32, fl.second + 32), Rect(dx, dy, dx + 32, dy + 32), p)
                }
            }
        }
        return out
    }

    /**
     * Builds a 96x32 seamless water strip so the stream extends infinitely across the 2.5D world.
     */
    fun buildSeamlessStreamStrip(): Bitmap {
        val out = Bitmap.createBitmap(3 * CELL_PX, CELL_PX, Bitmap.Config.ARGB_8888)
        val c = AndroidCanvas(out)
        val p = Paint().apply { isFilterBitmap = false; isAntiAlias = false }
        val glaze = Paint().apply { style = Paint.Style.FILL; isAntiAlias = false }
        val waterCoords = arrayOf(288 to 1920, 320 to 1920, 352 to 1920)
        for (col in 0 until 3) {
            val w = waterCoords[col]
            val dx = col * CELL_PX
            c.drawBitmap(terrainRaw, Rect(w.first, w.second, w.first + 32, w.second + 32), Rect(dx, 0, dx + 32, 32), p)
            glaze.color = 0x3A1E3A5F
            c.drawRect(dx.toFloat(), 0f, (dx + 32).toFloat(), 3f, glaze)
            glaze.color = 0x33FFFFFF
            c.drawRect(dx.toFloat(), 28f, (dx + 32).toFloat(), 31f, glaze)
        }
        return out
    }

    /**
     * Renders the spacious 26x26 LPC estate ground map with clean connected stone avenues
     * and organic autotiled plowed soil beds.
     */
    fun buildGroundBitmap(plots: List<PlotGrowthState>): ImageBitmap {
        val out = Bitmap.createBitmap(MAP_PX, MAP_PX, Bitmap.Config.ARGB_8888)
        val c = AndroidCanvas(out)
        val bmpPaint = Paint().apply { isFilterBitmap = false; isAntiAlias = false }
        val glazePaint = Paint().apply { style = Paint.Style.FILL; isAntiAlias = false }
        val subtleFurrow = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
            color = 0x1E2A160B
            isAntiAlias = false
        }

        val grassCoords = arrayOf(288 to 1856, 320 to 1856, 352 to 1856)
        val flowerCoords = arrayOf(608 to 1824, 640 to 1824, 672 to 1824)
        val stoneCoords = arrayOf(288 to 1824, 320 to 1824, 352 to 1824)
        val cobbleCoords = arrayOf(384 to 1824, 416 to 1824, 448 to 1824)
        val waterCoords = arrayOf(288 to 1920, 320 to 1920, 352 to 1920)

        fun blit(src: Bitmap, sx: Int, sy: Int, dx: Int, dy: Int, alpha: Int = 255) {
            bmpPaint.alpha = alpha
            c.drawBitmap(
                src,
                Rect(sx, sy, sx + 32, sy + 32),
                Rect(dx, dy, dx + 32, dy + 32),
                bmpPaint
            )
            bmpPaint.alpha = 255
        }

        for (row in 0 until GRID_N) {
            for (col in 0 until GRID_N) {
                val h = abs((col * 73856093) xor (row * 19349663)) % 100
                val dx = col * CELL_PX
                val dy = row * CELL_PX

                if (row == STREAM_ROW) {
                    val w = waterCoords[h % 3]
                    blit(terrainRaw, w.first, w.second, dx, dy)
                    glazePaint.color = 0x3A1E3A5F
                    c.drawRect(dx.toFloat(), dy.toFloat(), (dx + 32).toFloat(), (dy + 3).toFloat(), glazePaint)
                    glazePaint.color = 0x33FFFFFF
                    c.drawRect(dx.toFloat(), (dy + 28).toFloat(), (dx + 32).toFloat(), (dy + 31).toFloat(), glazePaint)
                    continue
                }

                val g = grassCoords[h % 3]
                blit(terrainRaw, g.first, g.second, dx, dy)

                // Cleanly connected stone walkways meeting the wooden bridge at (col 12, row 16) flush!
                val isBridgeSpine = (col == 12 && (row in 14..15 || row in 17..18))
                val isNorthPath = (row == 10 && col in 9..13) || (col == 13 && row in 8..10)
                val isEastPath = (row == 12 && col in 14..15)
                val isSouthRiverside = (row == 18 && col in 12..16)
                val isWishPlaza = col in 13..15 && row in 7..8

                when {
                    isWishPlaza -> {
                        val st = stoneCoords[h % 3]
                        blit(terrainRaw, st.first, st.second, dx, dy, alpha = 215)
                    }
                    isBridgeSpine || isNorthPath || isEastPath || isSouthRiverside -> {
                        val cb = cobbleCoords[h % 3]
                        blit(terrainRaw, cb.first, cb.second, dx, dy, alpha = 195)
                    }
                    else -> {
                        val inFarmCore = col in FARM_START_COL..(FARM_START_COL + 2) &&
                            row in FARM_START_ROW..(FARM_START_ROW + 2)
                        if (!inFarmCore && h > 80) {
                            val fl = flowerCoords[h % 3]
                            blit(terrainRaw, fl.first, fl.second, dx, dy)
                        }
                    }
                }
            }
        }

        // Central 3x3 autotiled LPC plowed soil beds (cols 11..13, rows 11..13)
        val plotByIdx = plots.associateBy { it.plot.plotIndex }
        for (idx in 0 until 9) {
            val localCol = idx % 3
            val localRow = idx / 3
            val gc = FARM_START_COL + localCol
            val gr = FARM_START_ROW + localRow
            val dx = gc * CELL_PX
            val dy = gr * CELL_PX

            val sx = localCol * 32
            val sy = (2 + localRow) * 32
            blit(plowedRaw, sx, sy, dx, dy)

            val ps = plotByIdx[idx]
            val soil = PlotSoilType.fromName(ps?.plot?.soilType ?: PlotSoilType.NORMAL.name)
            if (soil != PlotSoilType.NORMAL) {
                glazePaint.color = 0x452A160B
                c.drawRect((dx + 2).toFloat(), (dy + 2).toFloat(), (dx + 30).toFloat(), (dy + 30).toFloat(), glazePaint)
            }
            if (ps?.isWateredRecently == true) {
                glazePaint.color = 0x48261307
                c.drawRect((dx + 2).toFloat(), (dy + 2).toFloat(), (dx + 30).toFloat(), (dy + 30).toFloat(), glazePaint)
            }
            c.drawRect(dx + 0.5f, dy + 0.5f, dx + 31.5f, dy + 31.5f, subtleFurrow)
        }

        return out.asImageBitmap()
    }
}

@Composable
fun rememberFarmAssetAtlas(): FarmAssetAtlas {
    val context = LocalContext.current
    return remember(context) { FarmAssetAtlas.load(context) }
}
