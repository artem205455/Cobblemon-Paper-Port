/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Server-side rules for the original owned Pokémon behaviour
 * (`pokemon_owned.json`), trainer-bed sleeping, owner defence, pasture
 * conflict targeting, item pickup/eating, saccharine-log slathering and
 * wool visibility. The Paper services feed live world state into these rules
 * so the original mechanics run without a Minecraft mod client.
 */
package com.cobblemon.paper.engine.behaviour

import com.cobblemon.paper.engine.pokemon.Pokemon
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt
import kotlin.random.Random

/** Shared constants from the original Cobblemon config and AI tasks. */
object OwnedBehaviour {
    const val TRAINER_BED_DISTANCE = 12.0
    const val TRAINER_BED_WALK_SPEED = 0.35
    const val SLEEP_DISTANCE = 1.5
    const val ITEM_SENSOR_RADIUS = 16.0
    const val ITEM_SENSOR_VERTICAL_RADIUS = 8.0
    const val ITEM_MAX_TRAVEL_DISTANCE = 16.0
    const val ITEM_SENSOR_INTERVAL_TICKS = 30L
    const val EAT_MAX_DURATION_TICKS = 60
    const val EAT_COOLDOWN_TICKS = 120
    const val ATTACK_RANGE = 2.5
    const val ATTACK_COOLDOWN_TICKS = 20L
    const val OWNED_DEFEND_RANGE = 16.0
    /** Original config default `pastureMaxWanderDistance = 32`. */
    const val PASTURE_MAX_WANDER_DISTANCE = 32.0
    const val PASTURE_MAX_PER_CHUNK = 4.0
    const val PASTURE_BLOCK_UPDATE_TICKS = 40L
    const val PASTURE_TELEPORT_HEIGHT_ALLOWANCE = 4.0
    const val PASTURE_BLOCK_UPDATE_INTERVAL_TICKS = 40L
    /** Original config defaults `honeySlatherAlphaChance = 100`, `honeySlatherShinyChance = 4000`. */
    const val HONEY_SLATHER_ALPHA_CHANCE = 100
    const val HONEY_SLATHER_SHINY_CHANCE = 4000
}

/**
 * Original `Tethering` roam box. The original check is
 * `AABB(minRoamPos, maxRoamPos).contains(target.blockPosition().center)`,
 * which is what [canRoamTo] evaluates.
 */
data class RoamBox(
    val minX: Double,
    val minY: Double,
    val minZ: Double,
    val maxX: Double,
    val maxY: Double,
    val maxZ: Double,
) {
    fun contains(x: Double, y: Double, z: Double): Boolean =
        x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ

    /** Original `Tethering.canRoamTo(pos)`: the block's center must be inside the box. */
    fun canRoamTo(blockX: Int, blockY: Int, blockZ: Int): Boolean =
        contains(blockX + 0.5, blockY + 0.5, blockZ + 0.5)

    fun canRoamTo(x: Double, y: Double, z: Double): Boolean =
        contains(floor(x).toInt() + 0.5, floor(y).toInt() + 0.5, floor(z).toInt() + 0.5)

    fun clamp(x: Double, y: Double, z: Double): Triple<Double, Double, Double> = Triple(
        x.coerceIn(minX, maxX),
        y.coerceIn(minY, maxY),
        z.coerceIn(minZ, maxZ),
    )

    companion object {
        fun around(
            blockX: Int,
            blockY: Int,
            blockZ: Int,
            radius: Double = OwnedBehaviour.PASTURE_MAX_WANDER_DISTANCE,
        ): RoamBox = RoamBox(
            minX = blockX + 0.5 - radius,
            minY = blockY - radius,
            minZ = blockZ + 0.5 - radius,
            maxX = blockX + 0.5 + radius,
            maxY = blockY + radius,
            maxZ = blockZ + 0.5 + radius,
        )
    }
}

data class OwnedAttacker(
    val id: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val isPlayer: Boolean,
    val alive: Boolean,
    val visible: Boolean,
    val lastHurtOwner: Boolean,
    val targetingOwner: Boolean,
    val attackTargetOwner: Boolean,
    val distanceSq: Double,
)

data class HostileMob(
    val id: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val alive: Boolean,
    val isMob: Boolean,
    val isEnemy: Boolean,
    val isSlime: Boolean = false,
    val isPiglin: Boolean = false,
    val isCreeper: Boolean = false,
)

/** The owned-behaviour task conditions from the original brain tasks. */
object OwnedTaskRules {
    fun isOwned(isWild: Boolean): Boolean = !isWild

    fun appliesOwnedFollow(isWild: Boolean): Boolean = !isWild

    fun appliesSleepOnBed(isWild: Boolean, willSleepOnBed: Boolean): Boolean =
        !isWild && willSleepOnBed

    fun appliesPastureConflict(isWild: Boolean, isPastured: Boolean, conflictEnabled: Boolean): Boolean =
        !isWild && isPastured && conflictEnabled

    fun appliesDefendOwner(isWild: Boolean, isInParty: Boolean, willDefendOwner: Boolean): Boolean =
        !isWild && isInParty && willDefendOwner

    /**
     * Original `DefendOwnerSensor`: non-player attackers that hurt the owner,
     * target the owner or have the owner as their brain attack target. The
     * nearest visible match becomes `NEAREST_VISIBLE_ATTACKER`.
     */
    fun nearestOwnerAttacker(candidates: List<OwnedAttacker>): OwnedAttacker? =
        candidates.asSequence()
            .filter { !it.isPlayer && it.alive && it.visible }
            .filter { it.lastHurtOwner || it.targetingOwner || it.attackTargetOwner }
            .minByOrNull { it.distanceSq }

    /** Original `DefendOwnerTask`: only sets the target when no target is present. */
    fun shouldAdoptAttackTarget(hasAttackTarget: Boolean, hasAttacker: Boolean): Boolean =
        !hasAttackTarget && hasAttacker

    /** Original `SwitchToFightTask`: an attack target on non-peaceful difficulty starts fighting. */
    fun shouldSwitchToFight(hasAttackTarget: Boolean, peaceful: Boolean): Boolean =
        hasAttackTarget && !peaceful

    /** Original `SwitchFromFightTask`: no attack target returns to the default activity. */
    fun shouldSwitchFromFight(hasAttackTarget: Boolean): Boolean = !hasAttackTarget

    /**
     * Original `AttackHostileMobsTask` valid-target filter: hostile, non-player
     * living mobs, alive, excluding slimes, piglins and creepers. Existing
     * targets are kept only while alive and inside the pasture roam box.
     */
    fun isValidHostileTarget(mob: HostileMob, tether: RoamBox?): Boolean {
        if (!mob.isMob || !mob.isEnemy || !mob.alive) return false
        if (mob.isSlime || mob.isPiglin || mob.isCreeper) return false
        if (tether != null && !tether.canRoamTo(mob.x, mob.y, mob.z)) return false
        return true
    }

    fun nearestHostile(
        fromX: Double,
        fromY: Double,
        fromZ: Double,
        mobs: List<HostileMob>,
        tether: RoamBox? = null,
    ): HostileMob? = mobs.asSequence()
        .filter { isValidHostileTarget(it, tether) }
        .minByOrNull {
            val dx = it.x - fromX
            val dy = it.y - fromY
            val dz = it.z - fromZ
            dx * dx + dy * dy + dz * dz
        }

    fun shouldKeepTarget(target: HostileMob?, tether: RoamBox?): Boolean =
        target != null && target.alive && (tether == null || tether.canRoamTo(target.x, target.y, target.z))

    /** Original `SwitchToSleepOnTrainerBedTask`: owner sleeping within 12 blocks. */
    fun shouldGoToTrainerBed(ownerSleeping: Boolean, ownerDistance: Double): Boolean =
        ownerSleeping && ownerDistance <= OwnedBehaviour.TRAINER_BED_DISTANCE

    /** Original `SleepIfOnTrainerBedTask`: close enough to the bed and not walking. */
    fun shouldSleepOnBed(
        ownerSleeping: Boolean,
        ownerDistance: Double,
        onBedBlock: Boolean,
        hasWalkTarget: Boolean,
    ): Boolean = ownerSleeping &&
        ownerDistance < OwnedBehaviour.SLEEP_DISTANCE &&
        onBedBlock &&
        !hasWalkTarget

    /** Original `SwitchFromSleepOnTrainerBedTask`: wake when the owner leaves the bed. */
    fun shouldWakeFromTrainerBed(ownerSleeping: Boolean): Boolean = !ownerSleeping
}

/**
 * Original `ObtainableItem` configuration entry. `item` is an item id, `tag`
 * an item tag and `condition` a Molang expression that the caller resolves.
 */
data class ObtainableItem(
    val item: String? = null,
    val tag: String? = null,
    val condition: String? = null,
    val pickupPriority: Int = 0,
    val fullnessValue: Int = 0,
    val returnItem: String? = null,
    val onUseEffect: String? = null,
) {
    fun matches(
        itemId: String,
        tagMatches: (String) -> Boolean = { false },
        conditionMatches: (String) -> Boolean = { false },
    ): Boolean {
        item?.let { return normalizeItem(it) == normalizeItem(itemId) }
        tag?.let { return tagMatches(normalizeTag(it)) }
        condition?.let { return conditionMatches(it) }
        return false
    }

    companion object {
        fun match(
            items: List<ObtainableItem>,
            itemId: String,
            tagMatches: (String) -> Boolean = { false },
            conditionMatches: (String) -> Boolean = { false },
        ): ObtainableItem? = items.firstOrNull {
            it.matches(itemId, tagMatches, conditionMatches)
        }

        fun parse(json: com.google.gson.JsonObject): ObtainableItem? {
            val rawItem = json.stringValue("item")
            val item = rawItem?.takeIf { !it.startsWith("#") }
            val tag = json.stringValue("tag")?.removePrefix("#")
                ?: rawItem?.takeIf { it.startsWith("#") }?.removePrefix("#")
            val condition = json.stringValue("condition")
            if (item == null && tag == null && condition == null) return null
            return ObtainableItem(
                item = item,
                tag = tag,
                condition = condition,
                pickupPriority = json.intValue("pickup_priority")
                    ?: json.intValue("pickupPriority") ?: 0,
                fullnessValue = json.intValue("fullness_value")
                    ?: json.intValue("fullnessValue") ?: 0,
                returnItem = json.stringValue("return_item")
                    ?: json.stringValue("returnItem"),
                onUseEffect = json.stringValue("on_use_effect")
                    ?: json.stringValue("onUseEffect"),
            )
        }
    }
}

/** Result of finishing an original held item use while eating. */
data class EatResult(
    val itemId: String?,
    val fullness: Int,
    val onUseEffect: String?,
    val dropItem: Boolean,
)

object PickupRules {
    /**
     * Original `apply_species_properties.molang` plus `apply_fox_properties.molang`:
     * species/form `behaviour.itemInteract.desiredItems`, and for foxes the
     * synthetic fox-food, regular-food and generic-item entries.
     */
    fun effectiveItems(pokemon: Pokemon): List<ObtainableItem> {
        val items = mutableListOf<ObtainableItem>()
        if (pokemon.species.ai.fox) {
            items.add(
                ObtainableItem(
                    tag = "minecraft:fox_food",
                    pickupPriority = 5,
                    fullnessValue = 2,
                    onUseEffect = "q.entity.heal(2)",
                ),
            )
            items.add(
                ObtainableItem(
                    condition = "q.item.is_food()",
                    pickupPriority = 4,
                    fullnessValue = 1,
                    onUseEffect = "q.entity.heal(1)",
                ),
            )
            items.add(ObtainableItem(condition = "true", pickupPriority = 1, fullnessValue = 0))
        }
        items.addAll(pokemon.form.behaviour.pickupItems)
        return items
    }

    fun heldPriority(
        items: List<ObtainableItem>,
        heldItem: String?,
        tagMatches: (String) -> Boolean = { false },
        conditionMatches: (String) -> Boolean = { false },
    ): Int {
        if (heldItem.isNullOrBlank()) return 0
        return ObtainableItem.match(items, heldItem, tagMatches, conditionMatches)
            ?.pickupPriority ?: 0
    }

    fun canSearch(
        mobGriefing: Boolean,
        canDropHeldItem: Boolean,
        disableWalkMemory: Boolean,
    ): Boolean = mobGriefing && canDropHeldItem && !disableWalkMemory

    /** True when the role is already holding the highest-priority obtainable item. */
    fun holdingBestItem(items: List<ObtainableItem>, heldPriority: Int): Boolean {
        if (items.isEmpty()) return true
        return heldPriority >= (items.maxOfOrNull { it.pickupPriority } ?: 0)
    }

    fun isWanted(
        items: List<ObtainableItem>,
        heldPriority: Int,
        itemId: String,
        distance: Double,
        lineOfSight: Boolean,
        tagMatches: (String) -> Boolean = { false },
        conditionMatches: (String) -> Boolean = { false },
    ): Boolean {
        if (!lineOfSight || distance > OwnedBehaviour.ITEM_MAX_TRAVEL_DISTANCE) return false
        val priority = ObtainableItem.match(items, itemId, tagMatches, conditionMatches)
            ?.pickupPriority ?: 0
        return priority > heldPriority
    }

    /** Original `PickUpItemTask` trigger conditions. */
    fun canPickUp(
        alive: Boolean,
        condition: Boolean,
        distance: Double,
        maxReach: Double,
        canDropHeldItem: Boolean,
    ): Boolean = alive && condition && distance <= maxReach && canDropHeldItem

    /** Original throw result: swapped-out held items drop with a 40 tick delay. */
    const val DROPPED_ITEM_PICKUP_DELAY_TICKS = 40
    const val DROPPED_ITEM_SOUND = "minecraft:entity.fox.spit"

    /** Original `EatHeldItemTask` start conditions. */
    fun canStartEating(
        heldItem: String?,
        isFood: Boolean,
        cooldownElapsed: Boolean,
        busy: Boolean,
        full: Boolean,
    ): Boolean = !heldItem.isNullOrBlank() && isFood && cooldownElapsed && !busy && !full

    fun canContinueEating(hasHeldItem: Boolean, full: Boolean, busy: Boolean): Boolean =
        hasHeldItem && !full && !busy

    /**
     * Original finish-eating rules: a configured return item replaces the held
     * item, otherwise food items leave an empty hand while non-food items that
     * return themselves stay as they are. Negative-priority results are dropped.
     */
    fun finishEating(
        originalItem: String?,
        finishUsingResult: String?,
        config: ObtainableItem?,
        resultPriority: Int?,
    ): EatResult {
        val configuredReturn = config?.returnItem?.takeIf { it.isNotBlank() }
        val result = when {
            configuredReturn != null -> configuredReturn
            finishUsingResult.isNullOrBlank() || finishUsingResult == originalItem -> null
            else -> finishUsingResult
        }
        return EatResult(
            itemId = result,
            fullness = config?.fullnessValue ?: 0,
            onUseEffect = config?.onUseEffect,
            dropItem = result != null && (resultPriority ?: 0) < 0,
        )
    }
}

/**
 * Original `SaccharineLogSlatheredInfluence`/`SaccharineLogSlatheredDetector`
 * rules. A wild Pokémon spawning within 32 blocks of a slathered saccharine log
 * receives `honey_drenched`, a 5% hidden-ability roll and configurable
 * shiny/alpha rolls. The first spawn near the block consumes the slathering,
 * moving the Pokémon to a safe spot, sending particles, playing the burp sound
 * and restoring a normal saccharine log with the same axis.
 */
object SaccharineLogRules {
    const val HONEY_DRENCHED_ASPECT = "honey_drenched"
    const val SACCHARINE_LOG_SLATHERED_MARKER = "saccharine_log_slathered"
    const val HIDDEN_ABILITY_CHANCE = 0.05
    const val SAFE_BLOCK_SEARCH_DISTANCE = 10
    const val DETECTION_RANGE = 32

    fun shouldAffectSpawn(hasHoneyDrenchedAspect: Boolean, abilityIsLowestPriority: Boolean): Boolean =
        !hasHoneyDrenchedAspect && !abilityIsLowestPriority

    fun rollHiddenAbility(random: Random, chance: Double = HIDDEN_ABILITY_CHANCE): Boolean =
        chance > 0.0 && random.nextDouble() <= chance

    /** Original honey roll: `chance` is a 1-in-N value from the config. */
    fun rollOneIn(random: Random, chance: Int): Boolean =
        chance > 0 && random.nextInt(chance) == 0

    fun rollShiny(random: Random, shiny: Boolean, chance: Int): Boolean =
        !shiny && rollOneIn(random, chance)

    fun rollAlpha(random: Random, isAlpha: Boolean, chance: Int): Boolean =
        !isAlpha && rollOneIn(random, chance)

    /**
     * Original half-circle search in front of the slathered log. The mutable
     * [isSafe] predicate receives candidate block coordinates and should check
     * collision and the block below (air when not in water, water when the
     * spawning Pokémon is in water).
     */
    fun searchInHalfCircle(
        centerX: Int,
        centerY: Int,
        centerZ: Int,
        directionX: Int,
        directionY: Int,
        directionZ: Int,
        searchRadius: Int,
        isSafe: (Int, Int, Int) -> Boolean,
    ): Triple<Int, Int, Int>? {
        val radiusSq = searchRadius * searchRadius
        for (dx in -searchRadius..searchRadius) {
            for (dz in -searchRadius..searchRadius) {
                if (dx * dx + dz * dz > radiusSq) continue
                if (dx * directionX + dz * directionZ < 0) continue
                val x = centerX + dx
                val y = centerY
                val z = centerZ + dz
                if (isSafe(x, y, z)) return Triple(x, y, z)
            }
        }
        return null
    }

    /**
     * Original `attemptSafeMove`: starts one block in front of the log, then
     * searches down to ten blocks below for each radius from 0 to 10.
     */
    fun attemptSafeMove(
        startX: Int,
        startY: Int,
        startZ: Int,
        directionX: Int,
        directionY: Int,
        directionZ: Int,
        isSafe: (Int, Int, Int) -> Boolean,
    ): Triple<Int, Int, Int>? {
        val originalX = startX + directionX
        val originalY = startY + directionY
        val originalZ = startZ + directionZ
        for (radius in 0..SAFE_BLOCK_SEARCH_DISTANCE) {
            var currentY = originalY
            repeat(SAFE_BLOCK_SEARCH_DISTANCE) {
                val spot = searchInHalfCircle(
                    centerX = originalX,
                    centerY = currentY,
                    centerZ = originalZ,
                    directionX = directionX,
                    directionY = directionY,
                    directionZ = directionZ,
                    searchRadius = radius,
                    isSafe = isSafe,
                )
                if (spot != null) return spot
                currentY -= 1
            }
        }
        return null
    }

    fun detectionSearchRange(length: Double, width: Double): Int =
        DETECTION_RANGE + ceil(sqrt(length * length + width * width)).toInt()

    fun isWithinDetectionRange(spawnX: Double, spawnY: Double, spawnZ: Double, logX: Double, logY: Double, logZ: Double, range: Int = DETECTION_RANGE): Boolean {
        val dx = spawnX - logX
        val dy = spawnY - logY
        val dz = spawnZ - logZ
        return dx * dx + dy * dy + dz * dz <= range.toDouble() * range.toDouble()
    }

    /** Applies the hidden-ability roll to a Pokémon when its form has hidden abilities. */
    fun applyHiddenAbility(pokemon: Pokemon, random: Random, chance: Double = HIDDEN_ABILITY_CHANCE): Boolean {
        if (!rollHiddenAbility(random, chance)) return false
        val hidden = pokemon.form.abilityPool.hidden
        if (hidden.isEmpty()) return false
        val chosen = hidden[random.nextInt(hidden.size)]
        pokemon.ability = com.cobblemon.paper.engine.core.Identifier.cobblemon(chosen.showdownId)
        return true
    }

    fun applyForcedAspect(pokemon: Pokemon): Boolean {
        if (pokemon.forcedAspects.any { it.equals(HONEY_DRENCHED_ASPECT, ignoreCase = true) }) return false
        pokemon.forcedAspects.add(HONEY_DRENCHED_ASPECT)
        return true
    }
}

/**
 * Original SaccharineLeafBlock random-tick, waterlogging and ambient-drip
 * rules: honey moves one age level downward through adjacent leaf blocks,
 * flowing water resets honey and emits destroy particles, and honey-bearing
 * leaves drip ambient honey particles.
 */
object SaccharineLeafRules {
    const val MAX_AGE = 2

    data class Transfer(
        val newAge: Int,
        val belowAge: Int,
        val belowLeafIndex: Int,
    )

    fun dripChancePerTick(age: Int): Double = when {
        age >= MAX_AGE -> 0.05
        age > 0 -> 0.025
        else -> 0.0
    }

    fun destroyParticleAmount(age: Int): Int = when {
        age >= MAX_AGE -> 30
        age > 0 -> 10
        else -> 0
    }

    fun waterlogged(age: Int): Pair<Boolean, Int> = (age > 0) to 0

    /**
     * Original randomTick scan: air blocks are skipped, the first non-air block
     * stops the scan unless it is a leaf block with room below maximum age.
     * [belowAges] uses null for air, -1 for a non-leaf block and 0..2 for a
     * leaf block.
     */
    fun findTransfer(age: Int, belowAges: List<Int?>): Transfer? {
        if (age <= 0) return null
        var leafIndex = -1
        for (below in belowAges.take(10)) {
            if (below == null) continue
            if (below < 0) return null
            leafIndex++
            if (below >= MAX_AGE) return null
            return Transfer(
                newAge = age - 1,
                belowAge = below + 1,
                belowLeafIndex = leafIndex,
            )
        }
        return null
    }
}

/**
 * Original Bedrock poser hide-bone rules for species whose Java model classes
 * conditionally hide sheared wool. These are geometry/model rules, not resource
 * stubs: the rig runtime removes the original wool bone displays while the
 * Pokémon has the `sheared` flag feature and restores them when it regrows.
 */
object WoolVisibility {
    fun hiddenBones(speciesId: String, sheared: Boolean): Set<String> {
        if (!sheared) return emptySet()
        val species = speciesId.trim().lowercase(Locale.ROOT).substringAfter(':')
        return when (species) {
            "mareep" -> setOf("wool")
            "wooloo" -> setOf("wool_shearable")
            "dubwool" -> setOf("wool_shearable", "neck_wool_shearable")
            else -> emptySet()
        }
    }

    /** Original Mareep walk animation swaps to `ground_walk_sheared` when sheared. */
    fun preferredWalkClips(speciesId: String, sheared: Boolean): List<String> {
        val species = speciesId.trim().lowercase(Locale.ROOT).substringAfter(':')
        return if (species == "mareep" && sheared) {
            listOf("ground_walk_sheared", "ground_walk")
        } else {
            listOf("ground_walk")
        }
    }

    /** Original named `eat` animation on Wooloo and Dubwool. */
    fun eatClips(speciesId: String): List<String> {
        val species = speciesId.trim().lowercase(Locale.ROOT).substringAfter(':')
        return when (species) {
            "wooloo", "dubwool" -> listOf("eat")
            else -> emptyList()
        }
    }

    /** Original Dubwool `sleep` and `faint` named clips. */
    fun poseClips(speciesId: String, poseState: String): List<String> {
        val species = speciesId.trim().lowercase(Locale.ROOT).substringAfter(':')
        if (species != "dubwool") return emptyList()
        return when (poseState.trim().lowercase(Locale.ROOT)) {
            "sleep" -> listOf("sleep")
            "faint" -> listOf("faint")
            else -> emptyList()
        }
    }
}

private fun normalizeItem(value: String): String =
    value.trim().lowercase(Locale.ROOT).removePrefix("minecraft:")

private fun normalizeTag(value: String): String =
    value.trim().lowercase(Locale.ROOT).removePrefix("#").removePrefix("minecraft:")

private fun com.google.gson.JsonObject.stringValue(name: String): String? =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

private fun com.google.gson.JsonObject.intValue(name: String): Int? =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
