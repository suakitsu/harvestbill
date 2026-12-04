package com.pocket.autoledger.farm.ui

import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure 4-directional BFS grid pathfinder for the 2.5D estate farmer.
 * Strictly blocks river water (except the wooden arch bridge at (7, 12)),
 * wooden fence rails (except the 3 open gates at (7, 4), (10, 7), (7, 10)),
 * and solid building footprints so the farmer naturally walks through gates and over the bridge.
 */
object FarmPathfinder {

    private const val MIN_BOUND = -2
    private const val MAX_BOUND = 18

    private val SOLID_BUILDINGS: Set<Pair<Int, Int>> = setOf(
        2 to 1, 3 to 1,   // Farmhouse
        10 to 1,          // Wish Tree sanctuary trunk
        13 to 5,          // Windmill Silo Tower
        13 to 7, 14 to 7, // Rustic Barn
        4 to 14, 5 to 14, // Farmers' Market Stall
        10 to 14          // Wishing Well
    )

    fun isRiverBlocked(col: Int, row: Int): Boolean =
        row == FarmAssetAtlas.RIVER_ROW && col != 7

    fun isFenceBlocked(col: Int, row: Int): Boolean {
        val onTop = row == 4 && col in 4..10 && col != 7
        val onBottom = row == 10 && col in 4..10 && col != 7
        val onLeft = col == 4 && row in 4..10
        val onRight = col == 10 && row in 4..10 && row != 7
        return onTop || onBottom || onLeft || onRight
    }

    fun isWalkable(col: Int, row: Int): Boolean {
        if (col !in MIN_BOUND..MAX_BOUND || row !in MIN_BOUND..MAX_BOUND) return false
        if (isRiverBlocked(col, row)) return false
        if (isFenceBlocked(col, row)) return false
        if ((col to row) in SOLID_BUILDINGS) return false
        return true
    }

    fun nearestWalkable(col: Int, row: Int): Pair<Int, Int> {
        val clampedC = col.coerceIn(MIN_BOUND, MAX_BOUND)
        val clampedR = row.coerceIn(MIN_BOUND, MAX_BOUND)
        if (isWalkable(clampedC, clampedR)) return clampedC to clampedR
        // Spiral outward to find closest walkable tile (e.g. front courtyard tile beside a building)
        for (radius in 1..4) {
            var best: Pair<Int, Int>? = null
            var bestDist = Int.MAX_VALUE
            for (dr in -radius..radius) {
                for (dc in -radius..radius) {
                    val nc = clampedC + dc
                    val nr = clampedR + dr
                    if (isWalkable(nc, nr)) {
                        val d = abs(dc) + abs(dr)
                        // Prefer southern front side (+dr) on ties so farmer approaches front doors
                        val tieBreak = if (dr > 0) 0 else 1
                        val score = d * 10 + tieBreak
                        if (score < bestDist) {
                            bestDist = score
                            best = nc to nr
                        }
                    }
                }
            }
            if (best != null) return best
        }
        return 7 to 10
    }

    /**
     * Computes a 4-connected obstacle-free waypoint path from (startCol, startRow) to (goalCol, goalRow).
     * Never crosses fences or river water (always routes through the 3 open fence gates and wooden bridge).
     */
    fun findPath(
        startCol: Float,
        startRow: Float,
        goalCol: Int,
        goalRow: Int
    ): List<Pair<Float, Float>> {
        val start = nearestWalkable(startCol.roundToInt(), startRow.roundToInt())
        val goal = nearestWalkable(goalCol, goalRow)
        if (start == goal) return listOf(goal.first.toFloat() to goal.second.toFloat())

        val queue = ArrayDeque<Pair<Int, Int>>()
        val parent = HashMap<Pair<Int, Int>, Pair<Int, Int>>()
        val visited = HashSet<Pair<Int, Int>>()
        queue.add(start)
        visited.add(start)

        val dirs = arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
        var found = false
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur == goal) {
                found = true
                break
            }
            for ((dc, dr) in dirs) {
                val next = (cur.first + dc) to (cur.second + dr)
                if (next !in visited && isWalkable(next.first, next.second)) {
                    visited.add(next)
                    parent[next] = cur
                    queue.addLast(next)
                }
            }
        }
        if (!found) return emptyList()

        val rev = ArrayList<Pair<Float, Float>>()
        var cur: Pair<Int, Int>? = goal
        while (cur != null && cur != start) {
            rev.add(cur.first.toFloat() to cur.second.toFloat())
            cur = parent[cur]
        }
        rev.reverse()
        return rev
    }
}
