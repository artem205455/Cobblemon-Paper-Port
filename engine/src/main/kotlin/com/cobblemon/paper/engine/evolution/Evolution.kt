/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Evolution and requirement data model ported from
 * api/pokemon/evolution/Evolution.kt and the pokemon/requirements files. The
 * JSON field names are the original Cobblemon names, so the original species
 * files are parsed without any conversion step.
 */
package com.cobblemon.paper.engine.evolution

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.moves.Moves
import com.cobblemon.paper.engine.moves.toShowdownId
import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.stats.Stats
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.util.Locale
import kotlin.random.Random

data class EvolutionResult(val species: Identifier, val aspects: Set<String>)

data class PreEvolution(val species: Identifier, val aspects: Set<String> = emptySet())

data class PartyMemberSnapshot(
    val species: Identifier,
    val aspects: Set<String> = emptySet(),
    val heldItem: Identifier? = null,
    val ability: Identifier? = null,
    val gender: Gender? = null,
    val level: Int = 1,
    val shiny: Boolean = false,
    val nature: String? = null,
    /** Elemental types of the Pokémon, matched by `type=...` properties. */
    val types: List<Identifier> = emptyList(),
) {
    companion object {
        fun of(pokemon: Pokemon): PartyMemberSnapshot = PartyMemberSnapshot(
            species = pokemon.species.id,
            aspects = pokemon.form.aspects,
            heldItem = pokemon.heldItem,
            ability = pokemon.ability,
            gender = pokemon.gender,
            level = pokemon.level,
            shiny = pokemon.shiny,
            nature = pokemon.effectiveNature.identifier.path,
            types = pokemon.form.types,
        )

        /** A stable string form of the snapshot, persisted with the Pokémon. */
        fun signatureOf(
            species: Identifier,
            aspects: Set<String>,
            heldItem: Identifier?,
            ability: Identifier?,
            gender: Gender?,
            level: Int,
            shiny: Boolean,
            nature: String?,
        ): String = listOf(
            species.toString(),
            aspects.sorted().joinToString(","),
            heldItem?.toString() ?: "",
            ability?.toString() ?: "",
            gender?.name ?: "",
            level.toString(),
            if (shiny) "1" else "0",
            nature ?: "",
        ).joinToString("|")

        fun fromSignature(signature: String): PartyMemberSnapshot? {
            val parts = signature.split('|')
            if (parts.size != 8) return null
            val species = Identifier.tryParse(parts[0]) ?: return null
            val aspects = parts[1].split(',').filter { it.isNotBlank() }.toSet()
            val heldItem = parts[2].takeIf { it.isNotBlank() }?.let(Identifier::tryParse)
            val ability = parts[3].takeIf { it.isNotBlank() }?.let(Identifier::tryParse)
            val gender = parts[4].takeIf { it.isNotBlank() }?.let { name ->
                Gender.entries.firstOrNull { it.name == name }
            }
            val level = parts[5].toIntOrNull() ?: 1
            val shiny = parts[6] == "1"
            val nature = parts[7].takeIf { it.isNotBlank() }
            return PartyMemberSnapshot(species, aspects, heldItem, ability, gender, level, shiny, nature)
        }
    }

    fun signature(): String = signatureOf(species, aspects, heldItem, ability, gender, level, shiny, nature)
}

/** Everything the requirement checks can observe about the current world and action. */
data class EvolutionContext(
    /** The item used on the Pokémon for an `item_interact` evolution. */
    val usedItem: Identifier? = null,
    val biome: Identifier? = null,
    /** Resolves a biome id or `#namespace:tag` reference against the current biome. */
    val biomeMatches: (String) -> Boolean = { spec -> directIdMatches(spec, biome) },
    /** Resolves a structure id or `#namespace:tag` reference against the current position. */
    val structureMatches: (String) -> Boolean = { spec -> directIdMatches(spec, null) },
    val world: Identifier? = null,
    /** Ticks in the Minecraft day, 0 until 24000. */
    val timeOfDay: Int? = null,
    /** FULL_MOON, WANING_GIBBOUS, ... matching Cobblemon's MoonPhase names. */
    val moonPhase: String? = null,
    val isRaining: Boolean? = null,
    val isThundering: Boolean? = null,
    /** The other Pokémon in the owner's party. */
    val party: List<PartyMemberSnapshot> = emptyList(),
    /** The item held in the owner's main hand. */
    val ownerHeldItem: Identifier? = null,
    val advancement: (Identifier) -> Boolean = { false },
    val blocksTraveled: Int? = null,
    val lastBattleCriticalHits: Int = 0,
    val lastUseMove: Identifier? = null,
    val lastUseMoveCount: Int = 0,
    val lastUsedMoveType: Identifier? = null,
    val lastDamageTaken: Int = 0,
    val lastRecoil: Int = 0,
    val lastDefeated: List<PartyMemberSnapshot> = emptyList(),
    /** The Pokémon received in a trade, for `trade` evolutions. */
    val tradedPokemon: PartyMemberSnapshot? = null,
)

private fun directIdMatches(spec: String, id: Identifier?): Boolean {
    if (spec.startsWith("#")) return false
    val target = id ?: return false
    return Identifier.tryParse(spec)?.let { it == target } ?: false
}

/** Matches held items by their Showdown id, ignoring namespace and underscores. */
data class ItemSpec(val ids: Set<String>) {
    fun matches(item: Identifier?): Boolean {
        val actual = item?.let { toShowdownId(it.path) } ?: return false
        return ids.contains(actual)
    }

    companion object {
        val EMPTY = ItemSpec(emptySet())

        fun of(vararg ids: String) = ItemSpec(ids.map { toShowdownId(it.substringAfter(':')) }.toSet())

        fun parse(element: JsonElement?): ItemSpec {
            if (element == null || element.isJsonNull) return EMPTY
            if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
                return of(element.asString)
            }
            if (element.isJsonObject) {
                val json = element.asJsonObject
                val ids = mutableSetOf<String>()
                json.get("items")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { item ->
                    if (item.isJsonPrimitive && item.asJsonPrimitive.isString) {
                        ids.add(toShowdownId(item.asString.substringAfter(':')))
                    } else if (item.isJsonObject) {
                        item.asJsonObject.get("item")?.takeIf { it.isJsonPrimitive }?.let {
                            ids.add(toShowdownId(it.asString.substringAfter(':')))
                        }
                    }
                }
                return ItemSpec(ids)
            }
            return EMPTY
        }
    }
}

/**
 * Matches the short Pokémon property strings used by evolution data, for
 * example `gender=female`, `bisharp held_item=cobblemon:kings_rock` or
 * `vyllon pattern=fancy`. Unknown keys are kept as aspects.
 */
class PokemonPropertiesMatcher private constructor(
    private val species: Identifier?,
    private val aspects: Set<String>,
    private val negatedAspects: Set<String>,
    private val gender: Gender?,
    private val levelMin: Int?,
    private val levelMax: Int?,
    private val shiny: Boolean?,
    private val nature: String?,
    private val heldItem: ItemSpec?,
    private val ability: String?,
    private val nickname: String?,
    private val types: List<Identifier>,
    private val featureEquals: Map<String, Int>,
    private val stringFeatureEquals: Map<String, String>,
) {
    fun matches(pokemon: Pokemon): Boolean {
        if (!matches(PartyMemberSnapshot.of(pokemon))) return false
        if (nickname != null && !nickname.equals(pokemon.nickname, ignoreCase = true)) return false
        if (featureEquals.any { (key, value) -> pokemon.features[key] != value }) return false
        if (stringFeatureEquals.any { (key, value) ->
                !pokemon.stringProperties[key].equals(value, ignoreCase = true) &&
                    !pokemon.form.aspects.contains("$key-${value.lowercase(Locale.ROOT)}")
            }
        ) return false
        return true
    }

    fun matches(snapshot: PartyMemberSnapshot): Boolean {
        if (species != null && snapshot.species != species) return false
        if (gender != null && snapshot.gender != null && snapshot.gender != gender) return false
        if (gender != null && snapshot.gender == null) return false
        if (levelMin != null && snapshot.level < levelMin) return false
        if (levelMax != null && snapshot.level > levelMax) return false
        if (shiny != null && snapshot.shiny != shiny) return false
        if (nature != null && !snapshot.nature.equals(nature, true)) return false
        if (heldItem != null && !heldItem.matches(snapshot.heldItem)) return false
        if (ability != null) {
            val actual = snapshot.ability?.let { toShowdownId(it.path) }
            if (actual != ability) return false
        }
        if (types.isNotEmpty() && snapshot.types.none { actual -> types.any { it == actual } }) return false
        if (!snapshot.aspects.containsAll(aspects)) return false
        if (negatedAspects.any { snapshot.aspects.contains(it) }) return false
        return true
    }

    override fun toString(): String = buildString {
        species?.let { append(it) }
        aspects.forEach { if (isNotEmpty()) append(' '); append(it) }
        negatedAspects.forEach { if (isNotEmpty()) append(' '); append('!').append(it) }
        gender?.let { if (isNotEmpty()) append(' '); append("gender=").append(it.name.lowercase(Locale.ROOT)) }
        levelMin?.let { if (isNotEmpty()) append(' '); append("level=").append(it) }
        shiny?.let { if (isNotEmpty()) append(' '); append("shiny=").append(it) }
    }

    companion object {
        val EMPTY = Builder().build()

        fun parse(value: String): PokemonPropertiesMatcher {
            val builder = Builder()
            value.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.forEach { token ->
                when {
                    token.startsWith("!") -> builder.negatedAspect(normalizeAspect(token.substring(1)))
                    token.contains('=') -> {
                        val key = token.substringBefore('=').trim().lowercase(Locale.ROOT)
                        val raw = token.substringAfter('=').trim()
                        when (key) {
                            "species" -> builder.species(Identifier.tryParse(raw))
                            "gender" -> builder.gender(parseGender(raw))
                            "level" -> parseRange(raw)?.let { (min, max) -> builder.level(min, max) }
                            "shiny" -> builder.shiny(raw.equals("true", true) || raw == "1")
                            "nature" -> builder.nature(raw.substringAfter(':').lowercase(Locale.ROOT))
                            "held_item", "helditem" -> builder.heldItem(ItemSpec.of(raw))
                            "ability" -> builder.ability(toShowdownId(raw))
                            "nickname", "nick" -> builder.nickname(raw)
                            "type" -> Identifier.tryParse(raw)?.let { builder.type(it) }
                            else -> {
                                val number = raw.toIntOrNull()
                                if (number != null) {
                                    builder.featureEquals(key, number)
                                } else {
                                    builder.stringFeatureEquals(key, raw)
                                }
                            }
                        }
                    }
                    token.equals("shiny", true) -> builder.shiny(true)
                    token.contains(':') || token.equals("normal", true) -> builder.species(Identifier.tryParse(token))
                    else -> when (token.lowercase(Locale.ROOT)) {
                        "male" -> builder.gender(Gender.MALE)
                        "female" -> builder.gender(Gender.FEMALE)
                        "genderless" -> builder.gender(Gender.GENDERLESS)
                        // The first bare word is the species in properties strings
                        // such as "gimmighoul gimmighoul_coins=999".
                        else -> if (builder.hasNoSpecies()) {
                            builder.species(Identifier.tryParse(token))
                        } else {
                            builder.aspect(normalizeAspect(token))
                        }
                    }
                }
            }
            return builder.build()
        }

        private fun normalizeAspect(token: String): String =
            token.trim().lowercase(Locale.ROOT).replace('_', '-').replace('=', '-')

        private fun parseGender(value: String): Gender? = when (value.lowercase(Locale.ROOT)) {
            "m", "male" -> Gender.MALE
            "f", "female" -> Gender.FEMALE
            "genderless", "unknown" -> Gender.GENDERLESS
            else -> null
        }

        private fun parseRange(value: String): Pair<Int, Int>? {
            val parts = value.split('-')
            return when (parts.size) {
                1 -> parts[0].toIntOrNull()?.let { it to it }
                2 -> {
                    val min = parts[0].toIntOrNull() ?: return null
                    val max = parts[1].toIntOrNull() ?: return null
                    min to max
                }
                else -> null
            }
        }
    }

    private class Builder {
        private var species: Identifier? = null
        private val aspects = mutableSetOf<String>()
        private val negatedAspects = mutableSetOf<String>()
        private var gender: Gender? = null
        private var levelMin: Int? = null
        private var levelMax: Int? = null
        private var shiny: Boolean? = null
        private var nature: String? = null
        private var heldItem: ItemSpec? = null
        private var ability: String? = null
        private var nickname: String? = null
        private val types = mutableListOf<Identifier>()
        private val featureEquals = mutableMapOf<String, Int>()
        private val stringFeatureEquals = mutableMapOf<String, String>()

        fun hasNoSpecies(): Boolean = species == null
        fun species(value: Identifier?) { if (value != null) species = value }
        fun aspect(value: String) { aspects.add(value) }
        fun negatedAspect(value: String) { negatedAspects.add(value) }
        fun gender(value: Gender?) { if (value != null) gender = value }
        fun level(min: Int, max: Int) { levelMin = min; levelMax = max }
        fun shiny(value: Boolean) { shiny = value }
        fun nature(value: String) { nature = value }
        fun heldItem(value: ItemSpec) { heldItem = value }
        fun ability(value: String) { ability = value }
        fun nickname(value: String) { nickname = value }
        fun type(value: Identifier) { if (value !in types) types.add(value) }
        fun featureEquals(key: String, value: Int) { featureEquals[key] = value }
        fun stringFeatureEquals(key: String, value: String) { stringFeatureEquals[key] = value }

        fun build() = PokemonPropertiesMatcher(
            species, aspects.toSet(), negatedAspects.toSet(), gender, levelMin, levelMax,
            shiny, nature, heldItem, ability, nickname, types.toList(), featureEquals.toMap(),
            stringFeatureEquals.toMap(),
        )
    }
}

enum class MoonPhase {
    FULL_MOON,
    WANING_GIBBOUS,
    LAST_QUARTER,
    WANING_CRESCENT,
    NEW_MOON,
    WAXING_CRESCENT,
    FIRST_QUARTER,
    WAXING_GIBBOUS;

    companion object {
        fun fromIndex(index: Int): MoonPhase = entries[Math.floorMod(index, entries.size)]
    }
}

sealed interface Requirement {
    fun check(pokemon: Pokemon, context: EvolutionContext): Boolean
    fun describe(): String

    data class Level(val minLevel: Int = 1, val maxLevel: Int = Int.MAX_VALUE) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) = pokemon.level in minLevel..maxLevel
        override fun describe() = if (maxLevel == Int.MAX_VALUE) "level >= $minLevel" else "level $minLevel..$maxLevel"
    }

    data class Friendship(val amount: Int) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) = pokemon.friendship >= amount
        override fun describe() = "friendship >= $amount"
    }

    data class HeldItem(val item: ItemSpec) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) = item.matches(pokemon.heldItem)
        override fun describe() = "held item in ${item.ids}"
    }

    data class HasMove(val move: String) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) =
            pokemon.moves.any { toShowdownId(it.move.path) == move }
        override fun describe() = "knows move $move"
    }

    data class Biome(val condition: String?, val anticondition: String?) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) =
            (condition == null || context.biomeMatches(condition)) &&
                (anticondition == null || !context.biomeMatches(anticondition))
        override fun describe() = "biome $condition" + (anticondition?.let { " (not $it)" } ?: "")
    }

    data class TimeRange(val range: String) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) =
            context.timeOfDay?.let { TimeRanges.contains(range, it) } ?: false
        override fun describe() = "time $range"
    }

    data class Weather(val isRaining: Boolean?, val isThundering: Boolean?) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) = when {
            isRaining == true && context.isRaining != true -> false
            isRaining == false && context.isRaining == true -> false
            isThundering == true && context.isThundering != true -> false
            isThundering == false && context.isThundering == true -> false
            else -> true
        }
        override fun describe() = "weather rain=$isRaining thunder=$isThundering"
    }

    data class MoonPhaseRequirement(val phase: MoonPhase) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) =
            context.moonPhase?.equals(phase.name, true) == true
        override fun describe() = "moon phase $phase"
    }

    data class StatCompare(val highStat: String, val lowStat: String) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean {
            val high = Stats.fromKey(highStat) ?: return false
            val low = Stats.fromKey(lowStat) ?: return false
            return pokemon.getStat(high) > pokemon.getStat(low)
        }
        override fun describe() = "$highStat > $lowStat"
    }

    data class StatEqual(val statOne: String, val statTwo: String) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean {
            val one = Stats.fromKey(statOne) ?: return false
            val two = Stats.fromKey(statTwo) ?: return false
            return pokemon.getStat(one) == pokemon.getStat(two)
        }
        override fun describe() = "$statOne == $statTwo"
    }

    data class PartyMember(val target: PokemonPropertiesMatcher, val contains: Boolean) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean {
            val has = context.party.any { member -> target.matches(member) }
            return contains == has
        }
        override fun describe() = "party ${if (contains) "contains" else "lacks"} $target"
    }

    data class Negate(val inner: Requirement) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) = !inner.check(pokemon, context)
        override fun describe() = "not (${inner.describe()})"
    }

    data class AnyOf(val possibilities: List<Requirement>) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) =
            possibilities.any { it.check(pokemon, context) }
        override fun describe() = possibilities.joinToString(" or ", "(", ")") { it.describe() }
    }

    data class Chance(val chance: Double, val random: Random = Random.Default) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) = random.nextDouble() < chance
        override fun describe() = "${(chance * 100).toInt()}% chance"
    }

    data class UseMove(val move: String, val amount: Int) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean =
            pokemon.evolutionProgress("use_move:$move") >= amount ||
                (context.lastUseMove?.let { toShowdownId(it.path) } == move && context.lastUseMoveCount >= amount)
        override fun describe() = "used $move $amount time(s)"
    }

    data class DamageTaken(val amount: Int) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) =
            pokemon.evolutionProgress("damage_taken") >= amount || context.lastDamageTaken >= amount
        override fun describe() = "damage taken >= $amount"
    }

    data class Recoil(val amount: Int) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) =
            pokemon.evolutionProgress("recoil") >= amount || context.lastRecoil >= amount
        override fun describe() = "recoil >= $amount"
    }

    data class Defeat(val target: PokemonPropertiesMatcher, val amount: Int) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean {
            val defeated = pokemon.defeatedSnapshots().count { target.matches(it) } +
                context.lastDefeated.count { target.matches(it) }
            return defeated >= amount
        }
        override fun describe() = "defeated $amount $target"
    }

    data class Properties(val target: PokemonPropertiesMatcher) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) = target.matches(pokemon)
        override fun describe() = "properties $target"
    }

    data class Structure(val condition: String?, val anticondition: String?) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) =
            (condition == null || context.structureMatches(condition)) &&
                (anticondition == null || !context.structureMatches(anticondition))
        override fun describe() = "structure $condition" + (anticondition?.let { " (not $it)" } ?: "")
    }

    data class Advancement(val required: Identifier) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) = context.advancement(required)
        override fun describe() = "advancement $required"
    }

    data class OwnerHoldsItem(val item: ItemSpec) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) = item.matches(context.ownerHeldItem)
        override fun describe() = "owner holds item in ${item.ids}"
    }

    data class World(val identifier: Identifier) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) = context.world == identifier
        override fun describe() = "dimension $identifier"
    }

    data class BattleCriticalHits(val amount: Int) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) =
            pokemon.evolutionProgress("critical_hits") >= amount || context.lastBattleCriticalHits >= amount
        override fun describe() = "critical hits in a battle >= $amount"
    }

    data class BlocksTraveled(val amount: Int) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) =
            pokemon.evolutionProgress("blocks_traveled") >= amount || (context.blocksTraveled ?: 0) >= amount
        override fun describe() = "blocks traveled >= $amount"
    }

    data class MoveType(val type: Identifier) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean =
            context.lastUsedMoveType == type
        override fun describe() = "last used move type $type"
    }

    /** Original `has_move_type`: the Pokémon knows any move of the given type. */
    data class HasMoveType(val type: Identifier) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean =
            pokemon.moves.any { slot ->
                val template = Moves.getByName(slot.move.path) ?: return@any false
                template.elementalType == type ||
                    template.elementalType.path.equals(type.path, ignoreCase = true)
            }
        override fun describe() = "knows a ${type.path}-type move"
    }

    /** Original `property_range`: a numeric feature is within the range. */
    data class PropertyRange(val feature: String, val range: IntRange) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean {
            val value = pokemon.features[feature] ?: return false
            return value in range
        }
        override fun describe() = "species feature $feature in $range"
    }

    enum class AttackDefenceRatio { ATTACK_HIGHER, DEFENCE_HIGHER, EQUAL }

    data class AttackDefenceRatioRequirement(val ratio: AttackDefenceRatio = AttackDefenceRatio.ATTACK_HIGHER) :
        Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean = when (ratio) {
            AttackDefenceRatio.ATTACK_HIGHER -> pokemon.attack > pokemon.defence
            AttackDefenceRatio.DEFENCE_HIGHER -> pokemon.defence > pokemon.attack
            AttackDefenceRatio.EQUAL -> pokemon.attack == pokemon.defence
        }
        override fun describe() = "attack/defence relation $ratio"
    }


    /** A requirement variant introduced by a future datapack that this port does not know yet. */
    data class Unknown(val variant: String, val raw: String) : Requirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext) = true
        override fun describe() = "unresolved($variant)"
    }
}

/** Cobblemon's named evolution and spawning time ranges. */
object TimeRanges {
    // Minecraft day times: 0 is sunrise, 12000 is sunset, 18000 is midnight.
    private val ranges: Map<String, IntRange> = mapOf(
        "day" to 0..11999,
        "dusk" to 12000..13799,
        "night" to 13800..22499,
        "dawn" to 22500..23999,
    )

    fun contains(range: String, timeOfDay: Int): Boolean {
        val normalized = timeOfDay.coerceIn(0, 23999)
        val named = ranges[range.trim().lowercase(Locale.ROOT)]
        if (named != null) return normalized in named
        val parts = range.split('-')
        if (parts.size != 2) return false
        val min = parts[0].trim().toIntOrNull() ?: return false
        val max = parts[1].trim().toIntOrNull() ?: return false
        return normalized in min..max
    }
}

data class Evolution(
    val id: String,
    val variant: String,
    val result: EvolutionResult,
    val requirements: List<Requirement>,
    val requiredContext: String? = null,
    val consumeHeldItem: Boolean = false,
    val optional: Boolean = false,
    val learnableMoves: List<Identifier> = emptyList(),
    val permanent: Boolean = false,
    val shedder: EvolutionResult? = null,
) {
    val isLevelUp: Boolean get() = variant == "level_up" || variant == "passive"
    val isItemInteract: Boolean get() = variant == "item_interact"
    val isTrade: Boolean get() = variant == "trade"

    fun test(pokemon: Pokemon, context: EvolutionContext): Boolean {
        val contextMatches = when {
            isItemInteract -> {
                val required = requiredContext ?: return false
                val spec = ItemSpec.of(required)
                spec.ids.isNotEmpty() && spec.matches(context.usedItem)
            }
            isTrade -> {
                val traded = context.tradedPokemon ?: return false
                val matcher = requiredContext?.let(PokemonPropertiesMatcher::parse)
                matcher == null || matcher.matches(traded)
            }
            isLevelUp -> true
            else -> true
        }
        if (!contextMatches) return false
        return requirements.all { it.check(pokemon, context) }
    }

    fun describeRequirements(): String =
        requirements.joinToString(", ") { it.describe() }.ifEmpty { "none" }
}

/** Parses the original evolution and requirement JSON. */
object EvolutionJsonParser {
    fun parsePreEvolution(value: String): PreEvolution? {
        val result = parseResult(value) ?: return null
        return PreEvolution(result.species, result.aspects)
    }

    fun parseResult(value: String): EvolutionResult? {
        val tokens = value.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return null
        val species = Identifier.tryParse(tokens.first()) ?: return null
        val aspects = tokens.drop(1).map { token ->
            if (token.contains('=')) {
                val key = token.substringBefore('=').lowercase(Locale.ROOT)
                val raw = token.substringAfter('=').lowercase(Locale.ROOT)
                "$key-$raw"
            } else {
                token.lowercase(Locale.ROOT)
            }
        }.toSet()
        return EvolutionResult(species, aspects)
    }

    fun parseEvolution(json: JsonObject): Evolution? {
        val id = json.string("id") ?: return null
        val variant = json.string("variant") ?: return null
        val resultText = json.string("result") ?: return null
        val result = parseResult(resultText) ?: return null
        val requirements = parseRequirements(json.get("requirements"))
        val learnableMoves = json.stringArray("learnableMoves")
            .mapNotNull { Identifier.tryParse(it) }
        val shedder = json.string("shedder")?.let(::parseResult)
        return Evolution(
            id = id,
            variant = variant.lowercase(Locale.ROOT),
            result = result,
            requirements = requirements,
            requiredContext = json.string("requiredContext"),
            consumeHeldItem = json.bool("consumeHeldItem") ?: false,
            optional = json.bool("optional") ?: false,
            learnableMoves = learnableMoves,
            permanent = json.bool("permanent") ?: false,
            shedder = shedder,
        )
    }

    fun parseRequirements(element: JsonElement?): List<Requirement> {
        if (element == null || !element.isJsonArray) return emptyList()
        return element.asJsonArray.mapNotNull { item ->
            if (item.isJsonObject) parseRequirement(item.asJsonObject) else null
        }
    }

    fun parseRequirement(json: JsonObject): Requirement? {
        val variant = json.string("variant")?.lowercase(Locale.ROOT) ?: return null
        return when (variant) {
            "level" -> Requirement.Level(
                minLevel = json.int("minLevel") ?: 1,
                maxLevel = json.int("maxLevel") ?: Int.MAX_VALUE,
            )
            "friendship" -> Requirement.Friendship(json.int("amount") ?: 0)
            "held_item" -> Requirement.HeldItem(ItemSpec.parse(json.get("itemCondition")))
            "has_move" -> Requirement.HasMove(toShowdownId(json.string("move") ?: return null))
            "biome" -> Requirement.Biome(
                condition = json.string("biomeCondition"),
                anticondition = json.string("biomeAnticondition"),
            )
            "time_range" -> Requirement.TimeRange(json.string("range") ?: return null)
            "weather" -> Requirement.Weather(
                isRaining = json.bool("isRaining"),
                isThundering = json.bool("isThundering"),
            )
            "moon_phase" -> Requirement.MoonPhaseRequirement(
                MoonPhase.entries.firstOrNull { it.name.equals(json.string("moonPhase"), true) }
                    ?: return null
            )
            "stat_compare" -> Requirement.StatCompare(
                highStat = json.string("highStat") ?: return null,
                lowStat = json.string("lowStat") ?: return null,
            )
            "stat_equal" -> Requirement.StatEqual(
                statOne = json.string("statOne") ?: return null,
                statTwo = json.string("statTwo") ?: return null,
            )
            "party_member" -> Requirement.PartyMember(
                target = PokemonPropertiesMatcher.parse(json.string("target") ?: return null),
                contains = json.bool("contains") ?: true,
            )
            "negate" -> json.get("inner")?.takeIf { it.isJsonObject }?.let {
                parseRequirement(it.asJsonObject)?.let { inner -> Requirement.Negate(inner) }
            }
            "any" -> {
                val list = json.get("possibilities") ?: json.get("requirements")
                Requirement.AnyOf(parseRequirements(list)).takeIf { it.possibilities.isNotEmpty() }
            }
            "chance" -> {
                val chance = json.double("chance") ?: json.string("chance")?.toDoubleOrNull() ?: 1.0
                Requirement.Chance(chance.coerceIn(0.0, 1.0))
            }
            "use_move" -> Requirement.UseMove(
                move = toShowdownId(json.string("move") ?: return null),
                amount = json.int("amount") ?: 1,
            )
            "damage_taken" -> Requirement.DamageTaken(json.int("amount") ?: 0)
            "recoil" -> Requirement.Recoil(json.int("amount") ?: 0)
            "defeat" -> {
                val target = json.string("target") ?: return null
                Requirement.Defeat(
                    target = PokemonPropertiesMatcher.parse(target),
                    amount = json.int("amount") ?: 1,
                )
            }
            "properties" -> Requirement.Properties(
                PokemonPropertiesMatcher.parse(json.string("target") ?: return null)
            )
            "structure" -> Requirement.Structure(
                condition = json.string("structureCondition"),
                anticondition = json.string("structureAnticondition"),
            )
            "advancement" -> Requirement.Advancement(
                Identifier.tryParse(json.string("requiredAdvancement") ?: return null) ?: return null
            )
            "owner_held_item" -> Requirement.OwnerHoldsItem(ItemSpec.parse(json.get("itemCondition")))
            "world" -> Requirement.World(
                Identifier.tryParse(json.string("identifier") ?: return null) ?: return null
            )
            "battle_critical_hits" -> Requirement.BattleCriticalHits(json.int("amount") ?: 0)
            "blocks_traveled" -> Requirement.BlocksTraveled(json.int("amount") ?: 0)
            "move_type" -> Requirement.MoveType(
                Identifier.tryParse(json.string("type") ?: return null) ?: return null
            )
            "property_range" -> Requirement.PropertyRange(
                feature = json.string("feature") ?: "",
                range = parseIntRange(json.get("range")) ?: 0..256,
            )
            "has_move_type" -> Requirement.HasMoveType(
                Identifier.tryParse(json.string("type") ?: return null) ?: return null
            )
            "attack_defence_ratio" -> Requirement.AttackDefenceRatioRequirement(
                when (json.string("ratio")?.lowercase(Locale.ROOT)) {
                    null, "", "attack_higher" -> Requirement.AttackDefenceRatio.ATTACK_HIGHER
                    "defence_higher", "defense_higher" -> Requirement.AttackDefenceRatio.DEFENCE_HIGHER
                    "equal" -> Requirement.AttackDefenceRatio.EQUAL
                    else -> return null
                }
            )
            else -> Requirement.Unknown(variant, json.toString())
        }
    }

    fun parseEvolutions(element: JsonElement?): List<Evolution>? {
        if (element == null || element.isJsonNull) return null
        if (!element.isJsonArray) return emptyList()
        return element.asJsonArray.mapNotNull { item ->
            if (item.isJsonObject) parseEvolution(item.asJsonObject) else null
        }
    }
}

private fun JsonObject.string(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

private fun JsonObject.int(key: String): Int? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt

private fun JsonObject.double(key: String): Double? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble

private fun JsonObject.bool(key: String): Boolean? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

private fun JsonObject.stringArray(key: String): List<String> {
    val array = get(key)?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
    return array.mapNotNull { element ->
        when {
            element.isJsonPrimitive -> element.asString
            element.isJsonObject -> element.asJsonObject.string("name")
            else -> null
        }
    }
}

private fun parseIntRange(element: JsonElement?): IntRange? {
    if (element == null || element.isJsonNull) return null
    if (element.isJsonPrimitive) {
        val primitive = element.asJsonPrimitive
        if (primitive.isNumber) {
            val value = primitive.asInt
            return value..value
        }
        if (primitive.isString) {
            val parts = primitive.asString.trim().split('-')
            return when (parts.size) {
                1 -> parts[0].toIntOrNull()?.let { it..it }
                2 -> {
                    val start = parts[0].toIntOrNull() ?: return null
                    val end = parts[1].toIntOrNull() ?: return null
                    start..end
                }
                else -> null
            }
        }
    }
    return null
}
