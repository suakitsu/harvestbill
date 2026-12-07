package com.pocket.autoledger.farm.ui

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.pocket.autoledger.R

/**
 * Loads Kenney Sketch Town + Sketch Town Expansion (CC0) crisp 256x352 2.5D Isometric tiles
 * for buildings, roofs, windmill tower, wooden fences, soil furrows, wishing well, pines & rocks.
 * Ground meadow, footpaths, river & wooden arch bridge render seamlessly in isometric world space.
 */
class FarmAssetAtlas(
    val rocksGrassN: ImageBitmap,
    val rocksGrassE: ImageBitmap,
    val treeSingle: ImageBitmap,
    val treeMultiple: ImageBitmap,
    val treePine: ImageBitmap,
    val treePineLarge: ImageBitmap,
    val buildingDoorBeigeE: ImageBitmap,
    val buildingWindowsBeigeS: ImageBitmap,
    val buildingStackBeigeE: ImageBitmap,
    val buildingDoorBarnE: ImageBitmap,
    val buildingWindowBarnE: ImageBitmap,
    val castleTowerBaseN: ImageBitmap,
    val castleTowerTopN: ImageBitmap,
    val balconyWoodE: ImageBitmap,
    val roofGableGreenN: ImageBitmap,
    val roofGablePurpleN: ImageBitmap,
    val roofPointGreenN: ImageBitmap,
    val roofRoundBrownN: ImageBitmap,
    val roofSlantGreenN: ImageBitmap,
    val roofSlantPurpleN: ImageBitmap,
    val structureHighN: ImageBitmap,
    val structureArchE: ImageBitmap,
    val furrowE: ImageBitmap,
    val furrowWheatE: ImageBitmap,
    val fenceWoodN: ImageBitmap,
    val fenceWoodE: ImageBitmap,
    val fenceCornerN: ImageBitmap,
    val fenceCornerE: ImageBitmap,
    val fenceCornerS: ImageBitmap,
    val fenceCornerW: ImageBitmap,
    val wellS: ImageBitmap
) {
    companion object {
        const val TILE_W = 256f
        const val TILE_H = 352f
        const val ANCHOR_X = 128f
        const val ANCHOR_Y = 183f

        // Pixel-verified seamless Sketch Town isometric step vectors
        const val ISO_DX = 110f
        const val ISO_DY = 50f
        const val ISO_DZ = 110f

        const val GRID_SIZE = 18
        const val FARM_START_COL = 5
        const val FARM_START_ROW = 5
        const val FARM_GRID_DIM = 5
        const val RIVER_ROW = 12

        fun load(context: Context): FarmAssetAtlas {
            val res = context.resources
            val opts = BitmapFactory.Options().apply { inScaled = false }
            fun bmp(id: Int): ImageBitmap = BitmapFactory.decodeResource(res, id, opts).asImageBitmap()

            return FarmAssetAtlas(
                rocksGrassN = bmp(R.drawable.farm_st_rocks_grass_n),
                rocksGrassE = bmp(R.drawable.farm_st_rocks_grass_e),
                treeSingle = bmp(R.drawable.farm_st_tree_single_n),
                treeMultiple = bmp(R.drawable.farm_st_tree_multiple_n),
                treePine = bmp(R.drawable.farm_st_tree_pine_n),
                treePineLarge = bmp(R.drawable.farm_st_tree_pinelarge_n),
                buildingDoorBeigeE = bmp(R.drawable.farm_st_building_doorwindowsbeige_e),
                buildingWindowsBeigeS = bmp(R.drawable.farm_st_building_windowsbeige_s),
                buildingStackBeigeE = bmp(R.drawable.farm_st_building_stackbeige_e),
                buildingDoorBarnE = bmp(R.drawable.farm_st_building_door_e),
                buildingWindowBarnE = bmp(R.drawable.farm_st_building_window_e),
                castleTowerBaseN = bmp(R.drawable.farm_st_castle_towerbrownbase_n),
                castleTowerTopN = bmp(R.drawable.farm_st_castle_towerbrowntop_n),
                balconyWoodE = bmp(R.drawable.farm_st_balcony_wood_e),
                roofGableGreenN = bmp(R.drawable.farm_st_roof_gablegreen_n),
                roofGablePurpleN = bmp(R.drawable.farm_st_roof_gablepurple_n),
                roofPointGreenN = bmp(R.drawable.farm_st_roof_pointgreen_n),
                roofRoundBrownN = bmp(R.drawable.farm_st_roof_roundbrown_n),
                roofSlantGreenN = bmp(R.drawable.farm_st_roof_slantgreen_n),
                roofSlantPurpleN = bmp(R.drawable.farm_st_roof_slantpurple_n),
                structureHighN = bmp(R.drawable.farm_st_structure_high_n),
                structureArchE = bmp(R.drawable.farm_st_structure_arch_e),
                furrowE = bmp(R.drawable.farm_st_furrow_e),
                furrowWheatE = bmp(R.drawable.farm_st_furrow_cropwheat_e),
                fenceWoodN = bmp(R.drawable.farm_st_fence_wood_n),
                fenceWoodE = bmp(R.drawable.farm_st_fence_wood_e),
                fenceCornerN = bmp(R.drawable.farm_st_fence_woodcorner_n),
                fenceCornerE = bmp(R.drawable.farm_st_fence_woodcorner_e),
                fenceCornerS = bmp(R.drawable.farm_st_fence_woodcorner_s),
                fenceCornerW = bmp(R.drawable.farm_st_fence_woodcorner_w),
                wellS = bmp(R.drawable.farm_st_well_s)
            )
        }
    }
}

@Composable
fun rememberFarmAssetAtlas(): FarmAssetAtlas {
    val context = LocalContext.current
    return remember(context) { FarmAssetAtlas.load(context) }
}
