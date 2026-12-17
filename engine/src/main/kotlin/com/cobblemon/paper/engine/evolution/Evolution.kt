/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Evolution data and requirement model ported from the original
 * common/pokemon/evolution and api/pokemon/requirement packages. The Paper
 * adapter supplies the world/player context, so the engine never imports Bukkit.
 */
package com.cobblemon.paper.engine.evolution

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.items.DropTable
import com.cobblemon.paper.engine.moves.MoveRegistry
import com.cobblemon.paper.engine.pokemon.FormData
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.Species
import com.cobblemon.paper.engine.stats.Stats
import com.cobblemon.paper.engine.types.ElementalType
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.util.Locale

enum class EvolutionTime {
    DAY,
    NIGHT,
    DUSK,
    DAWN;

    companion object {
        fun fromRange(value: String?): EvolutionTime? = when (value?.trim()?.lowercase(Locale.ROOT)) {
            "day", "daytime", "morning" -> DAY
            "night", "nighttime" -> NIGHT
            "dusk", "evening" -> DUSK
            "dawn" -> DAWN
            else -> null
        }
    }
}

/**
 * World/player context for an evolution check. The adapter fills what the
 * current action provides; requirements for missing context fail instead of
 * guessing.
 */
data class EvolutionContext(
    val usedItem: Identifier? = null,
    val trade: Boolean = false,
    val time: EvolutionTime = EvolutionTime.DAY,
    val biomes: Set<String> = emptySet(),
    val biomeTags: Set<String> = emptySet(),
    val weather: String? = null,
    val moonPhase: Int? = null,
    val knownMoves: Set<Identifier> = emptySet(),
    val knownMoveTypes: Set<Identifier> = emptySet(),
    val playerHasAdvancement: Set<Identifier> = emptySet(),
)

sealed interface EvolutionRequirement {
    fun check(pokemon: Pokemon, context: EvolutionContext): Boolean

    data class Level(val level: Int) : EvolutionRequirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean = pokemon.level >= level
    }

    data class Friendship(val amount: Int) : EvolutionRequirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean =
            pokemon.friendship >= amount
    }

    data class Item(val item: Identifier) : EvolutionRequirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean =
            context.usedItem == item
    }

    data class HeldItem(val item: Identifier) : EvolutionRequirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean =
            pokemon.heldItem == item
    }

    data class TimeRange(val range: String) : EvolutionRequirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean {
            val expected = EvolutionTime.fromRange(range) ?: return false
            return context.time == expected
        }
    }

    data class HasMoveType(val type: Identifier) : EvolutionRequirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean {
            val expected = ElementalType.fromIdentifier(type)
            if (expected != null) {
                if (context.knownMoveTypes.any { ElementalType.fromIdentifier(it) == expected }) return true
            }
            return context.knownMoveTypes.any { it.path == type.path }
        }
    }

    data class HasMove(val move: Identifier) : EvolutionRequirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean =
            move in context.knownMoves || pokemon.moves.any { it.move == move }
    }

    data class HasAbility(val ability: Identifier) : EvolutionRequirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean =
            pokemon.ability == ability
    }

    data class Biome(val condition: String) : EvolutionRequirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean {
            val value = condition.trim()
            if (value.isEmpty()) return true
            return if (value.startsWith("#")) {
                val tag = value.removePrefix("#")
                tag in context.biomeTags || value in context.biomeTags
            } else {
                value in context.biomes
            }
        }
    }

    data class Weather(val weather: String) : EvolutionRequirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean =
            context.weather?.equals(weather, ignoreCase = true) == true
    }

    data class MoonPhase(val phase: Int) : EvolutionRequirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean =
            context.moonPhase == phase
    }

    data object Trade : EvolutionRequirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean = context.trade
    }

    data class Advancement(val advancement: Identifier) : EvolutionRequirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean =
            advancement in context.playerHasAdvancement
    }

    data class Negate(val inner: EvolutionRequirement) : EvolutionRequirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean =
            !inner.check(pokemon, context)
    }

    /**
     * A requirement variant this port does not model yet. It never blocks an
     * evolution silently; the parser keeps the variant and the port documents
     * unsupported requirements.
     */
    data class Unknown(val variant: String) : EvolutionRequirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean = true
    }

    companion object {
        fun parse(json: JsonObject): EvolutionRequirement {
            val variant = json.string("variant")?.trim()?.lowercase(Locale.ROOT) ?: return Unknown("missing")
            return when (variant) {
                "level" -> Level(json.int("level") ?: json.int("amount") ?: 1)
                "friendship" -> Friendship(json.int("amount") ?: json.int("friendship") ?: 0)
                "item" -> parseId(json.string("item") ?: json.string("itemName"))
                    ?.let { Item(it) } ?: Unknown(variant)
                "held_item", "helditem", "item_held" -> parseId(
                    json.string("item") ?: json.string("heldItem") ?: json.string("held_item")
                )?.let { HeldItem(it) } ?: Unknown(variant)
                "time_range", "time" -> TimeRange(
                    json.string("range") ?: json.string("time") ?: "day"
                )
                "has_move_type" -> parseId(json.string("type") ?: json.string("moveType"))
                    ?.let { HasMoveType(it) } ?: Unknown(variant)
                "has_move", "move", "knows_move" -> parseId(
                    json.string("move") ?: json.string("name")
                )?.let { HasMove(it) } ?: Unknown(variant)
                "has_ability", "ability" -> parseId(
                    json.string("ability") ?: json.string("name")
                )?.let { HasAbility(it) } ?: Unknown(variant)
                "biome" -> {
                    val condition = json.string("biomeCondition") ?: json.string("biome")
                    if (condition.isNullOrBlank()) Unknown(variant) else Biome(condition)
                }
                "weather" -> Weather(json.string("weather") ?: "") 
                "moon_phase" -> MoonPhase(json.int("moonPhase") ?: json.int("phase") ?: 0)
                "trade" -> Trade
                "advancement" -> parseId(json.string("advancement"))?.let { Advancement(it) } ?: Unknown(variant)
                "negate" -> json.obj("inner")?.let { Negate(parse(it)) } ?: Unknown(variant)
                "stat" -> {
                    val stat = Stats.fromKey(json.string("stat") ?: "")
                    val amount = json.int("amount") ?: json.int("value") ?: 0
                    if (stat == null) Unknown(variant) else StatAtLeast(stat, amount)
                }
                else -> Unknown(variant)
            }
        }

        private fun parseId(value: String?): Identifier? =
            value?.takeIf { it.isNotBlank() }?.let { Identifier.tryParse(it.trim()) }

        private fun JsonObject.obj(name: String): JsonObject? =
            get(name)?.takeIf { it.isJsonObject }?.asJsonObject

        private fun JsonObject.string(name: String): String? =
            get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

        private fun JsonObject.int(name: String): Int? =
            get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
    }

    data class StatAtLeast(val stat: com.cobblemon.paper.engine.stats.Stat, val amount: Int) :
        EvolutionRequirement {
        override fun check(pokemon: Pokemon, context: EvolutionContext): Boolean =
            pokemon.getStat(stat) >= amount
    }
}

/**
 * One evolution declared by a species/form JSON. [result] keeps the original
 * properties string (for example "raichu alolan"); [resultSpecies] and
 * [resultAspects] are its parsed form.
 */
data class Evolution(
    val id: String,
    val variant: String,
    val result: String,
    val resultSpecies: Identifier,
    val resultAspects: Set<String> = emptySet(),
    val consumeHeldItem: Boolean = false,
    val learnableMoves: List<Identifier> = emptyList(),
    val requiredContext: Identifier? = null,
    val requirements: List<EvolutionRequirement> = emptyList(),
    val optional: Boolean = false,
    val drops: DropTable = DropTable.EMPTY,
    val shedder: String? = null,
) {
    /** Checks the evolution's requirements and the action-specific context. */
    fun test(pokemon: Pokemon, context: EvolutionContext): Boolean {
        if (!contextMatches(context)) return false
        return requirements.all { it.check(pokemon, context) }
    }

    private fun contextMatches(context: EvolutionContext): Boolean = when (variant.lowercase(Locale.ROOT)) {
        "item_interact", "item_interaction" ->
            requiredContext != null && context.usedItem == requiredContext
        "trade" -> context.trade
        else -> true
    }

    fun describe(): String = "$id -> $result"
}

/** Parses original species/form "evolutions" arrays. */
object EvolutionJsonParser {
    fun parseList(array: List<JsonObject>): List<Evolution> = array.mapNotNull { parse(it) }

    fun parse(json: JsonObject): Evolution? {
        val id = json.string("id") ?: return null
        val variant = json.string("variant") ?: "level_up"
        val result = json.string("result") ?: return null
        val tokens = result.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        val resultSpecies = Identifier.tryParse(tokens.first()) ?: return null
        val aspects = tokens.drop(1).map { it.lowercase(Locale.ROOT) }.toSet()
        val requirements = json.array("requirements").map { EvolutionRequirement.parse(it) }
        val learnableMoves = json.stringArray("learnableMoves").mapNotNull { Identifier.tryParse(it) }
        val requiredContext = json.string("requiredContext")?.let { Identifier.tryParse(it) }
        val drops = DropTable.fromJson(json.obj("drops"))
        return Evolution(
            id = id,
            variant = variant,
            result = result,
            resultSpecies = resultSpecies,
            resultAspects = aspects,
            consumeHeldItem = json.bool("consumeHeldItem") ?: false,
            learnableMoves = learnableMoves,
            requiredContext = requiredContext,
            requirements = requirements,
            optional = json.bool("optional") ?: false,
            drops = drops,
            shedder = json.string("shedder"),
        )
    }

    fun parseArray(json: JsonObject?, name: String): List<Evolution> {
        val array = json?.get(name)?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return parseList(array.mapNotNull { it.takeIf { e -> e.isJsonObject }?.asJsonObject })
    }

    private fun JsonObject.obj(name: String): JsonObject? =
        get(name)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.array(name: String): List<JsonObject> =
        get(name)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull {
            it.takeIf { element -> element.isJsonObject }?.asJsonObject
        } ?: emptyList()

    private fun JsonObject.string(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun JsonObject.bool(name: String): Boolean? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

    private fun JsonObject.stringArray(name: String): List<String> {
        val element = get(name) ?: return emptyList()
        if (!element.isJsonArray) return emptyList()
        return element.asJsonArray.mapNotNull { item ->
            when {
                item.isJsonPrimitive -> item.asString
                item.isJsonObject -> item.asJsonObject.get("name")
                    ?.takeIf { it.isJsonPrimitive }?.asString
                else -> null
            }
        }
    }
}

/** Result of successfully applying an evolution. */
data class EvolutionResult(
    val evolution: Evolution,
    val previousSpecies: Species,
    val previousForm: FormData,
    val species: Species,
    val form: FormData,
    val learnedMoves: List<Identifier>,
)

/**
 * Evaluates and applies species/form evolutions. World/player values come from
 * [EvolutionContext], so the service is independent of Paper.
 */
class EvolutionService(private val speciesRegistry: SpeciesRegistry) {

    fun evolutionsFor(pokemon: Pokemon): List<Evolution> =
        pokemon.form.evolutions

    fun eligible(
        pokemon: Pokemon,
        context: EvolutionContext = EvolutionContext(),
    ): List<Evolution> = evolutionsFor(pokemon).filter { it.test(pokemon, context) }

    fun canEvolve(
        pokemon: Pokemon,
        context: EvolutionContext = EvolutionContext(),
    ): Boolean = eligible(pokemon, context).isNotEmpty()

    fun find(
        pokemon: Pokemon,
        evolutionId: String,
        context: EvolutionContext = EvolutionContext(),
    ): Evolution? {
        val eligible = eligible(pokemon, context)
        return eligible.firstOrNull { it.id.equals(evolutionId, ignoreCase = true) }
            ?: eligible.firstOrNull { it.variant.equals(evolutionId, ignoreCase = true) }
    }

    /**
     * Applies [evolution] if it still passes its requirements. The result
     * species/form is resolved from the loaded species registry; an unknown
     * result leaves the Pokémon unchanged and returns null.
     */
    fun evolve(
        pokemon: Pokemon,
        evolution: Evolution,
        moveRegistry: MoveRegistry = MoveRegistry.builtin(),
        context: EvolutionContext = EvolutionContext(),
    ): EvolutionResult? {
        if (!evolution.test(pokemon, context)) return null
        val targetSpecies = speciesRegistry.get(evolution.resultSpecies)
            ?: speciesRegistry.get(evolution.resultSpecies.path)
            ?: return null
        val targetForm = resolveForm(targetSpecies, evolution.resultAspects)
        val previousSpecies = pokemon.species
        val previousForm = pokemon.form
        pokemon.evolveTo(targetSpecies, targetForm)
        if (evolution.consumeHeldItem) {
            pokemon.heldItem = null
        }
        val learned = mutableListOf<Identifier>()
        for (move in evolution.learnableMoves) {
            val maxPp = moveRegistry.maxPp(move)
            if (pokemon.learnMove(move, maxPp)) {
                learned += move
            }
        }
        return EvolutionResult(
            evolution = evolution,
            previousSpecies = previousSpecies,
            previousForm = previousForm,
            species = targetSpecies,
            form = targetForm,
            learnedMoves = learned,
        )
    }

    fun evolveFirstEligible(
        pokemon: Pokemon,
        moveRegistry: MoveRegistry = MoveRegistry.builtin(),
        context: EvolutionContext = EvolutionContext(),
    ): EvolutionResult? {
        val evolution = eligible(pokemon, context).firstOrNull() ?: return null
        return evolve(pokemon, evolution, moveRegistry, context)
    }

    fun contextFor(
        pokemon: Pokemon,
        moveRegistry: MoveRegistry,
        usedItem: Identifier? = null,
        trade: Boolean = false,
        time: EvolutionTime = EvolutionTime.DAY,
        biomes: Set<String> = emptySet(),
        biomeTags: Set<String> = emptySet(),
        weather: String? = null,
        moonPhase: Int? = null,
        playerHasAdvancement: Set<Identifier> = emptySet(),
    ): EvolutionContext {
        val moves = pokemon.moves.map { it.move }.toSet()
        val types = moves.mapNotNull { moveId ->
            moveRegistry.get(moveId)?.type
        }.toSet()
        return EvolutionContext(
            usedItem = usedItem,
            trade = trade,
            time = time,
            biomes = biomes,
            biomeTags = biomeTags,
            weather = weather,
            moonPhase = moonPhase,
            knownMoves = moves,
            knownMoveTypes = types,
            playerHasAdvancement = playerHasAdvancement,
        )
    }

    private fun resolveForm(species: Species, aspects: Set<String>): FormData {
        if (aspects.isEmpty()) return species.standardForm
        return species.forms.lastOrNull { form ->
            form.aspects.isNotEmpty() && form.aspects.containsAll(aspects)
        } ?: species.standardForm
    }
}
