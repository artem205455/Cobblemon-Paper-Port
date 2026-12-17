/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * NPC trainer definitions and party builders from the original `npcs/` and
 * `npc_presets/` JSON data.
 */
package com.cobblemon.paper.engine.npc

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.moves.Moves
import com.cobblemon.paper.engine.moves.toShowdownId
import com.cobblemon.paper.engine.pokemon.FormData
import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.pokemon.MoveSlot
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.pokemon.Species
import com.cobblemon.paper.engine.stats.EVs
import com.cobblemon.paper.engine.stats.IVs
import com.cobblemon.paper.engine.stats.Natures
import com.cobblemon.paper.engine.stats.Stat
import com.cobblemon.paper.engine.stats.Stats
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.Locale
import kotlin.random.Random

data class NpcTrainer(
    val id: Identifier,
    val names: List<String>,
    val skill: Int,
    val autoHealParty: Boolean,
    val canChallenge: Boolean,
    val party: TrainerParty,
) {
    val displayName: String get() = names.firstOrNull() ?: id.path

    fun buildParty(species: SpeciesRegistry, random: Random = Random.Default): List<Pokemon> =
        party.build(species, random)
}

sealed interface TrainerParty {
    fun build(species: SpeciesRegistry, random: Random): List<Pokemon>

    data class Simple(val pokemon: List<String>) : TrainerParty {
        override fun build(species: SpeciesRegistry, random: Random): List<Pokemon> =
            pokemon.mapNotNull { TrainerPokemonParser.parse(it, species, random) }
    }

    data class Pool(
        val minPokemon: Int,
        val maxPokemon: Int,
        val isStatic: Boolean,
        val entries: List<PoolEntry>,
    ) : TrainerParty {
        override fun build(species: SpeciesRegistry, random: Random): List<Pokemon> {
            val minimum = minPokemon.coerceAtLeast(1)
            val maximum = maxPokemon.coerceAtLeast(minimum)
            val wanted = if (minimum == maximum) minimum else random.nextInt(minimum, maximum + 1)
            val remaining = entries.associateWith { it.selectableTimes.coerceAtLeast(1) }.toMutableMap()
            val result = mutableListOf<Pokemon>()
            repeat(wanted) {
                val eligible = remaining.filterValues { it > 0 }.keys.toList()
                if (eligible.isEmpty()) return@repeat
                val total = eligible.sumOf { it.weight.coerceAtLeast(0.0) }
                if (total <= 0.0) return@repeat
                var roll = random.nextDouble() * total
                var chosen = eligible.last()
                for (entry in eligible) {
                    roll -= entry.weight.coerceAtLeast(0.0)
                    if (roll < 0.0) {
                        chosen = entry
                        break
                    }
                }
                val level = if (chosen.minLevel >= chosen.maxLevel) {
                    chosen.minLevel
                } else {
                    random.nextInt(chosen.minLevel, chosen.maxLevel + 1)
                }
                TrainerPokemonParser.parse("${chosen.pokemon} level=$level", species, random)?.let(result::add)
                remaining[chosen] = (remaining[chosen] ?: 1) - 1
            }
            return result
        }
    }
}

data class PoolEntry(
    val pokemon: String,
    val weight: Double,
    val selectableTimes: Int,
    val minLevel: Int,
    val maxLevel: Int,
)

class NpcRegistry private constructor(
    private val byId: Map<Identifier, NpcTrainer>,
    private val presets: Map<String, NpcTrainer>,
) {
    val size: Int get() = byId.size
    val presetSize: Int get() = presets.size

    fun get(id: Identifier): NpcTrainer? = byId[id]

    fun get(id: String): NpcTrainer? {
        Identifier.tryParse(id)?.let { byId[it] }?.let { return it }
        val path = id.substringAfter(':').lowercase(Locale.ROOT)
        return byId.entries.firstOrNull { it.key.path.equals(path, ignoreCase = true) }?.value
    }

    fun preset(name: String): NpcTrainer? = presets[name.lowercase(Locale.ROOT)]

    fun all(): Collection<NpcTrainer> = byId.values

    companion object {
        private const val NPC_INDEX = "META-INF/cobblemon/paper/npc-files.txt"
        private const val NPC_ROOT = "data/cobblemon/npcs/"
        private const val PRESET_INDEX = "META-INF/cobblemon/paper/npc-preset-files.txt"
        private const val PRESET_ROOT = "data/cobblemon/npc_presets/"

        fun loadFromClasspath(): NpcRegistry {
            val loader = NpcRegistry::class.java.classLoader
            val npcs = linkedMapOf<Identifier, NpcTrainer>()
            for (path in readIndex(loader, NPC_INDEX)) {
                val resource = loader.getResourceAsStream(NPC_ROOT + path)
                    ?: error("Missing NPC resource $NPC_ROOT$path")
                resource.bufferedReader(Charsets.UTF_8).use { reader ->
                    val json = JsonParser.parseReader(reader).asJsonObject
                    val fileName = path.substringAfterLast('/').removeSuffix(".json")
                    val id = Identifier.cobblemon(fileName)
                    npcs[id] = parseTrainer(id, json)
                }
            }
            val presets = linkedMapOf<String, NpcTrainer>()
            for (path in readIndex(loader, PRESET_INDEX)) {
                val resource = loader.getResourceAsStream(PRESET_ROOT + path)
                    ?: error("Missing NPC preset resource $PRESET_ROOT$path")
                resource.bufferedReader(Charsets.UTF_8).use { reader ->
                    val json = JsonParser.parseReader(reader).asJsonObject
                    val name = path.substringAfterLast('/').removeSuffix(".json").lowercase(Locale.ROOT)
                    presets[name] = parseTrainer(Identifier.cobblemon("npc_preset_$name"), json)
                }
            }
            return NpcRegistry(npcs, presets)
        }

        private fun readIndex(loader: ClassLoader, path: String): List<String> {
            val stream = loader.getResourceAsStream(path)
                ?: error("Missing generated index $path. Run the Gradle build first.")
            return stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.filter { it.isNotBlank() }.toList()
            }
        }

        private fun parseTrainer(id: Identifier, json: JsonObject): NpcTrainer {
            val names = json.stringArray("names").ifEmpty { listOf(id.path) }
            val skill = json.int("skill") ?: 5
            val autoHealParty = json.bool("autoHealParty") ?: false
            val canChallenge = json.get("battleConfiguration")
                ?.takeIf { it.isJsonObject }?.asJsonObject?.bool("canChallenge") ?: true
            val partyJson = json.get("party")?.takeIf { it.isJsonObject }?.asJsonObject
            val party = partyJson?.let(::parseParty) ?: TrainerParty.Simple(emptyList())
            return NpcTrainer(id, names, skill, autoHealParty, canChallenge, party)
        }

        private fun parseParty(json: JsonObject): TrainerParty {
            val type = (json.string("type") ?: "simple").lowercase(Locale.ROOT)
            return if (type == "pool") {
                val min = json.int("minPokemon") ?: 1
                val max = json.int("maxPokemon") ?: min
                val isStatic = json.bool("isStatic") ?: false
                val entries = json.objects("pool").mapNotNull { entry ->
                    val pokemon = entry.string("pokemon") ?: return@mapNotNull null
                    val weight = entry.double("weight") ?: 1.0
                    val times = entry.int("selectableTimes") ?: 1
                    val (minLevel, maxLevel) = parseLevel(entry.string("npcLevels") ?: "1-100")
                    PoolEntry(pokemon, weight, times, minLevel, maxLevel)
                }
                TrainerParty.Pool(min, max, isStatic, entries)
            } else {
                TrainerParty.Simple(json.stringArray("pokemon"))
            }
        }

        private fun parseLevel(text: String): Pair<Int, Int> {
            val parts = text.trim().split('-')
            return when (parts.size) {
                1 -> {
                    val level = parts[0].toIntOrNull() ?: 1
                    level to level
                }
                2 -> {
                    val min = parts[0].toIntOrNull() ?: 1
                    val max = parts[1].toIntOrNull() ?: min
                    min to max
                }
                else -> 1 to 100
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

        private fun JsonObject.objects(key: String): List<JsonObject> =
            get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull {
                it.takeIf { element -> element.isJsonObject }?.asJsonObject
            } ?: emptyList()

        private fun JsonObject.stringArray(key: String): List<String> =
            get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull {
                it.takeIf { element -> element.isJsonPrimitive && element.asJsonPrimitive.isString }?.asString
            } ?: emptyList()
    }
}

/** Parses the original Pokémon property strings used by NPC parties. */
object TrainerPokemonParser {
    fun parse(text: String, registry: SpeciesRegistry, random: Random = Random.Default): Pokemon? {
        val tokens = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return null
        val speciesToken = tokens.first()
        val species = registry.getByShowdownName(toShowdownId(speciesToken))
            ?: registry.get(speciesToken) ?: return null
        var level = 100
        var shiny = false
        var gender: Gender? = null
        var nature = Natures.HARDY
        var ability: Identifier? = null
        var heldItem: Identifier? = null
        var caughtBall: Identifier? = null
        var friendship: Int? = null
        var nickname: String? = null
        var isAlpha: Boolean? = null
        var teraType: Identifier? = null
        var dmaxLevel: Int? = null
        var gmaxFactor: Boolean? = null
        val moves = mutableListOf<MoveSlot>()
        val requestedIvs = linkedMapOf<Stat, Int>()
        val requestedEvs = linkedMapOf<Stat, Int>()
        val aspects = mutableSetOf<String>()

        for (token in tokens.drop(1)) {
            val separator = token.indexOf('=')
            if (separator <= 0) {
                aspects.add(token.lowercase(Locale.ROOT))
                continue
            }
            val key = token.substring(0, separator).lowercase(Locale.ROOT)
            val raw = token.substring(separator + 1)
            when (key) {
                "level", "lvl", "l" -> raw.toIntOrNull()?.let { level = it }
                "shiny", "s" -> shiny = parseBool(raw) ?: shiny
                "gender" -> gender = parseGender(raw)
                "nature" -> Natures.getNature(raw)?.let { nature = it }
                "ability" -> ability = Identifier.cobblemon(showdownValue(raw))
                "held_item", "helditem", "item" -> heldItem = itemId(raw)
                "pokeball" -> caughtBall = Identifier.tryParse(raw) ?: Identifier.cobblemon(showdownValue(raw))
                "friendship" -> raw.toIntOrNull()?.let { friendship = it }
                "nickname", "nick", "name" -> nickname = raw
                "alpha", "is_alpha" -> parseBool(raw)?.let { isAlpha = it }
                "tera_type", "tera" -> teraType = Identifier.tryParse(raw)
                "dmax_level", "dmax" -> raw.toIntOrNull()?.let { dmaxLevel = it }
                "gmax_factor", "gmax" -> parseBool(raw)?.let { gmaxFactor = it }
                "moves" -> raw.split(',').forEach { move ->
                    val id = Identifier.cobblemon(showdownValue(move))
                    val pp = Moves.getByName(id.path)?.pp ?: 10
                    moves.add(MoveSlot(id, pp, pp))
                }
                else -> {
                    val stat = statOf(key)
                    if (stat != null) {
                        val value = raw.toIntOrNull() ?: continue
                        if (key.endsWith("_iv")) {
                            requestedIvs[stat] = value.coerceIn(0, IVs.MAX_VALUE)
                        } else if (key.endsWith("_ev")) {
                            requestedEvs[stat] = value.coerceIn(0, EVs.MAX_STAT_VALUE)
                        }
                    }
                }
            }
        }

        val form: FormData = species.getForm(aspects)
        val pokemon = PokemonFactory.create(
            species = species,
            level = level,
            form = form,
            ability = ability,
            moves = moves.toMutableList(),
            random = random,
        )
        pokemon.shiny = shiny
        gender?.let { pokemon.gender = it }
        pokemon.nature = nature
        heldItem?.let { pokemon.heldItem = it }
        caughtBall?.let { pokemon.caughtBall = it }
        friendship?.let { pokemon.friendship = it.coerceIn(0, 255) }
        nickname?.let { pokemon.nickname = it }
        isAlpha?.let { pokemon.isAlpha = it }
        teraType?.let { pokemon.teraType = it }
        dmaxLevel?.let { pokemon.dmaxLevel = it.coerceIn(0, 10) }
        gmaxFactor?.let { pokemon.gmaxFactor = it }
        if (requestedIvs.isNotEmpty()) {
            pokemon.ivs.doWithoutEmitting {
                requestedIvs.forEach { (stat, value) -> pokemon.ivs[stat] = value }
            }
        }
        if (requestedEvs.isNotEmpty()) {
            pokemon.evs.doWithoutEmitting {
                requestedEvs.forEach { (stat, value) -> pokemon.evs[stat] = value }
            }
        }
        pokemon.heal()
        return pokemon
    }

    private fun showdownValue(value: String): String =
        toShowdownId(value.substringAfter(':')).ifEmpty { value.lowercase(Locale.ROOT) }

    private fun itemId(value: String): Identifier =
        Identifier.tryParse(value) ?: Identifier.cobblemon(showdownValue(value))

    private fun parseBool(value: String): Boolean? = when (value.lowercase(Locale.ROOT)) {
        "true", "yes", "1" -> true
        "false", "no", "0" -> false
        else -> null
    }

    private fun parseGender(value: String): Gender? = when (value.lowercase(Locale.ROOT)) {
        "male", "m" -> Gender.MALE
        "female", "f" -> Gender.FEMALE
        "genderless", "none" -> Gender.GENDERLESS
        else -> null
    }

    private fun statOf(key: String): Stat? {
        val base = key.substringBeforeLast('_').replace('-', '_')
        return when (base) {
            "hp" -> Stats.HP
            "attack", "atk" -> Stats.ATTACK
            "defence", "defense", "def" -> Stats.DEFENCE
            "special_attack", "spa", "sp_atk", "spatk" -> Stats.SPECIAL_ATTACK
            "special_defence", "special_defense", "spd", "sp_def", "spdef" -> Stats.SPECIAL_DEFENCE
            "speed", "spe" -> Stats.SPEED
            else -> null
        }
    }
}
