/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.data

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.pokedex.PokedexJsonCodec
import com.cobblemon.paper.engine.pokedex.PokedexProgress
import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.pokemon.MoveSlot
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.riding.RidingStat
import com.cobblemon.paper.engine.stats.EVs
import com.cobblemon.paper.engine.stats.IVs
import com.cobblemon.paper.engine.stats.Nature
import com.cobblemon.paper.engine.stats.Natures
import com.cobblemon.paper.engine.stats.PokemonStats
import com.cobblemon.paper.engine.stats.Stat
import com.cobblemon.paper.engine.stats.Stats
import com.cobblemon.paper.engine.storage.PcBoxes
import com.cobblemon.paper.engine.storage.PlayerStores
import com.cobblemon.paper.engine.storage.PokemonStoreSnapshot
import com.cobblemon.paper.engine.storage.StoredPcBoxes
import com.cobblemon.paper.engine.storage.StoredPokedex
import com.cobblemon.paper.engine.storage.StoredPlayerStores
import com.cobblemon.paper.engine.storage.StoredPokemon
import com.cobblemon.paper.engine.storage.StoredStore
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.util.Locale
import java.util.UUID

/**
 * Canonical JSON encoding for the server-side Pokémon model. This replaces the
 * original NBT codecs: the payload keeps every field the engine model carries
 * and never depends on Minecraft classes. Machine-editable columns (species,
 * form, level) are repeated beside the payload and are checked when decoding.
 */
class PokemonJsonCodec(private val speciesRegistry: SpeciesRegistry) {

    fun encode(pokemon: Pokemon): JsonObject = JsonObject().apply {
        addProperty("uuid", pokemon.uuid.toString())
        addProperty("species", pokemon.species.id.toString())
        addProperty("form", pokemon.form.name)
        addProperty("level", pokemon.level)
        addProperty("experience", pokemon.experience)
        addProperty("shiny", pokemon.shiny)
        addProperty("gender", pokemon.gender.name)
        addProperty("nature", pokemon.nature.identifier.toString())
        pokemon.mintedNature?.let { addProperty("mintedNature", it.identifier.toString()) }
        addProperty("friendship", pokemon.friendship)
        addProperty("health", pokemon.currentHealth)
        addProperty("isAlpha", pokemon.isAlpha)
        addProperty("scaleModifier", pokemon.scaleModifier)
        addProperty("maxLevel", pokemon.maxLevel)
        pokemon.ability?.let { addProperty("ability", it.toString()) }
        pokemon.teraType?.let { addProperty("teraType", it.toString()) }
        if (pokemon.gmaxFactor) addProperty("gmaxFactor", true)
        if (pokemon.dmaxLevel != 10) addProperty("dmaxLevel", pokemon.dmaxLevel)
        pokemon.status?.let { addProperty("status", it) }
        pokemon.nickname?.let { addProperty("nickname", it) }
        pokemon.heldItem?.let { addProperty("heldItem", it.toString()) }
        pokemon.caughtBall?.let { addProperty("caughtBall", it.toString()) }
        pokemon.originalTrainer?.let { addProperty("originalTrainer", it) }
        pokemon.originalTrainerName?.let { addProperty("originalTrainerName", it) }

        add("ivs", encodeStats(pokemon.ivs))
        if (pokemon.ivs.hyperTrainedIVs.isNotEmpty()) {
            add("hyperTrainedIvs", encodeStatMap(pokemon.ivs.hyperTrainedIVs))
        }
        add("evs", encodeStats(pokemon.evs))
        add("moves", JsonArray().apply {
            pokemon.moves.forEach { slot ->
                add(JsonObject().apply {
                    addProperty("move", slot.move.toString())
                    addProperty("pp", slot.pp)
                    addProperty("maxPp", slot.maxPp)
                })
            }
        })
        if (pokemon.benchedMoves.isNotEmpty()) {
            add("benchedMoves", JsonArray().apply {
                pokemon.benchedMoves.forEach { add(it.toString()) }
            })
        }
        if (pokemon.evolutionProgress.isNotEmpty()) {
            add("evolutionProgress", JsonObject().apply {
                pokemon.evolutionProgress.toSortedMap().forEach { (key, value) ->
                    if (value > 0) addProperty(key, value)
                }
            })
        }
        if (pokemon.defeatedPokemon.isNotEmpty()) {
            add("defeatedPokemon", JsonObject().apply {
                pokemon.defeatedPokemon.toSortedMap().forEach { (signature, value) ->
                    if (value > 0) addProperty(signature, value)
                }
            })
        }
        if (pokemon.features.isNotEmpty()) {
            add("features", JsonObject().apply {
                pokemon.features.toSortedMap().forEach { (key, value) ->
                    addProperty(key, value)
                }
            })
        }
        if (pokemon.stringProperties.isNotEmpty()) {
            add("properties", JsonObject().apply {
                pokemon.stringProperties.toSortedMap().forEach { (key, value) ->
                    addProperty(key, value)
                }
            })
        }
        if (pokemon.flagFeatures.isNotEmpty()) {
            add("flags", JsonObject().apply {
                pokemon.flagFeatures.toSortedMap().forEach { (key, value) ->
                    addProperty(key, value)
                }
            })
        }
        if (pokemon.forcedAspects.isNotEmpty()) {
            add("forcedAspects", JsonArray().apply {
                pokemon.forcedAspects.map { it.trim().lowercase(Locale.ROOT) }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .sorted()
                    .forEach { add(it) }
            })
        }
        if (pokemon.currentFullness != 0) {
            addProperty("fullness", pokemon.currentFullness)
        }
        if (pokemon.canDropHeldItem) {
            addProperty("canDropHeldItem", true)
        }
        val cooldowns = pokemon.interactionCooldowns.filterValues { it > 0 }
        if (cooldowns.isNotEmpty()) {
            add("interactionCooldowns", JsonObject().apply {
                cooldowns.toSortedMap().forEach { (key, value) -> addProperty(key, value) }
            })
        }
        if (pokemon.rideBoosts.isNotEmpty()) {
            add("rideBoosts", JsonObject().apply {
                pokemon.rideBoosts.toSortedMap().forEach { (stat, value) ->
                    addProperty(stat.name, value)
                }
            })
        }
    }

    fun decode(json: JsonObject): Pokemon {
        try {
            val uuid = UUID.fromString(json.string("uuid") ?: fail("missing 'uuid'"))
            val speciesName = json.string("species") ?: fail("missing 'species'")
            val species = speciesRegistry.get(speciesName) ?: fail("unknown species '$speciesName'")
            val formName = json.string("form") ?: species.standardForm.name
            val form = species.getFormByName(formName)
                ?: species.standardForm.takeIf { it.name.equals(formName, ignoreCase = true) }
                ?: fail("unknown form '$formName' for species ${species.id}")

            val maxLevel = json.int("maxLevel") ?: 100
            require(maxLevel in 1..1000) { "maxLevel $maxLevel outside 1..1000" }
            val level = json.int("level") ?: fail("missing 'level'")
            require(level in 1..maxLevel) { "level $level outside 1..$maxLevel" }
            val experience = json.int("experience") ?: form.experienceGroup.getExperience(level)
            require(experience >= 0) { "experience $experience must not be negative" }

            val ivs = decodeIvs(json.obj("ivs"))
            applyHyperTraining(ivs, json.obj("hyperTrainedIvs"))
            val evs = decodeEvs(json.obj("evs"))

            val nature = decodeNature(json.string("nature") ?: Natures.HARDY.identifier.toString())
            val mintedNature = json.string("mintedNature")?.let(::decodeNature)

            val genderName = json.string("gender") ?: Gender.GENDERLESS.name
            val gender = Gender.entries.firstOrNull { it.name == genderName }
                ?: fail("unknown gender '$genderName'")

            val friendship = json.int("friendship") ?: form.baseFriendship
            require(friendship in 0..255) { "friendship $friendship outside 0..255" }
            val scaleModifier = json.float("scaleModifier") ?: 1F
            require(scaleModifier >= 0.05F) { "scaleModifier $scaleModifier is below 0.05" }
            val storedHealth = json.int("health")
            val ability = json.string("ability")?.let(::parseIdentifier)
            val teraType = json.string("teraType")?.let(::parseIdentifier)
            val gmaxFactor = json.bool("gmaxFactor") ?: false
            val dmaxLevel = json.int("dmaxLevel") ?: 10
            require(dmaxLevel in 0..10) { "dmaxLevel $dmaxLevel outside 0..10" }
            val benchedMoves = json.array("benchedMoves")?.mapNotNull { element ->
                if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
                    parseIdentifier(element.asString)
                } else {
                    fail("benchedMoves entries must be identifiers")
                }
            }?.toMutableList() ?: mutableListOf()
            val evolutionProgress = decodeCounters(json.obj("evolutionProgress"), "evolutionProgress")
            val defeatedPokemon = decodeCounters(json.obj("defeatedPokemon"), "defeatedPokemon")
            val features = decodeFeatures(json.obj("features"))
            val stringProperties = decodeStringProperties(json.obj("properties"))
            val flagFeatures = decodeFlagFeatures(json.obj("flags"))
            val forcedAspects = decodeForcedAspects(json.get("forcedAspects"))
            val rideBoosts = decodeRideBoosts(json.obj("rideBoosts"))
            val fullness = json.int("fullness") ?: 0
            require(fullness in 0..100) { "fullness $fullness outside 0..100" }
            val interactionCooldowns = decodeInteractionCooldowns(json.obj("interactionCooldowns"))
            val canDropHeldItem = json.bool("canDropHeldItem") ?: false

            val pokemon = Pokemon(
                uuid = uuid,
                species = species,
                form = form,
                level = level,
                shiny = json.bool("shiny") ?: false,
                gender = gender,
                nature = nature,
                mintedNature = mintedNature,
                experience = experience,
                ivs = ivs,
                evs = evs,
                friendship = friendship,
                health = storedHealth ?: 0,
                status = json.string("status"),
                nickname = json.string("nickname"),
                heldItem = json.string("heldItem")?.let(::parseIdentifier),
                caughtBall = json.string("caughtBall")?.let(::parseIdentifier),
                originalTrainer = json.string("originalTrainer"),
                originalTrainerName = json.string("originalTrainerName"),
                isAlpha = json.bool("isAlpha") ?: false,
                scaleModifier = scaleModifier,
                moves = decodeMoves(json.array("moves")),
                maxLevel = maxLevel,
                ability = ability,
                teraType = teraType,
                gmaxFactor = gmaxFactor,
                dmaxLevel = dmaxLevel,
                benchedMoves = benchedMoves,
                evolutionProgress = evolutionProgress,
                defeatedPokemon = defeatedPokemon,
                features = features,
                stringProperties = stringProperties,
                rideBoosts = rideBoosts,
                flagFeatures = flagFeatures,
                forcedAspects = forcedAspects,
            )
            pokemon.currentFullness = fullness
            pokemon.interactionCooldowns.putAll(interactionCooldowns)
            if (canDropHeldItem) {
                pokemon.canDropHeldItem = true
            }
            if (storedHealth == null) {
                // Legacy payloads predate the health field: restore them at full health.
                pokemon.heal()
            } else {
                require(storedHealth in 0..pokemon.maxHealth) { "health $storedHealth outside 0..${pokemon.maxHealth}" }
                if (pokemon.isFainted) {
                    pokemon.faintedTimer = Pokemon.DEFAULT_FAINT_TIMER
                }
            }
            pokemon.validate()
            return pokemon
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid Pokémon payload: ${e.message}", e)
        }
    }

    fun encodeStore(store: PokemonStoreSnapshot): StoredStore = StoredStore(
        uuid = store.uuid,
        owner = store.owner,
        type = store.type,
        position = store.position,
        capacity = store.capacity,
        revision = store.revision,
        slots = store.slots.toSortedMap().mapValues { (_, pokemon) ->
            StoredPokemon(
                uuid = pokemon.uuid,
                species = pokemon.species.id,
                form = pokemon.form.name,
                level = pokemon.level,
                payload = encode(pokemon),
            )
        },
    )

    fun decodeStore(store: StoredStore): PokemonStoreSnapshot {
        val slots = store.slots.toSortedMap().mapValues { (slot, stored) ->
            try {
                decode(stored)
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException(
                    "Invalid Pokémon ${stored.uuid} in ${store.type} slot $slot: ${e.message}", e
                )
            }
        }
        return PokemonStoreSnapshot(
            uuid = store.uuid,
            owner = store.owner,
            type = store.type,
            position = store.position,
            capacity = store.capacity,
            revision = store.revision,
            slots = slots,
        )
    }

    /**
     * Decodes a stored row, checking that the payload version is supported and
     * that the index columns still agree with the canonical payload.
     */
    fun decode(stored: StoredPokemon): Pokemon {
        require(stored.payloadVersion == StoredPokemon.CURRENT_PAYLOAD_VERSION) {
            "Unsupported Pokémon payload version ${stored.payloadVersion} for ${stored.uuid}"
        }
        val pokemon = decode(stored.payload)
        require(pokemon.uuid == stored.uuid) {
            "Payload UUID ${pokemon.uuid} does not match row UUID ${stored.uuid}"
        }
        require(pokemon.species.id == stored.species) {
            "Payload species ${pokemon.species.id} does not match row species ${stored.species}"
        }
        require(pokemon.form.name == stored.form) {
            "Payload form ${pokemon.form.name} does not match row form ${stored.form}"
        }
        require(pokemon.level == stored.level) {
            "Payload level ${pokemon.level} does not match row level ${stored.level}"
        }
        return pokemon
    }

    fun encodePlayerStores(stores: PlayerStores): StoredPlayerStores = StoredPlayerStores(
        owner = stores.owner,
        party = encodeStore(stores.party),
        pc = encodeStore(stores.pc),
        pokedex = StoredPokedex(
            owner = stores.owner,
            payload = PokedexJsonCodec.encode(stores.pokedex),
            revision = stores.pokedex.revision,
        ),
        pcBoxes = StoredPcBoxes(
            owner = stores.owner,
            payload = PcBoxes.encode(stores.pcBoxes),
            revision = stores.pcBoxes.revision,
        ),
    )

    fun decodePlayerStores(stores: StoredPlayerStores): PlayerStores {
        require(stores.pokedex.payloadVersion == StoredPokedex.CURRENT_PAYLOAD_VERSION) {
            "Unsupported Pokédex payload version ${stores.pokedex.payloadVersion} for ${stores.owner}"
        }
        require(stores.pcBoxes.payloadVersion == StoredPcBoxes.CURRENT_PAYLOAD_VERSION) {
            "Unsupported PC boxes payload version ${stores.pcBoxes.payloadVersion} for ${stores.owner}"
        }
        val pokedex: PokedexProgress = try {
            PokedexJsonCodec.decode(stores.owner, stores.pokedex.payload)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid Pokédex payload for ${stores.owner}: ${e.message}", e)
        }
        pokedex.revision = stores.pokedex.revision
        val pcBoxes: PcBoxes = try {
            PcBoxes.decode(stores.pcBoxes.payload)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid PC box payload for ${stores.owner}: ${e.message}", e)
        }
        pcBoxes.revision = stores.pcBoxes.revision
        return PlayerStores(
            owner = stores.owner,
            party = decodeStore(stores.party),
            pc = decodeStore(stores.pc),
            pokedex = pokedex,
            pcBoxes = pcBoxes,
        )
    }

    private fun encodeStats(stats: PokemonStats): JsonObject = JsonObject().apply {
        Stats.PERMANENT.forEach { stat -> addProperty(stat.identifier.path, stats.getOrDefault(stat)) }
    }

    private fun encodeStatMap(stats: Map<Stat, Int>): JsonObject = JsonObject().apply {
        stats.toSortedMap(compareBy { it.identifier.path }).forEach { (stat, value) ->
            addProperty(stat.identifier.path, value)
        }
    }

    private fun decodeIvs(json: JsonObject?): IVs {
        val ivs = IVs()
        json?.entrySet()?.forEach { (key, element) ->
            val stat = requirePermanentStat(key, "IV")
            val value = intValue(key, element)
            require(value in ivs.acceptableRange) { "IV $key=$value outside ${ivs.acceptableRange}" }
            ivs[stat] = value
        }
        return ivs
    }

    private fun applyHyperTraining(ivs: IVs, json: JsonObject?) {
        json?.entrySet()?.forEach { (key, element) ->
            val stat = requirePermanentStat(key, "hyper-trained")
            val value = intValue(key, element)
            require(value in ivs.acceptableRange) { "Hyper-trained IV $key=$value outside ${ivs.acceptableRange}" }
            ivs.setHyperTrainedIV(stat, value)
        }
    }

    private fun decodeEvs(json: JsonObject?): EVs {
        val evs = EVs()
        if (json == null) return evs
        val values = linkedMapOf<Stat, Int>()
        json.entrySet().forEach { (key, element) ->
            val stat = requirePermanentStat(key, "EV")
            val value = intValue(key, element)
            require(value in 0..EVs.MAX_STAT_VALUE) { "EV $key=$value outside 0..${EVs.MAX_STAT_VALUE}" }
            values[stat] = value
        }
        val total = values.values.sum()
        require(total <= EVs.MAX_TOTAL_VALUE) { "EV total $total exceeds ${EVs.MAX_TOTAL_VALUE}" }
        values.forEach { (stat, value) -> evs[stat] = value }
        return evs
    }

    private fun requirePermanentStat(key: String, label: String): Stat {
        val stat = Stats.fromKey(key) ?: fail("unknown $label stat '$key'")
        require(stat.type == Stat.Type.PERMANENT) { "$label stat '$key' must be permanent" }
        return stat
    }

    private fun decodeNature(value: String): Nature =
        Natures.getNature(value) ?: fail("unknown nature '$value'")

    private fun parseIdentifier(value: String): Identifier =
        Identifier.tryParse(value) ?: fail("invalid identifier '$value'")

    private fun decodeMoves(array: JsonArray?): MutableList<MoveSlot> {
        val moves = mutableListOf<MoveSlot>()
        array?.forEach { element ->
            require(element.isJsonObject) { "Move entry must be an object" }
            val json = element.asJsonObject
            val moveId = json.string("move") ?: fail("move entry missing 'move'")
            val move = parseIdentifier(moveId)
            val maxPp = json.int("maxPp") ?: fail("move $move missing 'maxPp'")
            val pp = json.int("pp") ?: fail("move $move missing 'pp'")
            require(maxPp >= 0) { "move $move maxPp $maxPp is negative" }
            require(pp in 0..maxPp) { "move $move pp $pp outside 0..$maxPp" }
            moves.add(MoveSlot(move, pp, maxPp))
        }
        return moves
    }

    private fun decodeStringProperties(json: JsonObject?): MutableMap<String, String> {
        val result = linkedMapOf<String, String>()
        json?.entrySet()?.forEach { (key, element) ->
            require(key.isNotBlank()) { "properties contains a blank key" }
            if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
                result[key] = element.asString
            } else {
                throw IllegalArgumentException("properties '$key' must be a string")
            }
        }
        return result
    }

    private fun decodeFlagFeatures(json: JsonObject?): MutableMap<String, Boolean> {
        val result = linkedMapOf<String, Boolean>()
        json?.entrySet()?.forEach { (key, element) ->
            require(key.isNotBlank()) { "flags contains a blank key" }
            require(element.isJsonPrimitive && element.asJsonPrimitive.isBoolean) {
                "flags '$key' must be a boolean"
            }
            result[key.trim().lowercase(Locale.ROOT)] = element.asBoolean
        }
        return result
    }

    private fun decodeForcedAspects(element: JsonElement?): MutableSet<String> {
        val result = linkedSetOf<String>()
        if (element == null || element.isJsonNull) return result
        require(element.isJsonArray) { "forcedAspects must be an array" }
        for (item in element.asJsonArray) {
            require(item.isJsonPrimitive && item.asJsonPrimitive.isString) {
                "forcedAspects entries must be strings"
            }
            val aspect = item.asString.trim().lowercase(Locale.ROOT)
            require(aspect.isNotEmpty()) { "forcedAspects entries must not be blank" }
            result.add(aspect)
        }
        return result
    }

    private fun decodeRideBoosts(json: JsonObject?): MutableMap<RidingStat, Float> {
        val result = linkedMapOf<RidingStat, Float>()
        json?.entrySet()?.forEach { (key, element) ->
            val stat = RidingStat.getByName(key) ?: fail("unknown ride stat '$key'")
            require(element.isJsonPrimitive && element.asJsonPrimitive.isNumber) {
                "rideBoosts '$key' must be a number"
            }
            val value = element.asFloat
            if (value != 0F) result[stat] = value
        }
        return result
    }

    /** Features keep zero values (unlike progress counters), because ranges can start at 0. */
    private fun decodeFeatures(json: JsonObject?): MutableMap<String, Int> {
        val result = linkedMapOf<String, Int>()
        json?.entrySet()?.forEach { (key, element) ->
            require(key.isNotBlank()) { "features contains a blank key" }
            val value = intValue(key, element)
            require(value >= 0) { "features '$key' must not be negative" }
            result[key] = value
        }
        return result
    }

    private fun decodeInteractionCooldowns(json: JsonObject?): MutableMap<String, Int> {
        val result = linkedMapOf<String, Int>()
        json?.entrySet()?.forEach { (key, element) ->
            require(key.isNotBlank()) { "interactionCooldowns contains a blank key" }
            val value = intValue(key, element)
            require(value >= 0) { "interactionCooldowns '$key' must not be negative" }
            if (value > 0) result[key] = value
        }
        return result
    }

    private fun decodeCounters(json: JsonObject?, label: String): MutableMap<String, Int> {
        val result = linkedMapOf<String, Int>()
        json?.entrySet()?.forEach { (key, element) ->
            require(key.isNotBlank()) { "$label contains a blank key" }
            val value = intValue(key, element)
            require(value >= 0) { "$label '$key' must not be negative" }
            if (value > 0) result[key] = value
        }
        return result
    }

    private fun intValue(key: String, element: JsonElement): Int {
        require(element.isJsonPrimitive && element.asJsonPrimitive.isNumber) { "'$key' must be a number" }
        return element.asInt
    }

    private fun fail(message: String): Nothing = throw IllegalArgumentException(message)

    private fun JsonObject.string(key: String): String? = stringValue(key, this[key])

    private fun JsonObject.int(key: String): Int? = numberValue(key, this[key])?.toInt()

    private fun JsonObject.float(key: String): Float? = numberValue(key, this[key])?.toFloat()

    private fun JsonObject.bool(key: String): Boolean? {
        val element = this[key] ?: return null
        if (element.isJsonNull) return null
        require(element.isJsonPrimitive && element.asJsonPrimitive.isBoolean) { "Field '$key' must be a boolean" }
        return element.asBoolean
    }

    private fun JsonObject.obj(key: String): JsonObject? {
        val element = this[key] ?: return null
        if (element.isJsonNull) return null
        require(element.isJsonObject) { "Field '$key' must be an object" }
        return element.asJsonObject
    }

    private fun JsonObject.array(key: String): JsonArray? {
        val element = this[key] ?: return null
        if (element.isJsonNull) return null
        require(element.isJsonArray) { "Field '$key' must be an array" }
        return element.asJsonArray
    }

    private fun stringValue(key: String, element: JsonElement?): String? {
        if (element == null || element.isJsonNull) return null
        require(element.isJsonPrimitive && element.asJsonPrimitive.isString) { "Field '$key' must be a string" }
        return element.asString
    }

    private fun numberValue(key: String, element: JsonElement?): Number? {
        if (element == null || element.isJsonNull) return null
        require(element.isJsonPrimitive && element.asJsonPrimitive.isNumber) { "Field '$key' must be a number" }
        return element.asNumber
    }
}
