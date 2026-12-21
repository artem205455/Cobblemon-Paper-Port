/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Original wild Pokémon behaviour data (`behaviour.combat`, `behaviour.herd`,
 * `behaviour.resting` and the species `ai` task list). This file keeps the
 * original field names, defaults and data-driven conditions so the wild
 * runtime only uses values supplied by the original Cobblemon resources.
 */
package com.cobblemon.paper.engine.behaviour

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.evolution.TimeRanges
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class WildTemperament {
    /**
     * Default Cobblemon temperament: `willFlee` is true and `willDefendSelf`
     * is false, so the Pokémon flees when hurt instead of fighting back.
     */
    PASSIVE,

    /** Neither flees nor defends itself (`willFlee=false`, `willDefendSelf=false`). */
    NEUTRAL,

    /** Defends itself or is an Alpha (`willDefendSelf=true` or `is_alpha`). */
    AGGRESSIVE,
}

/** Original `behaviour.combat` values and defaults from `CombatBehaviour`. */
data class CombatBehaviour(
    val willDefendSelf: Boolean = false,
    val willFlee: Boolean = true,
    val willDefendOwner: Boolean = false,
    val fightsMelee: Boolean = true,
) {
    fun temperament(isAlpha: Boolean): WildTemperament = when {
        willDefendSelf || isAlpha -> WildTemperament.AGGRESSIVE
        willFlee -> WildTemperament.PASSIVE
        else -> WildTemperament.NEUTRAL
    }

    /** Original `panics` preset condition: `will_flee && !will_defend_self`. */
    fun panics(): Boolean = willFlee && !willDefendSelf

    /** Original `retaliates` preset condition: `will_defend_self || is_alpha`. */
    fun retaliates(isAlpha: Boolean): Boolean = willDefendSelf || isAlpha

    companion object {
        fun parse(json: JsonObject?): CombatBehaviour? {
            if (json == null) return null
            return CombatBehaviour(
                willDefendSelf = json.bool("willDefendSelf") ?: false,
                willFlee = json.bool("willFlee") ?: true,
                willDefendOwner = json.bool("willDefendOwner") ?: false,
                fightsMelee = json.bool("fightsMelee") ?: true,
            )
        }
    }
}

/** Matches original `PokemonProperties` strings used by tolerated herd leaders. */
object PokemonSpec {
    fun matches(spec: String, pokemon: Pokemon): Boolean {
        val tokens = spec.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return false
        val species = Identifier.tryParse(tokens.first()) ?: return false
        if (pokemon.species.id.namespace != species.namespace ||
            !pokemon.species.id.path.equals(species.path, ignoreCase = true)
        ) {
            return false
        }
        val aspects = mutableSetOf<String>()
        pokemon.form.aspects.forEach { aspects.add(it.lowercase(Locale.ROOT)) }
        if (pokemon.isAlpha) aspects.add("alpha")
        if (pokemon.shiny) aspects.add("shiny")
        for (token in tokens.drop(1)) {
            val lower = token.lowercase(Locale.ROOT)
            if (lower.isEmpty()) continue
            var negated = false
            val key: String
            when {
                lower.startsWith("!") -> {
                    negated = true
                    key = lower.substring(1)
                }
                lower.contains("=") -> {
                    key = lower.substringBefore('=')
                    val value = lower.substringAfter('=')
                    negated = value == "false" || value == "0"
                }
                else -> key = lower
            }
            if (key.isEmpty()) continue
            val has = key in aspects
            if (negated && has) return false
            if (!negated && !has) return false
        }
        return true
    }
}

/** One original `herd.toleratedLeaders` entry. */
data class ToleratedLeader(
    val pokemon: String,
    val tier: Int = 0,
    val ignoresLevel: Boolean = false,
    val followDistance: IntRange? = null,
) {
    fun matches(follower: Pokemon, candidate: Pokemon): Boolean {
        if (!ignoresLevel && follower.level > candidate.level) return false
        return PokemonSpec.matches(pokemon, candidate)
    }

    companion object {
        fun parse(json: JsonObject): ToleratedLeader? {
            val pokemon = json.string("pokemon") ?: return null
            return ToleratedLeader(
                pokemon = pokemon,
                tier = json.int("tier") ?: 0,
                ignoresLevel = json.bool("ignoresLevel") ?: json.bool("ignores_level") ?: false,
                followDistance = parseIntRange(json.get("followDistance")) ?: parseStringRange(
                    json.string("followDistance"),
                ),
            )
        }
    }
}

data class HerdLeaderMatch(
    val pokemon: Pokemon,
    val definition: ToleratedLeader,
    val tier: Int,
    val followDistance: IntRange,
    val ignoresLevel: Boolean,
)

/** Original `behaviour.herd` data, including Alpha leadership priority. */
data class HerdBehaviour(
    val toleratedLeaders: List<ToleratedLeader> = emptyList(),
    val maxSize: Int = 0,
    val followDistance: IntRange = 4..8,
) {
    /**
     * Port of the original `HerdBehaviour.bestMatchLeader`: a higher tier is
     * preferred, ties go to the later entry, and an Alpha leader receives the
     * original +9001 priority bonus.
     */
    fun bestMatchLeader(follower: Pokemon, possibleLeader: Pokemon): HerdLeaderMatch? {
        var bestTier = 0
        var bestLeader: ToleratedLeader? = null
        for (leader in toleratedLeaders) {
            if (!leader.matches(follower, possibleLeader)) continue
            if (leader.tier > bestTier) {
                bestTier = leader.tier
                bestLeader = leader
            } else if (leader.tier == bestTier) {
                bestLeader = leader
            }
        }
        val matched = bestLeader ?: return null
        val tier = if (possibleLeader.isAlpha) matched.tier + 9001 else matched.tier
        return HerdLeaderMatch(
            pokemon = possibleLeader,
            definition = matched,
            tier = tier,
            followDistance = matched.followDistance ?: followDistance,
            ignoresLevel = matched.ignoresLevel,
        )
    }

    companion object {
        fun parse(json: JsonObject?): HerdBehaviour? {
            if (json == null) return null
            val leaders = mutableListOf<ToleratedLeader>()
            json.get("toleratedLeaders")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { element ->
                if (element.isJsonObject) ToleratedLeader.parse(element.asJsonObject)?.let(leaders::add)
            }
            return HerdBehaviour(
                toleratedLeaders = leaders,
                maxSize = (json.int("maxSize") ?: 0).coerceAtLeast(0),
                followDistance = parseStringRange(json.string("followDistance"))
                    ?: parseIntRange(json.get("followDistance"))
                    ?: 4..8,
            )
        }
    }
}

/** Original `behaviour.resting` data and `canSleepAt` rules. */
data class RestBehaviour(
    val canSleep: Boolean = false,
    val times: List<String> = listOf("night"),
    val blocks: List<String> = emptyList(),
    val biomes: List<String> = emptyList(),
    val fluids: List<String> = emptyList(),
    val light: IntRange = 0..15,
    val depth: String = "normal",
    val canSeeSky: Boolean? = null,
    val skyLight: IntRange? = null,
    val drowsyChance: Float = 1F / 30F,
    val rouseChance: Float = 1F / 240F,
    val willSleepOnBed: Boolean = false,
) {
    fun timeMatches(timeOfDay: Int): Boolean {
        if (times.isEmpty()) return true
        for (raw in times) {
            val range = raw.trim().lowercase(Locale.ROOT)
            if (range == "any" || range == "all") return true
            if (TimeRanges.contains(range, timeOfDay)) return true
        }
        return false
    }

    /** Port of the original `PokemonEntity.canSleepAt` condition list. */
    fun canSleepAt(world: WildWorld, x: Int, y: Int, z: Int): Boolean {
        if (!world.isAir(x, y, z)) return false
        if (world.blockLight(x, y, z) !in light) return false
        if (skyLight != null && world.skyLight(x, y, z) !in skyLight) return false
        if (blocks.isNotEmpty() && blocks.none { world.blockMatches(x, y, z, it) }) return false
        if (biomes.isNotEmpty() && biomes.none { world.biomeMatches(x, y, z, it) }) return false
        if (fluids.isEmpty()) {
            if (!world.isEmptyFluid(x, y + 1, z)) return false
        } else if (fluids.none { world.fluidMatches(x, y + 1, z, it) }) {
            return false
        }
        if (canSeeSky != null && world.canSeeSky(x, y, z) != canSeeSky) return false
        return true
    }

    /**
     * Combines the resting block conditions with the original SleepDepth:
     * `comatose` sleeps anywhere, `normal` only with no player within 16 blocks.
     */
    fun canSleepNow(
        world: WildWorld,
        x: Int,
        y: Int,
        z: Int,
        players: List<WildTarget>,
    ): Boolean {
        if (!canSleepAt(world, x, y, z)) return false
        if (depth == "comatose") return true
        return players.none { player ->
            player.alive && !player.spectator &&
                player.distanceSqTo(x + 0.5, y.toDouble(), z + 0.5) <= SLEEP_PLAYER_RANGE * SLEEP_PLAYER_RANGE
        }
    }

    /** Original `SleepDepth.normal.shouldWake`: a nearby non-sneaking player. */
    fun shouldWake(
        world: WildWorld,
        x: Int,
        y: Int,
        z: Int,
        players: List<WildTarget>,
    ): Boolean {
        if (!canSleepAt(world, x, y, z)) return true
        if (depth == "comatose") return false
        return players.any { player ->
            player.alive && !player.spectator && !player.sneaking &&
                player.distanceSqTo(x + 0.5, y.toDouble(), z + 0.5) <= SLEEP_PLAYER_RANGE * SLEEP_PLAYER_RANGE
        }
    }

    companion object {
        private const val SLEEP_PLAYER_RANGE = 16.0

        fun parse(json: JsonObject?): RestBehaviour? {
            if (json == null) return null
            val times = when (val element = json.get("times")) {
                null -> listOf("night")
                else -> when {
                    element.isJsonArray -> element.asJsonArray.mapNotNull {
                        if (it.isJsonPrimitive) it.asString.lowercase(Locale.ROOT) else null
                    }
                    element.isJsonPrimitive -> listOf(element.asString.lowercase(Locale.ROOT))
                    else -> listOf("night")
                }
            }
            return RestBehaviour(
                canSleep = json.bool("canSleep") ?: false,
                times = times,
                blocks = json.stringList("blocks"),
                biomes = json.stringList("biomes"),
                fluids = json.stringList("fluids"),
                light = parseStringRange(json.string("light")) ?: 0..15,
                depth = (json.string("depth") ?: "normal").lowercase(Locale.ROOT),
                canSeeSky = json.bool("canSeeSky"),
                skyLight = parseStringRange(json.string("skyLight")),
                drowsyChance = (json.double("drowsyChance") ?: (1.0 / 30.0)).toFloat(),
                rouseChance = (json.double("rouseChance") ?: (1.0 / 240.0)).toFloat(),
                willSleepOnBed = json.bool("willSleepOnBed") ?: false,
            )
        }
    }
}

/** Original `behaviour.blockInteract` (`BlockBehavior`) values. */
data class BlockInteractBehaviour(
    val immuneToSweetBerryBushBlock: Boolean = false,
    val immuneToCobwebBlock: Boolean = false,
    val canStandOnPowderSnow: Boolean = false,
    val canPathThroughSaccLeaves: Boolean = false,
) {
    companion object {
        fun parse(json: JsonObject?): BlockInteractBehaviour? {
            if (json == null) return null
            return BlockInteractBehaviour(
                immuneToSweetBerryBushBlock = json.bool("immuneToSweetBerryBushBlock") ?: false,
                immuneToCobwebBlock = json.bool("immuneToCobwebBlock") ?: false,
                canStandOnPowderSnow = json.bool("canStandOnPowderSnow") ?: false,
                canPathThroughSaccLeaves = json.bool("canPathThroughSaccLeaves")
                    ?: json.bool("canPathThroughSaccharineLeaves") ?: false,
            )
        }
    }
}

/** Aggregate original `behaviour` block for a species/form. */
data class WildBehaviour(
    val combat: CombatBehaviour = CombatBehaviour(),
    val herd: HerdBehaviour = HerdBehaviour(),
    val resting: RestBehaviour = RestBehaviour(),
    /** Original `behaviour.itemInteract.desiredItems` items a Pokémon eats or picks up. */
    val pickupItems: List<ObtainableItem> = emptyList(),
    /** Original `behaviour.blockInteract` block interaction flags. */
    val blockInteract: BlockInteractBehaviour = BlockInteractBehaviour(),
) {
    fun temperament(isAlpha: Boolean): WildTemperament = combat.temperament(isAlpha)

    companion object {
        val DEFAULT = WildBehaviour()

        fun parse(json: JsonObject?): WildBehaviour? {
            if (json == null) return null
            return WildBehaviour(
                combat = CombatBehaviour.parse(json.obj("combat")) ?: CombatBehaviour(),
                herd = HerdBehaviour.parse(json.obj("herd")) ?: HerdBehaviour(),
                resting = RestBehaviour.parse(json.obj("resting")) ?: RestBehaviour(),
                pickupItems = parseItemInteract(json.obj("itemInteract")),
                blockInteract = BlockInteractBehaviour.parse(json.obj("blockInteract")) ?: BlockInteractBehaviour(),
            )
        }

        /**
         * Form behaviour follows the original `FormPokemonBehaviour`: a present
         * block replaces the species block wholesale (with that block's own
         * defaults), while an absent block falls back to the species block.
         */
        fun parseForm(json: JsonObject?, parent: WildBehaviour): WildBehaviour? {
            if (json == null) return null
            return WildBehaviour(
                combat = if (json.has("combat")) {
                    CombatBehaviour.parse(json.obj("combat")) ?: CombatBehaviour()
                } else {
                    parent.combat
                },
                herd = if (json.has("herd")) {
                    HerdBehaviour.parse(json.obj("herd")) ?: HerdBehaviour()
                } else {
                    parent.herd
                },
                resting = if (json.has("resting")) {
                    RestBehaviour.parse(json.obj("resting")) ?: RestBehaviour()
                } else {
                    parent.resting
                },
                pickupItems = if (json.has("itemInteract")) {
                    parseItemInteract(json.obj("itemInteract"))
                } else {
                    parent.pickupItems
                },
                blockInteract = if (json.has("blockInteract")) {
                    BlockInteractBehaviour.parse(json.obj("blockInteract")) ?: BlockInteractBehaviour()
                } else {
                    parent.blockInteract
                },
            )
        }

        private fun parseItemInteract(json: JsonObject?): List<ObtainableItem> {
            if (json == null) return emptyList()
            val array = json.get("desiredItems")?.takeIf { it.isJsonArray }?.asJsonArray
                ?: json.get("pickup_items")?.takeIf { it.isJsonArray }?.asJsonArray
                ?: return emptyList()
            return array.mapNotNull { element ->
                if (!element.isJsonObject) return@mapNotNull null
                try {
                    ObtainableItem.parse(element.asJsonObject)
                } catch (_: RuntimeException) {
                    null
                }
            }
        }
    }
}

/**
 * An original species `ai` entity rule, currently the `hate_entity` and
 * `target_entity` task configurations. Conditions that only use the original
 * species/air predicates used by Cobblemon species data are evaluated.
 */
data class EntityTargetRule(
    val species: Identifier?,
    val requireAirAbove: Boolean = false,
    val chance: Double = 1.0,
    val range: Double = 24.0,
    val hates: Boolean = false,
) {
    fun matches(target: WildTarget, world: WildWorld): Boolean {
        val pokemon = target.pokemon ?: return false
        val wanted = species ?: return false
        if (pokemon.species.id != wanted) return false
        if (requireAirAbove) {
            val x = floor(target.x).toInt()
            val y = floor(target.y + 1.0).toInt()
            val z = floor(target.z).toInt()
            if (!world.isAir(x, y, z)) return false
        }
        return true
    }
}

/**
 * Original species-level `ai` tasks. It drives the species-specific Zangoose /
 * Seviper rivalry, Pidgeotto's airborne Magikarp targeting, hover heights,
 * grass eating, fox berry harvesting and bee behaviour flags.
 */
data class SpeciesAi(
    val behaviours: Set<String> = emptySet(),
    val variables: Map<String, Double> = emptyMap(),
    val hateTargets: List<EntityTargetRule> = emptyList(),
    val targets: List<EntityTargetRule> = emptyList(),
    val pointToSpawn: Boolean = false,
    val unhandled: List<String> = emptyList(),
) {
    fun hasBehaviour(name: String): Boolean {
        val wanted = name.removePrefix("cobblemon:").lowercase(Locale.ROOT)
        return behaviours.any { it.removePrefix("cobblemon:").lowercase(Locale.ROOT) == wanted }
    }

    val eatsGrass: Boolean get() = hasBehaviour("pokemon_eats_grass")
    val fox: Boolean get() = hasBehaviour("pokemon_fox")
    val bee: Boolean get() = hasBehaviour("pokemon_bee")
    val fightsMelee: Boolean get() = hasBehaviour("fights_melee")
    val hoverMinHeight: Int get() = variables["hover_wander_minimum_height"]?.toInt() ?: 0
    val hoverMaxHeight: Int get() = variables["hover_wander_maximum_height"]?.toInt() ?: 6

    val allTargetRules: List<EntityTargetRule> get() = targets + hateTargets

    companion object {
        val EMPTY = SpeciesAi()
    }
}

object SpeciesAiParser {
    fun parse(element: JsonElement?): SpeciesAi? {
        if (element == null || !element.isJsonArray) return null
        val behaviours = mutableSetOf<String>()
        val variables = mutableMapOf<String, Double>()
        val hateTargets = mutableListOf<EntityTargetRule>()
        val targets = mutableListOf<EntityTargetRule>()
        val unhandled = mutableListOf<String>()
        var pointToSpawn = false

        fun parseTask(task: JsonElement) {
            if (task.isJsonPrimitive && task.asJsonPrimitive.isString) {
                val name = task.asString.removePrefix("cobblemon:").lowercase(Locale.ROOT)
                if (name == "point_to_spawn") pointToSpawn = true
                return
            }
            if (!task.isJsonObject) return
            val json = task.asJsonObject
            val type = (json.string("type") ?: "").removePrefix("cobblemon:").lowercase(Locale.ROOT)
            when (type) {
                "hate_entity" -> parseTargetRule(json, hates = true, variables)?.let(hateTargets::add)
                "target_entity" -> parseTargetRule(json, hates = false, variables)?.let(targets::add)
                "apply_behaviours" -> {
                    json.get("behaviours")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { item ->
                        if (item.isJsonPrimitive) behaviours.add(item.asString.lowercase(Locale.ROOT))
                    }
                }
                "set_variables" -> {
                    val values = json.obj("variableValues") ?: return
                    for ((key, value) in values.entrySet()) {
                        val number = value.asDoubleOrNull() ?: continue
                        variables[key] = number
                    }
                }
                "add_tasks_to_activity" -> {
                    val tasksByPriority = json.obj("tasksByPriority") ?: return
                    for ((_, list) in tasksByPriority.entrySet()) {
                        if (!list.isJsonArray) continue
                        list.asJsonArray.forEach(::parseTask)
                    }
                }
                else -> if (type.isNotEmpty()) unhandled.add(type)
            }
        }

        element.asJsonArray.forEach(::parseTask)
        return SpeciesAi(
            behaviours = behaviours,
            variables = variables,
            hateTargets = hateTargets,
            targets = targets,
            pointToSpawn = pointToSpawn,
            unhandled = unhandled,
        )
    }

    private fun parseTargetRule(
        json: JsonObject,
        hates: Boolean,
        variables: Map<String, Double>,
    ): EntityTargetRule? {
        val condition = json.string("entityCondition") ?: return null
        val match = Regex("species\\.identifier\\s*==\\s*['\"]([^'\"]+)['\"]").find(condition)
        val species = match?.groupValues?.get(1)?.let { Identifier.tryParse(it) }
        val requireAirAbove = condition.contains("is_air(") &&
            (condition.contains("y + 1") || condition.contains("y+1"))
        val chance = if (hates) {
            json.double("chance") ?: variables["predation_chance"] ?: 0.05
        } else {
            1.0
        }
        val range = json.double("range") ?: json.int("range")?.toDouble() ?: 24.0
        return EntityTargetRule(
            species = species,
            requireAirAbove = requireAirAbove,
            chance = chance.coerceIn(0.0, 1.0),
            range = range.coerceAtLeast(1.0),
            hates = hates,
        )
    }
}

/** Original `PokemonServerDelegate` health/damage curves used by wild melee. */
object WildCombat {
    fun maxHealth(maxHp: Int): Int = when {
        maxHp <= 1 -> 1
        maxHp < 12 -> 6
        else -> sqrt(maxHp.toDouble().pow(1.402)).roundToInt()
    }

    fun attackDamage(attack: Int): Int {
        if (attack < 10) return 1
        return ceil(sqrt((attack - 10).toDouble().pow(0.875))).toInt().coerceAtLeast(1)
    }
}

private fun parseStringRange(text: String?): IntRange? {
    val raw = text?.trim() ?: return null
    if (raw.isEmpty()) return null
    val dash = raw.indexOf('-')
    if (dash <= 0) {
        val value = raw.toIntOrNull() ?: return null
        return value..value
    }
    val min = raw.substring(0, dash).trim().toIntOrNull() ?: return null
    val max = raw.substring(dash + 1).trim().toIntOrNull() ?: return null
    if (max < min) return null
    return min..max
}

private fun parseIntRange(element: JsonElement?): IntRange? {
    if (element == null || !element.isJsonPrimitive) return null
    val primitive = element.asJsonPrimitive
    if (primitive.isNumber) {
        val value = primitive.asInt
        return value..value
    }
    if (primitive.isString) return parseStringRange(primitive.asString)
    return null
}

private fun JsonElement.asDoubleOrNull(): Double? {
    if (!isJsonPrimitive) return null
    val primitive = asJsonPrimitive
    return when {
        primitive.isNumber -> primitive.asDouble
        primitive.isString -> primitive.asString.trim().toDoubleOrNull()
        else -> null
    }
}

private fun JsonObject.obj(name: String): JsonObject? =
    get(name)?.takeIf { it.isJsonObject }?.asJsonObject

private fun JsonObject.string(name: String): String? =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

private fun JsonObject.int(name: String): Int? =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt

private fun JsonObject.double(name: String): Double? =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble

private fun JsonObject.bool(name: String): Boolean? {
    val element = get(name) ?: return null
    if (!element.isJsonPrimitive) return null
    val primitive = element.asJsonPrimitive
    return when {
        primitive.isBoolean -> primitive.asBoolean
        primitive.isString -> primitive.asString.trim().lowercase(Locale.ROOT) == "true"
        primitive.isNumber -> primitive.asInt > 0
        else -> null
    }
}

private fun JsonObject.stringList(key: String): List<String> {
    val element = get(key) ?: return emptyList()
    return when {
        element.isJsonPrimitive && element.asJsonPrimitive.isString -> listOf(element.asString)
        element.isJsonArray -> element.asJsonArray.mapNotNull { item ->
            when {
                item.isJsonPrimitive -> item.asString
                item.isJsonObject -> item.asJsonObject.string("name")
                else -> null
            }
        }
        else -> emptyList()
    }
}
