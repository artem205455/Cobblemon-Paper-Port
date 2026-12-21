/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Server-side wild Pokémon controller. It ports the original wild brain
 * activities that matter without a Minecraft client: autonomous wandering,
 * species movement speeds, turning, water/land/hover movement, resting,
 * tolerated herd leaders, being hurt/fleeing and fighting back. Like the
 * follower controller it is plain Kotlin so the rules can be tested with a
 * fake terrain/world.
 */
package com.cobblemon.paper.engine.behaviour

import com.cobblemon.paper.engine.movement.BlockPosition
import com.cobblemon.paper.engine.movement.FollowerPathfinder
import com.cobblemon.paper.engine.movement.FollowerPlacement
import com.cobblemon.paper.engine.movement.FollowerTerrain
import com.cobblemon.paper.engine.movement.MoveBehaviour
import com.cobblemon.paper.engine.movement.MoveMedium
import com.cobblemon.paper.engine.movement.MoveNode
import com.cobblemon.paper.engine.movement.MoveProfile
import com.cobblemon.paper.engine.pokemon.Pokemon
import java.util.UUID
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

enum class WildActivity {
    IDLE,
    RESTING,
    SLEEPING,
    WANDER,
    FLEE,
    PURSUE,
    HERD,
    BATTLE,
}

enum class WildReaction {
    IGNORE,
    FLEE,
    RETALIATE,
}

/** A live entity seen by wild AI: a player, another wild Pokémon or a hostile mob. */
data class WildTarget(
    val id: UUID,
    val x: Double,
    val y: Double,
    val z: Double,
    val isPlayer: Boolean = false,
    val pokemon: Pokemon? = null,
    val alive: Boolean = true,
    val hasParty: Boolean = false,
    val inBattle: Boolean = false,
    val sneaking: Boolean = false,
    val spectator: Boolean = false,
    val herdMaxSize: Int = 0,
    val herdFollowers: Int = 0,
    val herdLeaderId: UUID? = null,
    val drowsy: Boolean = false,
    val sleeping: Boolean = false,
    val moving: Boolean = false,
    val medium: MoveMedium = MoveMedium.LAND,
) {
    fun distanceSqTo(ox: Double, oy: Double, oz: Double): Double {
        val dx = x - ox
        val dy = y - oy
        val dz = z - oz
        return dx * dx + dy * dy + dz * dz
    }

    val canStartBattle: Boolean
        get() = isPlayer && alive && !spectator && !inBattle && hasParty
}

/**
 * World queries used by the wild controller. [FollowerTerrain] supplies the
 * block/passability queries; the additional methods expose the original
 * resting light/biome/fluid checks, time/weather, nearby entities and server
 * difficulty without making the engine depend on Bukkit.
 */
interface WildWorld : FollowerTerrain {
    fun timeOfDay(): Int = 6000
    fun isRaining(): Boolean = false
    fun isThundering(): Boolean = false
    fun difficultyPeaceful(): Boolean = false
    fun blockLight(x: Int, y: Int, z: Int): Int = 0
    fun skyLight(x: Int, y: Int, z: Int): Int = 15
    fun canSeeSky(x: Int, y: Int, z: Int): Boolean = true
    fun blockMatches(x: Int, y: Int, z: Int, spec: String): Boolean = false
    fun biomeMatches(x: Int, y: Int, z: Int, spec: String): Boolean = false
    fun fluidMatches(x: Int, y: Int, z: Int, spec: String): Boolean = false

    fun isAir(x: Int, y: Int, z: Int): Boolean =
        !isSolid(x, y, z) && !isWater(x, y, z) && !isLava(x, y, z)

    fun isEmptyFluid(x: Int, y: Int, z: Int): Boolean =
        !isWater(x, y, z) && !isLava(x, y, z)

    fun nearbyPlayers(): List<WildTarget> = emptyList()
    fun nearbyPokemon(): List<WildTarget> = emptyList()
    fun nearbyAttackers(): List<WildTarget> = emptyList()
    fun nearbyHostiles(): List<WildTarget> = emptyList()
    fun worldSpawn(): BlockPosition? = null
}

data class WildState(
    val x: Double,
    val y: Double,
    val z: Double,
    val yaw: Float,
    val moving: Boolean,
    val running: Boolean,
    val medium: MoveMedium,
    val activity: WildActivity,
    val sleeping: Boolean,
    val drowsy: Boolean,
    val targetId: UUID?,
    val herdLeaderId: UUID?,
    val attackTarget: WildTarget?,
    val teleported: Boolean,
)

/**
 * Original Cobblemon wild behaviour:
 * - `pokemon_non_party` idle wandering / hover / water wandering / panics / retaliates
 * - `pokemon_sleeps` resting, waking and resting-place search
 * - `pokemon_herds` tolerated leaders and following
 * - species `ai` hate/target rules (Zangoose/Seviper, Pidgeotto/Magikarp)
 * - `fights_melee` chase and melee attack with the original 20 tick cooldown
 */
class WildController(
    var pokemon: Pokemon,
    private val world: WildWorld,
    x: Double,
    y: Double,
    z: Double,
    yaw: Float = 0f,
    var random: Random = Random.Default,
    var wanderProbability: Float = 1F / 120F,
    var predationEnabled: Boolean = true,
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
    var activity: WildActivity = WildActivity.IDLE
        private set
    var sleeping: Boolean = false
        private set
    var drowsy: Boolean = false
        private set
    var inBattle: Boolean = false
        private set

    var target: WildTarget? = null
        private set
    var angryAt: UUID? = null
        private set
    var avoidTarget: WildTarget? = null
        private set
    var avoidUntil: Long = Long.MIN_VALUE
        private set
    var herdLeader: WildTarget? = null
        private set
    var lastAttackTick: Long = Long.MIN_VALUE
        private set

    var attackTarget: WildTarget? = null
        private set

    val targetId: UUID? get() = target?.id
    val herdLeaderId: UUID? get() = herdLeader?.id
    val avoidTargetId: UUID? get() = avoidTarget?.id

    private val homeX = x
    private val homeY = y
    private val homeZ = z
    private val behaviour: WildBehaviour get() = pokemon.form.behaviour
    private val ai: SpeciesAi get() = pokemon.form.ai
    private val profile: MoveProfile get() = pokemon.form.moving.profile(pokemon)

    private var path: List<MoveNode> = emptyList()
    private var pathIndex: Int = 0
    private var pathPurpose: PathPurpose = PathPurpose.NONE
    private var pathSpeedModifier: Double = WANDER_SPEED_MODIFIER
    private var lastRepathTick: Long = Long.MIN_VALUE
    private var lastProgressTick: Long = Long.MIN_VALUE
    private var lastProgressX: Double = x
    private var lastProgressY: Double = y
    private var lastProgressZ: Double = z
    private var stuckTicks: Int = 0
    private var lastDrowsyRollTick: Long = Long.MIN_VALUE
    private var nextRestSearchTick: Long = 0L
    private var nextActionTick: Long = 0L
    private var herdFollowClose: Int = 4
    private var herdFollowFar: Int = 8

    private enum class PathPurpose {
        NONE,
        WANDER,
        REST,
        FLEE,
        PURSUE,
        HERD,
    }

    /**
     * Called when the wild Pokémon is hurt. This mirrors the original
     * `GetAngryAtAttackerTask`/`FleeFromAttackerTask` and the
     * `retaliates`/`panics` behaviour presets.
     */
    fun onAttacked(attacker: WildTarget, nowTick: Long): WildReaction {
        if (inBattle || !attacker.alive) return WildReaction.IGNORE
        sleeping = false
        drowsy = false
        recentlyHurtUntil = nowTick + HURT_MEMORY_TICKS
        val combat = behaviour.combat
        val retaliates = combat.willDefendSelf || pokemon.isAlpha
        if (retaliates) {
            if (world.difficultyPeaceful() && !combat.willFlee) {
                clearTarget()
                return WildReaction.IGNORE
            }
            angryAt = attacker.id
            if (combat.fightsMelee) {
                target = attacker
                clearPath()
                clearHerd()
                avoidTarget = null
                avoidUntil = Long.MIN_VALUE
                activity = WildActivity.PURSUE
                lastRepathTick = nowTick
            } else {
                clearPath()
                activity = WildActivity.IDLE
            }
            return WildReaction.RETALIATE
        }
        if (combat.panics()) {
            angryAt = null
            target = null
            clearHerd()
            clearPath()
            avoidTarget = attacker
            avoidUntil = nowTick + AVOID_DURATION_TICKS
            activity = WildActivity.FLEE
            return WildReaction.FLEE
        }
        return WildReaction.IGNORE
    }

    fun onBattleStarted() {
        if (inBattle) return
        inBattle = true
        sleeping = false
        drowsy = false
        clearTarget()
        clearHerd()
        clearAvoid()
        clearPath()
        activity = WildActivity.BATTLE
    }

    fun onBattleEnded(nowTick: Long) {
        if (!inBattle) return
        inBattle = false
        sleeping = false
        drowsy = false
        clearTarget()
        clearHerd()
        clearAvoid()
        clearPath()
        activity = WildActivity.IDLE
        nextActionTick = nowTick + POST_BATTLE_COOLDOWN_TICKS
    }

    /** Advances one server tick. The caller runs this on the main server thread. */
    fun tick(nowTick: Long): WildState {
        moving = false
        running = false
        attackTarget = null
        if (inBattle) {
            activity = WildActivity.BATTLE
            return state()
        }
        if (nowTick < nextActionTick) {
            activity = WildActivity.IDLE
            return state()
        }
        val players = world.nearbyPlayers()
        val pokemonTargets = world.nearbyPokemon()
        refreshTarget(players, pokemonTargets)
        refreshAvoid(nowTick, players, pokemonTargets)
        refreshHerd(pokemonTargets)

        if (sleeping) {
            val leader = herdLeader
            if (leader != null && !leader.sleeping && random.nextInt(15) == 0) {
                sleeping = false
                drowsy = false
            }
        }
        updateDrowsy(nowTick)

        if (sleeping) {
            val bx = floor(x).toInt()
            val by = floor(y).toInt()
            val bz = floor(z).toInt()
            val rest = behaviour.resting
            if (!rest.timeMatches(world.timeOfDay()) ||
                rest.shouldWake(world, bx, by, bz, players) ||
                angryAt != null || target != null
            ) {
                sleeping = false
                drowsy = false
                activity = WildActivity.IDLE
            } else {
                activity = WildActivity.SLEEPING
                return state()
            }
        }

        if (drowsy) {
            tickDrowsy(nowTick, players)
            return state()
        }

        if (target != null) {
            pursue(nowTick)
        } else if (avoidTarget != null || activity == WildActivity.FLEE) {
            flee(nowTick)
        } else {
            acquireSpeciesTarget(pokemonTargets)
            if (target != null) {
                pursue(nowTick)
            } else {
                if (herdLeader == null) acquireHerdLeader(nowTick, pokemonTargets)
                if (herdLeader != null) {
                    followHerd(nowTick)
                } else {
                    idleOrWander(nowTick, players)
                }
            }
        }
        validatePosition()
        return state()
    }

    private fun state(): WildState = WildState(
        x = x,
        y = y,
        z = z,
        yaw = yaw,
        moving = moving,
        running = running,
        medium = medium,
        activity = activity,
        sleeping = sleeping,
        drowsy = drowsy,
        targetId = targetId,
        herdLeaderId = herdLeaderId,
        attackTarget = attackTarget,
        teleported = false,
    )

    private var recentlyHurtUntil: Long = Long.MIN_VALUE

    private fun updateDrowsy(nowTick: Long) {
        val rest = behaviour.resting
        val should = rest.canSleep &&
            nowTick >= recentlyHurtUntil &&
            angryAt == null &&
            target == null &&
            avoidTarget == null &&
            avoidUntil <= nowTick &&
            rest.timeMatches(world.timeOfDay())
        if (lastDrowsyRollTick == Long.MIN_VALUE || nowTick - lastDrowsyRollTick >= DROWSY_ROLL_TICKS) {
            lastDrowsyRollTick = nowTick
            if (!drowsy && should && random.nextFloat() < rest.drowsyChance) {
                drowsy = true
            } else if (drowsy && !should) {
                drowsy = false
            } else if (drowsy && should && random.nextFloat() < rest.rouseChance) {
                drowsy = false
            }
        }
        if (drowsy && !should) drowsy = false
    }

    private fun tickDrowsy(nowTick: Long, players: List<WildTarget>) {
        val rest = behaviour.resting
        val bx = floor(x).toInt()
        val by = floor(y).toInt()
        val bz = floor(z).toInt()
        val leader = herdLeader
        if (leader != null && leader.sleeping) {
            if (rest.canSleepAt(world, bx, by, bz) && random.nextInt(40) == 0) {
                sleeping = true
                clearPath()
                activity = WildActivity.SLEEPING
                return
            }
        }
        if (rest.canSleepNow(world, bx, by, bz, players) &&
            world.isSolid(bx, by - 1, bz) &&
            !world.isHazard(bx, by - 1, bz)
        ) {
            sleeping = true
            clearPath()
            activity = WildActivity.SLEEPING
            return
        }
        val blockedByPlayer = rest.depth != "comatose" && players.any { player ->
            player.alive && !player.spectator &&
                player.distanceSqTo(x, y, z) <= SLEEP_PLAYER_RANGE * SLEEP_PLAYER_RANGE
        }
        if (blockedByPlayer) {
            if (pathPurpose == PathPurpose.REST) clearPath()
            activity = WildActivity.RESTING
            return
        }
        if (pathPurpose == PathPurpose.REST && path.isNotEmpty()) {
            followPath(nowTick)
            activity = WildActivity.RESTING
            return
        }
        if (nowTick >= nextRestSearchTick) {
            nextRestSearchTick = nowTick + REST_SEARCH_COOLDOWN_TICKS
            val spot = findRestSpot(players)
            if (spot != null) {
                setPathTo(spot, REST_SPEED_MODIFIER, PathPurpose.REST, nowTick)
            }
        }
        if (pathPurpose == PathPurpose.REST && path.isNotEmpty()) {
            followPath(nowTick)
        }
        activity = WildActivity.RESTING
    }

    private fun findRestSpot(players: List<WildTarget>): BlockPosition? {
        val rest = behaviour.resting
        val bx = floor(x).toInt()
        val by = floor(y).toInt()
        val bz = floor(z).toInt()
        var attempts = 0
        for (radius in 0..REST_SEARCH_RADIUS) {
            for (dx in -radius..radius) {
                for (dz in -radius..radius) {
                    if (max(abs(dx), abs(dz)) != radius) continue
                    if (++attempts > MAX_REST_CHECKS) return null
                    val cx = bx + dx
                    val cz = bz + dz
                    if (!world.isChunkLoaded(cx, cz)) continue
                    for (distance in 0..REST_SEARCH_VERTICAL) {
                        val offsets = if (distance == 0) intArrayOf(0) else intArrayOf(distance, -distance)
                        for (dy in offsets) {
                            val cy = by + dy
                            if (cy <= world.minY() || cy >= world.maxY()) continue
                            if (!isRestSpot(cx, cy, cz, players)) continue
                            return BlockPosition(cx, cy, cz)
                        }
                    }
                }
            }
        }
        return null
    }

    private fun isRestSpot(x: Int, y: Int, z: Int, players: List<WildTarget>): Boolean {
        val rest = behaviour.resting
        if (!rest.canSleepNow(world, x, y, z, players)) return false
        if (!world.isSolid(x, y - 1, z) || world.isHazard(x, y - 1, z)) return false
        val body = profile.bodyBlocks
        for (dy in 0 until body) {
            if (!world.isAir(x, y + dy, z)) return false
        }
        return true
    }

    private fun refreshTarget(players: List<WildTarget>, pokemonTargets: List<WildTarget>) {
        val current = target ?: return
        val found = findTarget(current.id, players, pokemonTargets)
        if (found == null || !found.alive ||
            found.distanceSqTo(x, y, z) > LOSE_DISTANCE * LOSE_DISTANCE
        ) {
            clearTarget()
            if (activity == WildActivity.PURSUE) activity = WildActivity.IDLE
        } else {
            target = found
        }
    }

    private fun refreshAvoid(
        nowTick: Long,
        players: List<WildTarget>,
        pokemonTargets: List<WildTarget>,
    ) {
        if (avoidUntil != Long.MIN_VALUE && nowTick > avoidUntil) {
            clearAvoid()
            return
        }
        val current = avoidTarget ?: return
        val found = findTarget(current.id, players, pokemonTargets)
        if (found == null || !found.alive) {
            avoidTarget = null
        } else {
            avoidTarget = found
        }
    }

    private fun refreshHerd(pokemonTargets: List<WildTarget>) {
        val current = herdLeader ?: return
        val found = pokemonTargets.firstOrNull { it.id == current.id }
        if (found == null || !found.alive || found.inBattle ||
            found.distanceSqTo(x, y, z) > HERD_LOSE_DISTANCE * HERD_LOSE_DISTANCE
        ) {
            clearHerd()
        } else {
            herdLeader = found
        }
    }

    private fun findTarget(
        id: UUID,
        players: List<WildTarget>,
        pokemonTargets: List<WildTarget>,
    ): WildTarget? =
        players.firstOrNull { it.id == id }
            ?: pokemonTargets.firstOrNull { it.id == id }
            ?: world.nearbyAttackers().firstOrNull { it.id == id }

    private fun clearTarget() {
        target = null
        angryAt = null
    }

    private fun clearHerd() {
        herdLeader = null
        if (pathPurpose == PathPurpose.HERD) clearPath()
    }

    private fun clearAvoid() {
        avoidTarget = null
        avoidUntil = Long.MIN_VALUE
        if (activity == WildActivity.FLEE) activity = WildActivity.IDLE
        if (pathPurpose == PathPurpose.FLEE) clearPath()
    }

    private fun clearPath() {
        path = emptyList()
        pathIndex = 0
        pathPurpose = PathPurpose.NONE
        stuckTicks = 0
        lastProgressTick = Long.MIN_VALUE
    }

    private fun acquireSpeciesTarget(pokemonTargets: List<WildTarget>) {
        val rules = if (predationEnabled) ai.hateTargets + ai.targets else ai.targets
        if (rules.isEmpty()) return
        for (rule in rules) {
            var best: WildTarget? = null
            var bestDistance = Double.MAX_VALUE
            for (candidate in pokemonTargets) {
                if (!candidate.alive || candidate.inBattle || candidate.pokemon == null) continue
                if (candidate.distanceSqTo(x, y, z) > rule.range * rule.range) continue
                if (!rule.matches(candidate, world)) continue
                val distance = candidate.distanceSqTo(x, y, z)
                if (distance < bestDistance) {
                    bestDistance = distance
                    best = candidate
                }
            }
            val chosen = best ?: continue
            if (rule.chance < 1.0 && random.nextDouble() >= rule.chance) continue
            target = chosen
            if (rule.hates) angryAt = chosen.id
            if (avoidUntil > 0L) {
                avoidTarget = null
                avoidUntil = Long.MIN_VALUE
            }
            clearHerd()
            clearPath()
            activity = WildActivity.PURSUE
            return
        }
    }

    private fun acquireHerdLeader(nowTick: Long, pokemonTargets: List<WildTarget>) {
        if (nowTick % HERD_CHECK_TICKS != 0L) return
        if (drowsy || sleeping || target != null || avoidTarget != null) return
        val ownHerd = behaviour.herd
        if (ownHerd.toleratedLeaders.isEmpty()) return
        var best: Pair<WildTarget, HerdLeaderMatch>? = null
        var bestTier = 0
        var bestDistance = Double.MAX_VALUE
        var bestHasFollowers = false
        for (candidate in pokemonTargets) {
            if (!candidate.alive || candidate.inBattle || candidate.drowsy || candidate.sleeping) continue
            val candidatePokemon = candidate.pokemon ?: continue
            if (candidatePokemon.uuid == pokemon.uuid) continue
            if (candidate.herdLeaderId != null) continue
            val capacity = if (candidate.herdMaxSize > 0) {
                candidate.herdMaxSize
            } else {
                candidatePokemon.form.behaviour.herd.maxSize
            }
            if (capacity <= 0 || candidate.herdFollowers >= capacity) continue
            if (candidate.distanceSqTo(x, y, z) > HERD_FIND_DISTANCE * HERD_FIND_DISTANCE) continue
            val match = ownHerd.bestMatchLeader(pokemon, candidatePokemon) ?: continue
            val hasFollowers = candidate.herdFollowers > 0
            val distance = candidate.distanceSqTo(x, y, z)
            val better = when {
                match.tier > bestTier -> true
                match.tier < bestTier -> false
                hasFollowers && !bestHasFollowers -> true
                !hasFollowers && bestHasFollowers -> false
                distance < bestDistance -> true
                else -> false
            }
            if (better) {
                best = candidate to match
                bestTier = match.tier
                bestDistance = distance
                bestHasFollowers = hasFollowers
            }
        }
        val chosen = best ?: return
        herdLeader = chosen.first
        herdFollowClose = chosen.second.followDistance.first
        herdFollowFar = chosen.second.followDistance.last.coerceAtLeast(herdFollowClose)
        clearPath()
        activity = WildActivity.HERD
    }

    private fun followHerd(nowTick: Long) {
        val leader = herdLeader ?: return
        if (target != null || avoidTarget != null || drowsy || sleeping) {
            clearHerd()
            return
        }
        if (leader.medium == MoveMedium.AIR && !profile.canFly) {
            clearHerd()
            return
        }
        val distance = sqrt(leader.distanceSqTo(x, y, z))
        if (leader.sleeping) {
            if (drowsy) {
                val bx = floor(x).toInt()
                val by = floor(y).toInt()
                val bz = floor(z).toInt()
                if (behaviour.resting.canSleepAt(world, bx, by, bz) && random.nextInt(40) == 0) {
                    sleeping = true
                    clearPath()
                    activity = WildActivity.SLEEPING
                    return
                }
            }
            if (pathPurpose == PathPurpose.HERD) clearPath()
            activity = WildActivity.HERD
            return
        }
        if (distance > herdFollowFar) {
            if (pathPurpose == PathPurpose.HERD && path.isNotEmpty() &&
                nowTick - lastRepathTick < REPATH_INTERVAL_TICKS
            ) {
                followPath(nowTick)
                activity = WildActivity.HERD
                return
            }
            val angle = random.nextDouble(0.0, Math.PI * 2.0)
            val minimum = herdFollowClose.toDouble()
            val maximum = max(minimum, herdFollowFar - herdFollowClose / 2.0)
            val distanceToLeader = if (maximum <= minimum) minimum else random.nextDouble(minimum, maximum)
            val goalX = leader.x + cos(angle) * distanceToLeader
            val goalZ = leader.z + sin(angle) * distanceToLeader
            val spot = FollowerPlacement.findSafeSpot(
                profile,
                world,
                goalX,
                leader.y,
                goalZ,
                radius = 2,
                verticalRange = 4,
                includeCenter = true,
                preferAir = leader.medium == MoveMedium.AIR,
            )
            if (spot != null) {
                setPathTo(spot.position, HERD_SPEED_MODIFIER, PathPurpose.HERD, nowTick)
                if (path.isNotEmpty()) followPath(nowTick)
            }
            activity = WildActivity.HERD
            return
        }
        if (leader.moving && distance > herdFollowClose && random.nextInt(60) == 0) {
            val angle = random.nextDouble(0.0, Math.PI * 2.0)
            val distanceToLeader = random.nextDouble(
                herdFollowClose.toDouble(),
                max(herdFollowClose + 0.5, herdFollowFar.toDouble()),
            )
            val goalX = leader.x + cos(angle) * distanceToLeader
            val goalZ = leader.z + sin(angle) * distanceToLeader
            val spot = FollowerPlacement.findSafeSpot(
                profile,
                world,
                goalX,
                leader.y,
                goalZ,
                radius = 2,
                verticalRange = 4,
                includeCenter = true,
                preferAir = leader.medium == MoveMedium.AIR,
            )
            if (spot != null) {
                setPathTo(spot.position, HERD_SPEED_MODIFIER, PathPurpose.HERD, nowTick)
            }
        }
        if (pathPurpose == PathPurpose.HERD && path.isNotEmpty()) {
            followPath(nowTick)
        } else if (pathPurpose == PathPurpose.HERD) {
            clearPath()
        }
        activity = WildActivity.HERD
    }

    private fun idleOrWander(nowTick: Long, players: List<WildTarget>) {
        val moveProfile = profile
        if (!moveProfile.canMove) {
            clearPath()
            activity = WildActivity.IDLE
            return
        }
        if (pathPurpose == PathPurpose.WANDER && path.isNotEmpty()) {
            followPath(nowTick)
            activity = WildActivity.WANDER
            if (path.isEmpty()) activity = WildActivity.IDLE
            return
        }
        if (random.nextFloat() <= wanderProbability) {
            val goal = chooseWanderGoal(moveProfile)
            if (goal != null && setPathTo(goal, WANDER_SPEED_MODIFIER, PathPurpose.WANDER, nowTick)) {
                followPath(nowTick)
                activity = WildActivity.WANDER
                if (path.isEmpty()) activity = WildActivity.IDLE
                return
            }
        }
        activity = WildActivity.IDLE
        lookAtNearbyPlayer(players)
    }

    private fun lookAtNearbyPlayer(players: List<WildTarget>) {
        val nearest = players
            .filter { it.alive && !it.spectator && it.distanceSqTo(x, y, z) <= LOOK_PLAYER_RANGE * LOOK_PLAYER_RANGE }
            .minByOrNull { it.distanceSqTo(x, y, z) }
        if (nearest != null) {
            val dx = nearest.x - x
            val dz = nearest.z - z
            if (dx * dx + dz * dz >= 1e-4) {
                val targetYaw = Math.toDegrees(atan2(-dx, dz)).toFloat()
                yaw = approachYaw(yaw, targetYaw, LOOK_YAW_STEP_DEGREES)
            }
            return
        }
        if (ai.pointToSpawn) {
            val spawn = world.worldSpawn() ?: return
            val dx = spawn.x + 0.5 - x
            val dz = spawn.z + 0.5 - z
            if (dx * dx + dz * dz < 1e-4) return
            val targetYaw = Math.toDegrees(atan2(-dx, dz)).toFloat()
            yaw = approachYaw(yaw, targetYaw, LOOK_YAW_STEP_DEGREES)
        }
    }

    private fun chooseWanderGoal(moveProfile: MoveProfile): BlockPosition? {
        if (moveProfile.canFly && !moveProfile.canWalk) {
            return chooseHoverGoal(moveProfile)
        }
        val avoidsLand = moveProfile.avoidsLand && moveProfile.canSwimInWater
        if (avoidsLand) {
            return chooseGroundGoal(moveProfile, preferWater = true, avoidWater = false)
                ?: chooseGroundGoal(moveProfile, preferWater = false, avoidWater = false)
        }
        return chooseGroundGoal(moveProfile, preferWater = false, avoidWater = moveProfile.avoidsWater)
    }

    private fun chooseGroundGoal(
        moveProfile: MoveProfile,
        preferWater: Boolean,
        avoidWater: Boolean,
    ): BlockPosition? {
        val bx = floor(x).toInt()
        val by = floor(y).toInt()
        val bz = floor(z).toInt()
        for (attempt in 0 until WANDER_ATTEMPTS) {
            val dx = random.nextInt(-HORIZONTAL_WANDER_RANGE, HORIZONTAL_WANDER_RANGE + 1)
            val dz = random.nextInt(-HORIZONTAL_WANDER_RANGE, HORIZONTAL_WANDER_RANGE + 1)
            if (dx == 0 && dz == 0) continue
            val tx = bx + dx
            val tz = bz + dz
            if (!world.isChunkLoaded(tx, tz)) continue
            val hint = by + random.nextInt(-VERTICAL_WANDER_RANGE, VERTICAL_WANDER_RANGE + 1)
            val ty = FollowerPlacement.findStandableY(
                world,
                moveProfile,
                tx,
                tz,
                hint,
                maxUp = VERTICAL_WANDER_RANGE,
                maxDown = VERTICAL_WANDER_RANGE,
            ) ?: continue
            if (ty <= world.minY() || ty >= world.maxY()) continue
            val support = FollowerPlacement.supportMedium(moveProfile, world, tx, ty, tz) ?: continue
            val water = support == MoveMedium.WATER || support == MoveMedium.LAVA
            if (preferWater && !water) continue
            if (!preferWater && avoidWater && support != MoveMedium.LAND) continue
            return BlockPosition(tx, ty, tz)
        }
        return null
    }

    private fun chooseHoverGoal(moveProfile: MoveProfile): BlockPosition? {
        val bx = floor(x).toInt()
        val by = floor(y).toInt()
        val bz = floor(z).toInt()
        val minimum = ai.hoverMinHeight
        val maximum = ai.hoverMaxHeight.coerceAtLeast(minimum)
        for (attempt in 0 until WANDER_ATTEMPTS) {
            val dx = random.nextInt(-HORIZONTAL_WANDER_RANGE, HORIZONTAL_WANDER_RANGE + 1)
            val dz = random.nextInt(-HORIZONTAL_WANDER_RANGE, HORIZONTAL_WANDER_RANGE + 1)
            if (dx == 0 && dz == 0) continue
            val tx = bx + dx
            val tz = bz + dz
            if (!world.isChunkLoaded(tx, tz)) continue
            val ground = findGroundBelow(tx, by + VERTICAL_WANDER_RANGE + 16, tz) ?: continue
            val altitude = if (maximum <= minimum) minimum else random.nextInt(minimum, maximum + 1)
            val ty = ground + altitude.coerceAtLeast(1)
            if (ty <= world.minY() || ty >= world.maxY()) continue
            if (!world.isAir(tx, ty, tz)) continue
            if (!FollowerPlacement.isColumnClear(world, moveProfile, tx, ty, tz)) continue
            if (FollowerPlacement.supportMedium(moveProfile, world, tx, ty, tz) != MoveMedium.AIR) continue
            return BlockPosition(tx, ty, tz)
        }
        return null
    }

    private fun findGroundBelow(x: Int, startY: Int, z: Int): Int? {
        var y = startY.coerceAtMost(world.maxY() - 1)
        val minimum = world.minY()
        while (y >= minimum) {
            if (!world.isAir(x, y, z)) return y
            y--
        }
        return null
    }

    private fun flee(nowTick: Long) {
        var threat = avoidTarget
        var speedModifier = AVOID_SPEED_MODIFIER
        if (threat == null) {
            if (nowTick > avoidUntil) {
                clearAvoid()
                return
            }
            val hostiles = world.nearbyHostiles().filter { hostile ->
                hostile.alive && !hostile.spectator &&
                    hostile.distanceSqTo(x, y, z) <= HOSTILE_FLEE_RANGE * HOSTILE_FLEE_RANGE
            }
            threat = hostiles.minByOrNull { it.distanceSqTo(x, y, z) }
            speedModifier = FLEE_HOSTILE_SPEED_MODIFIER
            if (threat == null) {
                if (pathPurpose == PathPurpose.FLEE) clearPath()
                activity = WildActivity.FLEE
                return
            }
        }
        val distanceSq = threat.distanceSqTo(x, y, z)
        if (distanceSq >= FLEE_DESIRED_DISTANCE * FLEE_DESIRED_DISTANCE) {
            if (pathPurpose == PathPurpose.FLEE) clearPath()
            activity = WildActivity.FLEE
            return
        }
        if (pathPurpose == PathPurpose.FLEE && path.isNotEmpty() &&
            nowTick - lastRepathTick < REPATH_INTERVAL_TICKS
        ) {
            followPath(nowTick)
            activity = WildActivity.FLEE
            return
        }
        if (!chooseFleePath(threat, speedModifier, nowTick)) {
            if (pathPurpose == PathPurpose.FLEE) clearPath()
            activity = WildActivity.FLEE
            return
        }
        followPath(nowTick)
        activity = WildActivity.FLEE
    }

    private fun chooseFleePath(threat: WildTarget, speedModifier: Double, nowTick: Long): Boolean {
        var dx = x - threat.x
        var dz = z - threat.z
        var length = hypot(dx, dz)
        if (length < 0.001) {
            val angle = random.nextDouble(0.0, Math.PI * 2.0)
            dx = cos(angle)
            dz = sin(angle)
            length = 1.0
        }
        val awayX = dx / length
        val awayZ = dz / length
        for (angle in FLEE_ANGLES) {
            val rotation = angle
            val dirX = awayX * cos(rotation) - awayZ * sin(rotation)
            val dirZ = awayX * sin(rotation) + awayZ * cos(rotation)
            val tx = floor(x + dirX * FLEE_DISTANCE).toInt()
            val tz = floor(z + dirZ * FLEE_DISTANCE).toInt()
            val spot = FollowerPlacement.findSafeSpot(
                profile,
                world,
                tx + 0.5,
                y,
                tz + 0.5,
                radius = 3,
                verticalRange = 6,
                includeCenter = false,
            ) ?: continue
            if (setPathTo(spot.position, speedModifier, PathPurpose.FLEE, nowTick)) return true
        }
        return false
    }

    private fun pursue(nowTick: Long) {
        val current = target ?: return
        val moveProfile = profile
        if (!moveProfile.canMove) {
            activity = WildActivity.PURSUE
            return
        }
        val distanceSq = current.distanceSqTo(x, y, z)
        if (distanceSq <= ATTACK_RANGE * ATTACK_RANGE) {
            if (pathPurpose == PathPurpose.PURSUE) clearPath()
            activity = WildActivity.PURSUE
            if (lastAttackTick == Long.MIN_VALUE ||
                nowTick - lastAttackTick >= ATTACK_COOLDOWN_TICKS
            ) {
                lastAttackTick = nowTick
                attackTarget = current
                running = true
            }
            return
        }
        if (pathPurpose == PathPurpose.PURSUE && path.isNotEmpty() &&
            nowTick - lastRepathTick < REPATH_INTERVAL_TICKS
        ) {
            followPath(nowTick)
            activity = WildActivity.PURSUE
            return
        }
        val goal = FollowerPlacement.findSafeSpot(
            moveProfile,
            world,
            current.x,
            current.y,
            current.z,
            radius = 1,
            verticalRange = 3,
            includeCenter = true,
        )
        if (goal != null && setPathTo(goal.position, PURSUE_SPEED_MODIFIER, PathPurpose.PURSUE, nowTick)) {
            followPath(nowTick)
        }
        activity = WildActivity.PURSUE
    }

    private fun setPathTo(
        goal: BlockPosition,
        speedModifier: Double,
        purpose: PathPurpose,
        nowTick: Long,
    ): Boolean {
        if (!profile.canMove) return false
        val start = BlockPosition(floor(x).toInt(), floor(y).toInt(), floor(z).toInt())
        if (start == goal) return false
        val found = FollowerPathfinder(world, profile).findPath(start, goal) ?: return false
        if (found.isEmpty()) return false
        path = found
        pathIndex = 0
        pathPurpose = purpose
        pathSpeedModifier = speedModifier
        lastRepathTick = nowTick
        stuckTicks = 0
        lastProgressTick = Long.MIN_VALUE
        return true
    }

    /** Follows the current path; returns true when the Pokémon moved this tick. */
    private fun followPath(nowTick: Long): Boolean {
        if (path.isEmpty()) return false
        if (lastProgressTick == Long.MIN_VALUE) {
            lastProgressTick = nowTick
            lastProgressX = x
            lastProgressY = y
            lastProgressZ = z
        } else if (nowTick - lastProgressTick >= PROGRESS_CHECK_TICKS) {
            val dx = x - lastProgressX
            val dy = y - lastProgressY
            val dz = z - lastProgressZ
            if (dx * dx + dy * dy + dz * dz < 0.02) {
                stuckTicks += PROGRESS_CHECK_TICKS.toInt()
                if (stuckTicks >= STUCK_TICKS) {
                    clearPath()
                    return false
                }
                clearPath()
                return false
            }
            stuckTicks = 0
            lastProgressTick = nowTick
            lastProgressX = x
            lastProgressY = y
            lastProgressZ = z
        }
        if (pathIndex >= path.size) {
            clearPath()
            return false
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
            if (pathIndex >= path.size) clearPath()
            return false
        }
        val moveProfile = profile
        val baseSpeed = moveProfile.speedFor(node.medium)
        val speed = (baseSpeed * (pathSpeedModifier / MoveBehaviour.FOLLOW_SPEED_MULTIPLIER))
            .coerceIn(0.01, 0.8)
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
        if (abs(verticalStep) > 1e-6 &&
            (horizontalStep > 1e-6 || needUpFirst || node.medium != MoveMedium.LAND)
        ) {
            val nextY = y + verticalStep
            y = if (abs(ty - nextY) <= abs(verticalStep) + 1e-6) ty else nextY
            moved = true
        }
        if (moved) {
            moving = true
            medium = node.medium
            running = node.medium == MoveMedium.LAND && pathSpeedModifier >= RUNNING_SPEED_MODIFIER
        }
        val afterHdx = tx - x
        val afterHdz = tz - z
        val afterHdist = sqrt(afterHdx * afterHdx + afterHdz * afterHdz)
        if (afterHdist < 0.15 && abs(ty - y) < 0.25) {
            pathIndex++
            if (pathIndex >= path.size) clearPath()
        }
        return moved
    }

    private fun validatePosition() {
        val bx = floor(x).toInt()
        val by = floor(y).toInt()
        val bz = floor(z).toInt()
        if (!world.isChunkLoaded(bx, bz)) return
        val support = if (by < world.minY() || by >= world.maxY()) {
            null
        } else {
            FollowerPlacement.supportMedium(profile, world, bx, by, bz)
        }
        if (support != null) return
        val spot = FollowerPlacement.findSafeSpot(
            profile,
            world,
            x,
            y,
            z,
            radius = 2,
            verticalRange = 4,
            includeCenter = false,
        ) ?: FollowerPlacement.findSafeSpot(
            profile,
            world,
            homeX,
            homeY,
            homeZ,
            radius = 3,
            verticalRange = 6,
            includeCenter = true,
        ) ?: return
        x = spot.x + 0.5
        y = spot.y.toDouble()
        z = spot.z + 0.5
        medium = spot.medium
        clearPath()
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
        const val HORIZONTAL_WANDER_RANGE = 10
        const val VERTICAL_WANDER_RANGE = 5
        const val WANDER_ATTEMPTS = 20
        const val WANDER_SPEED_MODIFIER = 0.35
        const val REST_SPEED_MODIFIER = 0.3
        const val FLEE_HOSTILE_SPEED_MODIFIER = 0.5
        const val AVOID_SPEED_MODIFIER = 0.7
        const val PURSUE_SPEED_MODIFIER = 0.5
        const val HERD_SPEED_MODIFIER = 0.4
        const val AVOID_DURATION_TICKS = 600L
        const val HURT_MEMORY_TICKS = 40L
        const val ATTACK_RANGE = 1.75
        const val ATTACK_COOLDOWN_TICKS = 20L
        const val REPATH_INTERVAL_TICKS = 10L
        const val LOSE_DISTANCE = 24.0
        const val PROGRESS_CHECK_TICKS = 20L
        const val STUCK_TICKS = 60
        const val DROWSY_ROLL_TICKS = 20L
        const val REST_SEARCH_COOLDOWN_TICKS = 80L
        const val REST_SEARCH_RADIUS = 16
        const val REST_SEARCH_VERTICAL = 8
        const val MAX_REST_CHECKS = 1024
        const val SLEEP_PLAYER_RANGE = 16.0
        const val HERD_CHECK_TICKS = 60L
        const val HERD_FIND_DISTANCE = 24.0
        const val HERD_LOSE_DISTANCE = 32.0
        const val HOSTILE_FLEE_RANGE = 8.0
        const val FLEE_DESIRED_DISTANCE = 9.0
        const val FLEE_DISTANCE = 7.0
        const val LOOK_PLAYER_RANGE = 8.0
        const val LOOK_YAW_STEP_DEGREES = 15F
        const val POST_BATTLE_COOLDOWN_TICKS = 20L
        const val RUNNING_SPEED_MODIFIER = 0.45
        const val JUMP_VERTICAL_SPEED = 0.35
        const val DROP_VERTICAL_SPEED = 0.4
        const val YAW_STEP_DEGREES = 25F
        private val FLEE_ANGLES = doubleArrayOf(0.0, Math.PI / 4, -Math.PI / 4, Math.PI / 2, -Math.PI / 2)
    }
}
