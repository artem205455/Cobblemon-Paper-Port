package com.cobblemon.paper.engine.movement

import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Terrain queries used by the server-side follower navigation. Coordinates
 * are block coordinates; chunk-loaded checks prevent navigation from forcing
 * chunks to load.
 */
interface FollowerTerrain {
    fun isSolid(x: Int, y: Int, z: Int): Boolean
    fun isWater(x: Int, y: Int, z: Int): Boolean
    fun isLava(x: Int, y: Int, z: Int): Boolean
    fun isHazard(x: Int, y: Int, z: Int): Boolean = false
    fun isPassable(x: Int, y: Int, z: Int): Boolean = !isSolid(x, y, z) && !isHazard(x, y, z)
    fun isSaccharineLeaves(x: Int, y: Int, z: Int): Boolean = false
    fun isChunkLoaded(x: Int, z: Int): Boolean = true
    fun minY(): Int = -64
    fun maxY(): Int = 320
}

data class BlockPosition(val x: Int, val y: Int, val z: Int)

data class MoveNode(val x: Int, val y: Int, val z: Int, val medium: MoveMedium) {
    val position: BlockPosition get() = BlockPosition(x, y, z)
}

/**
 * Placement and node validation rules shared by pathfinding, release and
 * teleporting. A node is a block position containing the Pokémon's feet.
 */
object FollowerPlacement {
    fun isColumnClear(terrain: FollowerTerrain, profile: MoveProfile, x: Int, y: Int, z: Int): Boolean {
        val minY = terrain.minY()
        val maxY = terrain.maxY()
        if (y < minY || y >= maxY) return false
        if (!terrain.isChunkLoaded(x, z)) return false
        for (dy in 0 until profile.bodyBlocks) {
            val cy = y + dy
            if (cy >= maxY) return false
            val leaves = profile.passThroughSaccharineLeaves && terrain.isSaccharineLeaves(x, cy, z)
            if ((terrain.isSolid(x, cy, z) && !leaves) || terrain.isHazard(x, cy, z)) return false
            if (terrain.isLava(x, cy, z) && !profile.canSwimInLava && !profile.canWalkOnLava) return false
            if (terrain.isWater(x, cy, z) && !profile.canSwimInWater && !profile.canWalkOnWater) return false
        }
        return true
    }

    /**
     * Returns the movement medium for a node or null when the Pokémon cannot
     * stand, swim, float or hover at this position.
     */
    fun supportMedium(
        profile: MoveProfile,
        terrain: FollowerTerrain,
        x: Int,
        y: Int,
        z: Int,
    ): MoveMedium? {
        if (!isColumnClear(terrain, profile, x, y, z)) return null
        if (terrain.isWater(x, y, z)) {
            return if (profile.canSwimInWater || profile.canWalkOnWater) MoveMedium.WATER else null
        }
        if (terrain.isLava(x, y, z)) {
            return if (profile.canSwimInLava || profile.canWalkOnLava) MoveMedium.LAVA else null
        }
        if (terrain.isWater(x, y - 1, z) && profile.canWalkOnWater) return MoveMedium.WATER
        if (terrain.isLava(x, y - 1, z) && profile.canWalkOnLava) return MoveMedium.LAVA
        if (terrain.isSolid(x, y - 1, z) && !terrain.isHazard(x, y - 1, z)) {
            return when {
                profile.canWalk -> MoveMedium.LAND
                profile.canFly -> MoveMedium.AIR
                else -> null
            }
        }
        return if (profile.canFly) MoveMedium.AIR else null
    }

    fun nearestNode(
        terrain: FollowerTerrain,
        profile: MoveProfile,
        x: Double,
        y: Double,
        z: Double,
        verticalRange: Int = 2,
    ): MoveNode? {
        val bx = floor(x).toInt()
        val by = floor(y).toInt()
        val bz = floor(z).toInt()
        val offsets = mutableListOf<Int>()
        offsets.add(0)
        for (dy in 1..verticalRange.coerceAtLeast(0)) {
            offsets.add(-dy)
            offsets.add(dy)
        }
        for (dy in offsets) {
            val cy = by + dy
            val medium = supportMedium(profile, terrain, bx, cy, bz) ?: continue
            return MoveNode(bx, cy, bz, medium)
        }
        return null
    }

    fun findStandableY(
        terrain: FollowerTerrain,
        profile: MoveProfile,
        x: Int,
        z: Int,
        hintY: Int,
        maxUp: Int = 2,
        maxDown: Int = 6,
    ): Int? {
        if (!terrain.isChunkLoaded(x, z)) return null
        val minY = terrain.minY()
        val maxY = terrain.maxY() - 1
        for (dy in 0..maxUp.coerceAtLeast(0)) {
            val y = hintY + dy
            if (y < minY || y > maxY) continue
            if (supportMedium(profile, terrain, x, y, z) != null) return y
        }
        for (dy in 1..maxDown.coerceAtLeast(0)) {
            val y = hintY - dy
            if (y < minY || y > maxY) continue
            if (supportMedium(profile, terrain, x, y, z) != null) return y
        }
        return null
    }

    /**
     * Searches outward from the center for a valid position. The center is
     * skipped for teleporting so the follower does not materialise inside its
     * owner; path goals may include it.
     */
    fun findSafeSpot(
        profile: MoveProfile,
        terrain: FollowerTerrain,
        centerX: Double,
        centerY: Double,
        centerZ: Double,
        radius: Int = 3,
        verticalRange: Int = 6,
        includeCenter: Boolean = false,
        preferAir: Boolean = false,
    ): MoveNode? {
        val cx = floor(centerX).toInt()
        val cy = floor(centerY).toInt()
        val cz = floor(centerZ).toInt()
        val offsets = mutableListOf<Pair<Int, Int>>()
        val r = radius.coerceAtLeast(0)
        for (dx in -r..r) {
            for (dz in -r..r) {
                if (dx * dx + dz * dz > r * r) continue
                if (!includeCenter && dx == 0 && dz == 0) continue
                offsets.add(dx to dz)
            }
        }
        offsets.sortWith(
            compareBy<Pair<Int, Int>> { it.first * it.first + it.second * it.second }
                .thenBy { abs(it.first) }
                .thenBy { it.first }
                .thenBy { it.second },
        )
        for ((dx, dz) in offsets) {
            val x = cx + dx
            val z = cz + dz
            if (!terrain.isChunkLoaded(x, z)) continue
            if (preferAir && profile.canFly) {
                for (dy in intArrayOf(0, 1, -1, 2, -2)) {
                    val y = cy + dy
                    val medium = supportMedium(profile, terrain, x, y, z) ?: continue
                    if (medium == MoveMedium.AIR) return MoveNode(x, y, z, medium)
                }
            }
            val y = findStandableY(terrain, profile, x, z, cy, maxUp = 2, maxDown = verticalRange) ?: continue
            val medium = supportMedium(profile, terrain, x, y, z) ?: continue
            return MoveNode(x, y, z, medium)
        }
        return null
    }

    /** Finds a send-out spot in front of the player, then falls back around them. */
    fun findReleaseSpot(
        profile: MoveProfile,
        terrain: FollowerTerrain,
        centerX: Double,
        centerY: Double,
        centerZ: Double,
        yawDegrees: Float,
        distance: Double = 3.0,
        ownerOnGround: Boolean = true,
    ): MoveNode? {
        val cy = floor(centerY).toInt()
        val yaw = Math.toRadians(yawDegrees.toDouble())
        val lookX = -sin(yaw)
        val lookZ = cos(yaw)
        val rightX = -cos(yaw)
        val rightZ = -sin(yaw)
        val candidates = mutableListOf<Pair<Int, Int>>()
        val distances = listOf(distance, distance - 1.0, distance + 1.0, 1.0, distance + 2.0)
        val laterals = listOf(0.0, 1.0, -1.0, 2.0, -2.0)
        for (d in distances) {
            if (d < 0.5) continue
            for (lateral in laterals) {
                val x = floor(centerX + lookX * d + rightX * lateral).toInt()
                val z = floor(centerZ + lookZ * d + rightZ * lateral).toInt()
                candidates.add(x to z)
            }
        }
        val preferAir = profile.canFly && !ownerOnGround
        for ((x, z) in candidates) {
            if (!terrain.isChunkLoaded(x, z)) continue
            if (preferAir) {
                for (dy in intArrayOf(0, 1, -1)) {
                    val y = cy + dy
                    val medium = supportMedium(profile, terrain, x, y, z) ?: continue
                    if (medium == MoveMedium.AIR) return MoveNode(x, y, z, medium)
                }
            }
            val y = findStandableY(terrain, profile, x, z, cy, maxUp = 1, maxDown = 4) ?: continue
            val medium = supportMedium(profile, terrain, x, y, z) ?: continue
            return MoveNode(x, y, z, medium)
        }
        return findSafeSpot(
            profile,
            terrain,
            centerX,
            centerY,
            centerZ,
            radius = 3,
            verticalRange = 4,
            includeCenter = false,
            preferAir = preferAir,
        )
    }

    fun findFollowGoal(
        profile: MoveProfile,
        terrain: FollowerTerrain,
        ownerX: Double,
        ownerY: Double,
        ownerZ: Double,
        ownerOnGround: Boolean,
        completionRange: Double,
    ): MoveNode? {
        val radius = completionRange.toInt().coerceIn(1, 4)
        val preferAir = profile.canFly && !ownerOnGround
        val near = findSafeSpot(
            profile,
            terrain,
            ownerX,
            ownerY,
            ownerZ,
            radius = radius,
            verticalRange = 8,
            includeCenter = true,
            preferAir = preferAir,
        )
        if (near != null) return near
        return findSafeSpot(
            profile,
            terrain,
            ownerX,
            ownerY,
            ownerZ,
            radius = radius + 2,
            verticalRange = 16,
            includeCenter = true,
            preferAir = preferAir,
        )
    }
}

/**
 * Bounded A* pathfinder with step-up, bounded drops, water/lava swimming,
 * flying/hovering and hazard avoidance. It mirrors the surface movement that
 * the original `OmniPathNavigation` / `PokemonMoveControl` perform while
 * staying deterministic and cheap enough for a handful of followers.
 */
class FollowerPathfinder(
    private val terrain: FollowerTerrain,
    private val profile: MoveProfile,
) {
    private data class Record(val pos: BlockPosition, val f: Double)

    fun findPath(
        start: BlockPosition,
        goal: BlockPosition,
        maxNodes: Int = 600,
    ): List<MoveNode>? {
        val startNode = FollowerPlacement.nearestNode(
            terrain,
            profile,
            start.x + 0.5,
            start.y.toDouble(),
            start.z + 0.5,
            3,
        ) ?: return null
        val goalMedium = FollowerPlacement.supportMedium(profile, terrain, goal.x, goal.y, goal.z) ?: return null
        val startPos = startNode.position
        val goalPos = goal
        if (startPos == goalPos) return emptyList()

        val open = PriorityQueue(compareBy<Record> { it.f })
        val gScore = HashMap<BlockPosition, Double>()
        val cameFrom = HashMap<BlockPosition, BlockPosition>()
        val mediums = HashMap<BlockPosition, MoveMedium>()
        gScore[startPos] = 0.0
        mediums[startPos] = startNode.medium
        open.add(Record(startPos, heuristic(startPos, goalPos)))
        var expanded = 0
        var found = false
        while (open.isNotEmpty() && expanded < maxNodes) {
            val current = open.poll().pos
            expanded++
            if (current == goalPos) {
                found = true
                break
            }
            val currentG = gScore[current] ?: continue
            val currentMedium = mediums[current] ?: continue
            for ((next, stepCost, medium) in neighbors(current, currentMedium)) {
                val tentative = currentG + stepCost
                val known = gScore[next]
                if (known != null && tentative >= known) continue
                gScore[next] = tentative
                cameFrom[next] = current
                mediums[next] = medium
                open.add(Record(next, tentative + heuristic(next, goalPos)))
            }
        }
        if (!found) return null
        val reversed = mutableListOf<MoveNode>()
        var cursor: BlockPosition? = goalPos
        while (cursor != null && cursor != startPos) {
            val position = cursor
            reversed.add(MoveNode(position.x, position.y, position.z, mediums[position] ?: goalMedium))
            cursor = cameFrom[position]
        }
        if (cursor != startPos) return null
        reversed.reverse()
        return reversed
    }

    private fun neighbors(
        current: BlockPosition,
        currentMedium: MoveMedium,
    ): List<Triple<BlockPosition, Double, MoveMedium>> {
        val result = mutableListOf<Triple<BlockPosition, Double, MoveMedium>>()
        for (direction in DIRECTIONS) {
            val dx = direction[0]
            val dz = direction[1]
            val nx = current.x + dx
            val nz = current.z + dz
            if (!terrain.isChunkLoaded(nx, nz)) continue
            val diagonal = dx != 0 && dz != 0
            val horizontalCost = if (diagonal) DIAGONAL_COST else 1.0
            addCandidate(result, current, nx, current.y, nz, horizontalCost, diagonal, dx, dz)
            if ((profile.canWalk || profile.canSwimInWater || profile.canSwimInLava) &&
                profile.stepHeight >= 0.5
            ) {
                addCandidate(result, current, nx, current.y + 1, nz, horizontalCost + 0.4, diagonal, dx, dz)
            }
            for (drop in 1..MAX_DROP) {
                val ny = current.y - drop
                if (ny < terrain.minY()) break
                if (!dropColumnClear(current, nx, ny, nz)) break
                val before = result.size
                addCandidate(result, current, nx, ny, nz, horizontalCost + drop * 0.3, diagonal, dx, dz)
                if (result.size > before) break
            }
        }
        if (profile.canFly) {
            for (dy in intArrayOf(1, -1)) {
                val ny = current.y + dy
                val medium = FollowerPlacement.supportMedium(profile, terrain, current.x, ny, current.z) ?: continue
                if (medium == MoveMedium.AIR || medium == MoveMedium.WATER || medium == MoveMedium.LAVA) {
                    result.add(Triple(BlockPosition(current.x, ny, current.z), 1.0 + AIR_EXTRA_COST, medium))
                } else if (medium == MoveMedium.LAND) {
                    result.add(Triple(BlockPosition(current.x, ny, current.z), 1.0, medium))
                }
            }
        }
        val swims = (currentMedium == MoveMedium.WATER && profile.canSwimInWater) ||
            (currentMedium == MoveMedium.LAVA && profile.canSwimInLava)
        if (swims) {
            for (dy in intArrayOf(1, -1)) {
                val ny = current.y + dy
                val water = terrain.isWater(current.x, ny, current.z)
                val lava = terrain.isLava(current.x, ny, current.z)
                val medium = when {
                    currentMedium == MoveMedium.WATER && water -> MoveMedium.WATER
                    currentMedium == MoveMedium.LAVA && lava -> MoveMedium.LAVA
                    else -> null
                } ?: continue
                if (!FollowerPlacement.isColumnClear(terrain, profile, current.x, ny, current.z)) continue
                result.add(Triple(BlockPosition(current.x, ny, current.z), 0.6, medium))
            }
        }
        return result
    }

    private fun addCandidate(
        result: MutableList<Triple<BlockPosition, Double, MoveMedium>>,
        current: BlockPosition,
        nx: Int,
        ny: Int,
        nz: Int,
        baseCost: Double,
        diagonal: Boolean,
        dx: Int,
        dz: Int,
    ) {
        if (ny < terrain.minY() || ny >= terrain.maxY()) return
        if (!terrain.isChunkLoaded(nx, nz)) return
        if (!FollowerPlacement.isColumnClear(terrain, profile, nx, ny, nz)) return
        if (diagonal) {
            val sideA = FollowerPlacement.isColumnClear(
                terrain, profile, current.x + dx, current.y, current.z,
            ) || FollowerPlacement.isColumnClear(
                terrain, profile, current.x + dx, ny, current.z,
            )
            val sideB = FollowerPlacement.isColumnClear(
                terrain, profile, current.x, current.y, current.z + dz,
            ) || FollowerPlacement.isColumnClear(
                terrain, profile, current.x, ny, current.z + dz,
            )
            if (!sideA || !sideB) return
        }
        val medium = FollowerPlacement.supportMedium(profile, terrain, nx, ny, nz) ?: return
        var cost = baseCost
        when (medium) {
            MoveMedium.WATER -> cost += if (profile.avoidsWater) 6.0 else 0.25
            MoveMedium.LAND -> cost += if (profile.avoidsLand) 4.0 else 0.0
            MoveMedium.AIR -> cost += AIR_EXTRA_COST
            MoveMedium.LAVA -> cost += 0.8
        }
        if (profile.passThroughSaccharineLeaves && terrain.isSaccharineLeaves(nx, ny, nz)) {
            // Original bee properties apply a pathfinding malus of 4 to leaves.
            cost += 4.0
        }
        result.add(Triple(BlockPosition(nx, ny, nz), cost, medium))
    }

    private fun dropColumnClear(current: BlockPosition, nx: Int, ny: Int, nz: Int): Boolean {
        for (cy in ny until current.y) {
            if (!FollowerPlacement.isColumnClear(terrain, profile, nx, cy, nz)) return false
        }
        return true
    }

    private fun heuristic(a: BlockPosition, b: BlockPosition): Double {
        val dx = (a.x - b.x).toDouble()
        val dy = (a.y - b.y).toDouble()
        val dz = (a.z - b.z).toDouble()
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    companion object {
        private const val MAX_DROP = 3
        private const val DIAGONAL_COST = 1.4142135623730951
        private const val AIR_EXTRA_COST = 0.2
        private val DIRECTIONS = arrayOf(
            intArrayOf(1, 0),
            intArrayOf(-1, 0),
            intArrayOf(0, 1),
            intArrayOf(0, -1),
            intArrayOf(1, 1),
            intArrayOf(1, -1),
            intArrayOf(-1, 1),
            intArrayOf(-1, -1),
        )
    }
}
