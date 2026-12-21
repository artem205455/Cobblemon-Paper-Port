package com.cobblemon.paper.engine.movement

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Server-side movement controller for one caught Pokémon follower.
 *
 * The controller is independent of the visual rig: it owns the marker
 * stand's position/facing and decides each tick whether to stay idle, walk,
 * run, swim, fly or teleport near a far-away owner. The original Cobblemon
 * `pokemon_follows_owner.json` behaviour is the reference:
 * - start following beyond [startFollowDistance] (5 blocks);
 * - stop inside [completionRange] (3 blocks);
 * - teleport when farther than [teleportDistance] (32 blocks);
 * - use the species walk/swim/fly speeds and environment abilities.
 */
class FollowerController(
    var profile: MoveProfile,
    private val terrain: FollowerTerrain,
    x: Double,
    y: Double,
    z: Double,
    yaw: Float = 0f,
    var completionRange: Double = 3.0,
    var startFollowDistance: Double = 5.0,
    var teleportDistance: Double = 32.0,
) {
    var x: Double = x
        private set
    var y: Double = y
        private set
    var z: Double = z
        private set
    var yaw: Float = yaw
        private set
    var moving: Boolean = false
        private set
    var running: Boolean = false
        private set
    var medium: MoveMedium = MoveMedium.LAND
        private set

    private var path: List<MoveNode> = emptyList()
    private var pathIndex = 0
    private var following = false
    private var lastRepathTick = Long.MIN_VALUE
    private var lastGoalBlock: BlockPosition? = null
    private var failedPathSinceTick = Long.MIN_VALUE
    private var teleportCooldownUntil = Long.MIN_VALUE
    private var lastProgressTick = Long.MIN_VALUE
    private var lastProgressX = 0.0
    private var lastProgressY = 0.0
    private var lastProgressZ = 0.0
    private var stuckTicks = 0

    data class State(
        val x: Double,
        val y: Double,
        val z: Double,
        val yaw: Float,
        val moving: Boolean,
        val running: Boolean,
        val medium: MoveMedium,
        val teleported: Boolean,
    )

    /** Restores a persisted position without moving the stand. */
    fun setPosition(x: Double, y: Double, z: Double, yaw: Float = this.yaw) {
        this.x = x
        this.y = y
        this.z = z
        this.yaw = yaw
        path = emptyList()
        pathIndex = 0
        following = false
        stuckTicks = 0
        lastProgressTick = Long.MIN_VALUE
        lastProgressX = x
        lastProgressY = y
        lastProgressZ = z
        moving = false
        running = false
    }

    /** Immediately places the follower, for example on a world change. */
    fun teleportTo(x: Double, y: Double, z: Double, yaw: Float = this.yaw, nowTick: Long = 0L) {
        this.x = x
        this.y = y
        this.z = z
        this.yaw = yaw
        path = emptyList()
        pathIndex = 0
        following = true
        failedPathSinceTick = Long.MIN_VALUE
        teleportCooldownUntil = nowTick + TELEPORT_COOLDOWN_TICKS
        stuckTicks = 0
        lastProgressTick = nowTick
        lastProgressX = x
        lastProgressY = y
        lastProgressZ = z
    }

    fun clearPath() {
        path = emptyList()
        pathIndex = 0
        following = false
    }

    fun tick(
        ownerX: Double,
        ownerY: Double,
        ownerZ: Double,
        ownerOnGround: Boolean,
        nowTick: Long,
    ): State {
        moving = false
        running = false
        if (!profile.canMove) {
            path = emptyList()
            pathIndex = 0
            following = false
            return idleState()
        }
        if (lastProgressTick == Long.MIN_VALUE) {
            lastProgressTick = nowTick
            lastProgressX = x
            lastProgressY = y
            lastProgressZ = z
        }

        val dx = ownerX - x
        val dy = ownerY - y
        val dz = ownerZ - z
        val distSq = dx * dx + dy * dy + dz * dz
        val horizontalSq = dx * dx + dz * dz
        val useHorizontal = !ownerOnGround && !profile.canFly
        val followDistSq = if (useHorizontal) horizontalSq else distSq
        val stopSq = completionRange * completionRange
        val startSq = startFollowDistance * startFollowDistance

        // Controlled teleport when the owner is far away or unreachable.
        if (distSq > teleportDistance * teleportDistance && nowTick >= teleportCooldownUntil) {
            teleportNearOwner(ownerX, ownerY, ownerZ, ownerOnGround, nowTick, longCooldown = false)?.let {
                return it
            }
        }

        checkProgress(ownerX, ownerY, ownerZ, ownerOnGround, followDistSq, nowTick)?.let {
            return it
        }

        val ownerBlock = BlockPosition(
            floor(ownerX).toInt(),
            floor(ownerY).toInt(),
            floor(ownerZ).toInt(),
        )

        // Re-plan while the owner keeps moving, at most every half second.
        if (path.isNotEmpty()) {
            val goal = path.last()
            val gdx = ownerX - (goal.x + 0.5)
            val gdy = ownerY - goal.y
            val gdz = ownerZ - (goal.z + 0.5)
            val goalDistSq = gdx * gdx + gdy * gdy + gdz * gdz
            val goalMoved = lastGoalBlock != ownerBlock
            if (goalMoved && goalDistSq > stopSq && lastRepathTick != Long.MIN_VALUE &&
                nowTick - lastRepathTick >= REPATH_INTERVAL_TICKS
            ) {
                path = emptyList()
                pathIndex = 0
                following = true
            }
        }

        if (path.isEmpty()) {
            if (followDistSq <= stopSq) {
                following = false
                stuckTicks = 0
                return idleState()
            }
            if (followDistSq <= startSq) {
                following = false
                stuckTicks = 0
                return idleState()
            }
            if (failedPathSinceTick != Long.MIN_VALUE &&
                nowTick - failedPathSinceTick < PATH_RETRY_TICKS
            ) {
                return idleState()
            }
            val goal = FollowerPlacement.findFollowGoal(
                profile,
                terrain,
                ownerX,
                ownerY,
                ownerZ,
                ownerOnGround,
                completionRange,
            )
            if (goal == null) {
                failedPathSinceTick = nowTick
                return unreachableTeleport(ownerX, ownerY, ownerZ, ownerOnGround, followDistSq, nowTick)
                    ?: idleState()
            }
            val start = BlockPosition(floor(x).toInt(), floor(y).toInt(), floor(z).toInt())
            val newPath = FollowerPathfinder(terrain, profile).findPath(start, goal.position)
            if (newPath == null || newPath.isEmpty()) {
                failedPathSinceTick = nowTick
                return unreachableTeleport(ownerX, ownerY, ownerZ, ownerOnGround, followDistSq, nowTick)
                    ?: idleState()
            }
            path = newPath
            pathIndex = 0
            following = true
            lastRepathTick = nowTick
            lastGoalBlock = ownerBlock
            failedPathSinceTick = Long.MIN_VALUE
        }

        if (pathIndex >= path.size) {
            path = emptyList()
            pathIndex = 0
            return idleState()
        }

        val node = path[pathIndex]
        val tx = node.x + 0.5
        val ty = node.y.toDouble()
        val tz = node.z + 0.5
        val hdx = tx - x
        val hdz = tz - z
        val hdist = sqrt(hdx * hdx + hdz * hdz)
        val vdy = ty - y

        if (hdist < 0.12 && abs(vdy) < 0.2) {
            pathIndex++
            if (pathIndex >= path.size) {
                path = emptyList()
                pathIndex = 0
            }
            return idleState()
        }

        val speed = profile.speedFor(node.medium)
        val verticalSpeed = when {
            node.medium == MoveMedium.AIR -> speed
            node.medium == MoveMedium.WATER || node.medium == MoveMedium.LAVA -> speed
            vdy > 0 -> JUMP_VERTICAL_SPEED
            else -> DROP_VERTICAL_SPEED
        }.coerceAtLeast(0.02)
        val verticalStep = vdy.coerceIn(-verticalSpeed, verticalSpeed)
        val needUpFirst = node.medium == MoveMedium.LAND && vdy > 0.25
        val horizontalStep = if (needUpFirst) 0.0 else min(speed, hdist)
        var moved = false
        if (horizontalStep > 1e-6 && hdist > 1e-6) {
            x += hdx / hdist * horizontalStep
            z += hdz / hdist * horizontalStep
            val targetYaw = Math.toDegrees(atan2(-hdx, hdz)).toFloat()
            yaw = approachYaw(yaw, targetYaw, YAW_STEP_DEGREES)
            moved = true
        }
        if (abs(verticalStep) > 1e-6 && (horizontalStep > 1e-6 || needUpFirst || node.medium != MoveMedium.LAND)) {
            val nextY = y + verticalStep
            y = if (abs(ty - nextY) <= abs(verticalStep) + 1e-6) ty else nextY
            moved = true
        }
        if (moved) {
            moving = true
            medium = node.medium
            running = node.medium == MoveMedium.LAND && profile.walkSpeed > RUNNING_SPEED_THRESHOLD
        }
        val afterHdx = tx - x
        val afterHdz = tz - z
        val afterHdist = sqrt(afterHdx * afterHdx + afterHdz * afterHdz)
        if (afterHdist < 0.15 && abs(ty - y) < 0.25) {
            pathIndex++
            if (pathIndex >= path.size) {
                path = emptyList()
                pathIndex = 0
            }
        }
        return State(x, y, z, yaw, moving, running, medium, false)
    }

    private fun checkProgress(
        ownerX: Double,
        ownerY: Double,
        ownerZ: Double,
        ownerOnGround: Boolean,
        followDistSq: Double,
        nowTick: Long,
    ): State? {
        if (lastProgressTick == Long.MIN_VALUE) {
            lastProgressTick = nowTick
            lastProgressX = x
            lastProgressY = y
            lastProgressZ = z
            return null
        }
        if (nowTick - lastProgressTick < PROGRESS_CHECK_TICKS) return null
        val px = x - lastProgressX
        val py = y - lastProgressY
        val pz = z - lastProgressZ
        if (px * px + py * py + pz * pz < 0.02) {
            stuckTicks += PROGRESS_CHECK_TICKS.toInt()
            path = emptyList()
            pathIndex = 0
            if (stuckTicks >= STUCK_TICKS && followDistSq > STUCK_TELEPORT_DISTANCE * STUCK_TELEPORT_DISTANCE) {
                teleportNearOwner(ownerX, ownerY, ownerZ, ownerOnGround, nowTick, longCooldown = true)?.let {
                    return it
                }
            }
        } else {
            stuckTicks = 0
        }
        lastProgressTick = nowTick
        lastProgressX = x
        lastProgressY = y
        lastProgressZ = z
        return null
    }

    private fun unreachableTeleport(
        ownerX: Double,
        ownerY: Double,
        ownerZ: Double,
        ownerOnGround: Boolean,
        followDistSq: Double,
        nowTick: Long,
    ): State? {
        if (followDistSq <= STUCK_TELEPORT_DISTANCE * STUCK_TELEPORT_DISTANCE) return null
        if (nowTick < teleportCooldownUntil) return null
        return teleportNearOwner(ownerX, ownerY, ownerZ, ownerOnGround, nowTick, longCooldown = true)
    }

    private fun teleportNearOwner(
        ownerX: Double,
        ownerY: Double,
        ownerZ: Double,
        ownerOnGround: Boolean,
        nowTick: Long,
        longCooldown: Boolean,
    ): State? {
        val preferAir = profile.canFly && !ownerOnGround
        val spot = FollowerPlacement.findSafeSpot(
            profile,
            terrain,
            ownerX,
            ownerY,
            ownerZ,
            radius = 3,
            verticalRange = 8,
            includeCenter = false,
            preferAir = preferAir,
        ) ?: FollowerPlacement.findSafeSpot(
            profile,
            terrain,
            ownerX,
            ownerY,
            ownerZ,
            radius = 4,
            verticalRange = 12,
            includeCenter = true,
            preferAir = preferAir,
        ) ?: return null
        x = spot.x + 0.5
        y = spot.y.toDouble()
        z = spot.z + 0.5
        medium = spot.medium
        path = emptyList()
        pathIndex = 0
        following = true
        failedPathSinceTick = Long.MIN_VALUE
        teleportCooldownUntil = nowTick + if (longCooldown) LONG_TELEPORT_COOLDOWN_TICKS else TELEPORT_COOLDOWN_TICKS
        stuckTicks = 0
        lastProgressTick = nowTick
        lastProgressX = x
        lastProgressY = y
        lastProgressZ = z
        moving = false
        running = false
        return State(x, y, z, yaw, false, false, medium, true)
    }

    private fun idleState(): State {
        moving = false
        running = false
        val support = FollowerPlacement.nearestNode(terrain, profile, x, y, z, 1)?.medium
        if (support != null) medium = support
        return State(x, y, z, yaw, false, false, medium, false)
    }

    private fun approachYaw(current: Float, target: Float, maxStep: Float): Float {
        var difference = target - current
        while (difference > 180F) difference -= 360F
        while (difference < -180F) difference += 360F
        if (abs(difference) <= maxStep) return normalizeYaw(target)
        return normalizeYaw(current + if (difference > 0F) maxStep else -maxStep)
    }

    private fun normalizeYaw(value: Float): Float {
        var result = value
        while (result > 180F) result -= 360F
        while (result < -180F) result += 360F
        return result
    }

    companion object {
        private const val REPATH_INTERVAL_TICKS = 10L
        private const val PATH_RETRY_TICKS = 20L
        private const val PROGRESS_CHECK_TICKS = 20L
        private const val STUCK_TICKS = 60
        private const val STUCK_TELEPORT_DISTANCE = 12.0
        private const val TELEPORT_COOLDOWN_TICKS = 40L
        private const val LONG_TELEPORT_COOLDOWN_TICKS = 200L
        private const val JUMP_VERTICAL_SPEED = 0.35
        private const val DROP_VERTICAL_SPEED = 0.4
        private const val YAW_STEP_DEGREES = 25F
        private const val RUNNING_SPEED_THRESHOLD = 0.17
    }
}
