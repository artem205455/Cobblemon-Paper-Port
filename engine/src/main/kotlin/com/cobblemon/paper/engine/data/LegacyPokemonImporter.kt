/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Import of old Cobblemon Pokémon data: SNBT/NBT compounds, legacy JSON and
 * MongoDB Extended JSON documents (the old PokemonP1/PokemonP2/PokemonP3
 * codecs and Pokemon save documents) into the canonical model.
 */
package com.cobblemon.paper.engine.data

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.moves.Moves
import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.pokemon.MoveSlot
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.Species
import com.cobblemon.paper.engine.stats.EVs
import com.cobblemon.paper.engine.stats.IVs
import com.cobblemon.paper.engine.stats.Natures
import com.cobblemon.paper.engine.stats.Stat
import com.cobblemon.paper.engine.stats.Stats
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.Locale
import java.util.UUID

/**
 * Imports legacy Pokémon records. All entry points return a validated
 * [Pokemon] from the canonical [PokemonJsonCodec], so imported data follows
 * the same version, stat, move and storage checks as current data.
 */
class LegacyPokemonImporter(
    private val species: SpeciesRegistry,
    private val codec: PokemonJsonCodec = PokemonJsonCodec(species),
) {
    /** Detects and imports JSON, MongoDB Extended JSON or SNBT text. */
    fun importAny(text: String): Pokemon {
        val trimmed = text.trim()
        require(trimmed.isNotEmpty()) { "Empty Pokémon payload" }
        return when {
            trimmed.startsWith("{") && !looksLikeSnbt(trimmed) -> importJson(trimmed)
            trimmed.startsWith("[") -> {
                val parsed = JsonParser.parseString(trimmed)
                if (parsed.isJsonArray) {
                    parseJsonArray(parsed.asJsonArray)
                } else {
                    importJson(trimmed)
                }
            }
            else -> importNbt(trimmed)
        }
    }

    fun importJson(text: String): Pokemon {
        val element = try {
            JsonParser.parseString(text)
        } catch (e: RuntimeException) {
            throw IllegalArgumentException("Invalid legacy Pokémon JSON: ${e.message}", e)
        }
        val json = when {
            element.isJsonObject -> element.asJsonObject
            element.isJsonArray -> {
                val array = element.asJsonArray
                require(array.size() > 0) { "Empty Pokémon JSON array" }
                require(array[0].isJsonObject) { "Pokémon JSON array must contain objects" }
                array[0].asJsonObject
            }
            else -> throw IllegalArgumentException("Legacy Pokémon JSON must be an object")
        }
        return importJsonObject(json)
    }

    /** Imports a JSON object; canonical payloads decode directly. */
    fun importJsonObject(json: JsonObject): Pokemon {
        val canonical = json.deepCopy()
        canonical.remove("_id")
        canonical.remove("version")
        if (canonical.has("uuid") && canonical.has("species") && canonical.has("level") &&
            canonical.has("ivs") && canonical.has("evs") && canonical.has("moves") &&
            !looksLikeExtendedJson(canonical)
        ) {
            return codec.decode(canonical)
        }
        return codec.decode(legacyToCanonical(canonical))
    }

    /** Converts legacy JSON fields (DataKeys names and Mongo wrappers) to canonical JSON. */
    fun legacyToCanonical(json: JsonObject): JsonObject {
        val canonical = JsonObject()
        val uuid = firstString(json, "uuid", "UUID")
            ?: firstUuidArray(json, "uuid", "UUID")
            ?: legacyUuidFromBinary(json.get("uuid") ?: json.get("UUID"))
            ?: mongoUuid(json.get("_id"))
            ?: UUID.randomUUID().toString()
        canonical.addProperty("uuid", uuid)

        val speciesRaw = firstString(json, "species", "Species", "species_identifier")
            ?: json.get("species")?.takeIf { it.isJsonObject }?.asJsonObject?.getString("id")
            ?: json.get("Species")?.takeIf { it.isJsonObject }?.asJsonObject?.getString("name")
            ?: throw IllegalArgumentException("Legacy Pokémon has no species")
        val parsedSpecies = parseSpecies(speciesRaw)
        canonical.addProperty("species", parsedSpecies.id.toString())

        val form = firstString(json, "form", "Form", "formId", "FormId", "form_id")
            ?: parsedSpecies.standardForm.name
        val resolvedForm = parsedSpecies.getFormByName(form)
            ?: parsedSpecies.forms.firstOrNull { it.name.equals(form, true) }
            ?: parsedSpecies.standardForm
        canonical.addProperty("form", resolvedForm.name)

        canonical.addProperty("level", firstInt(json, "level", "Level") ?: 1)
        firstInt(json, "experience", "Experience")?.let { canonical.addProperty("experience", it) }
        firstString(json, "nature", "Nature")?.let { canonical.addProperty("nature", normalizeNature(it)) }
        firstString(json, "mintedNature", "MintedNature")?.let {
            canonical.addProperty("mintedNature", normalizeNature(it))
        }
        firstInt(json, "friendship", "Friendship")?.let { canonical.addProperty("friendship", it) }
        firstInt(json, "health", "Health", "currentHealth")?.let { canonical.addProperty("health", it) }
        firstBool(json, "shiny", "Shiny", "isShiny")?.let { canonical.addProperty("shiny", it) }
        firstString(json, "gender", "Gender")?.let { canonical.addProperty("gender", normalizeGender(it)) }
        firstString(json, "status", "Status")?.let { canonical.addProperty("status", normalizeStatus(it)) }
        firstString(json, "nickname", "Nickname")?.let { canonical.addProperty("nickname", it) }
        firstString(json, "heldItem", "HeldItem", "held_item")?.let {
            canonical.addProperty("heldItem", normalizeIdentifier(it))
        }
        firstString(json, "caughtBall", "CaughtBall", "caught_ball", "ball")?.let {
            canonical.addProperty("caughtBall", normalizeIdentifier(it))
        }
        firstString(json, "originalTrainer", "OriginalTrainer", "PokemonOriginalTrainer")?.let {
            canonical.addProperty("originalTrainer", it)
        }
        firstString(json, "originalTrainerName", "OriginalTrainerName", "PokemonOriginalTrainerName")?.let {
            canonical.addProperty("originalTrainerName", it)
        }
        firstBool(json, "isAlpha", "IsAlpha", "alpha")?.let { canonical.addProperty("isAlpha", it) }
        firstNumber(json, "scaleModifier", "ScaleModifier", "scale_modifier")?.let {
            canonical.addProperty("scaleModifier", it.toFloat())
        }
        firstInt(json, "maxLevel", "MaxLevel")?.let { canonical.addProperty("maxLevel", it) }
        firstString(json, "ability", "Ability")?.let { canonical.addProperty("ability", normalizeIdentifier(it)) }
        firstString(json, "teraType", "TeraType")?.let { canonical.addProperty("teraType", normalizeIdentifier(it)) }
        firstBool(json, "gmaxFactor", "GmaxFactor", "gmax")?.let { canonical.addProperty("gmaxFactor", it) }
        firstInt(json, "dmaxLevel", "DmaxLevel")?.let { canonical.addProperty("dmaxLevel", it) }

        val ivsObject = firstObject(json, "ivs", "IVs")
        val ivsBase = ivsObject?.get("Base")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: ivsObject?.get("base")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: ivsObject
        canonical.add("ivs", convertStats(ivsBase))
        val hyperTrained = firstObject(json, "hyperTrainedIvs", "HyperTrainedIvs", "hyper_trained_ivs")
            ?: ivsObject?.get("HyperTrained")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: ivsObject?.get("hyperTrained")?.takeIf { it.isJsonObject }?.asJsonObject
        hyperTrained?.let {
            val converted = convertStats(it)
            if (converted.size() > 0) canonical.add("hyperTrainedIvs", converted)
        }
        val evsObject = firstObject(json, "evs", "EVs")
        val evsBase = evsObject?.get("Base")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: evsObject?.get("base")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: evsObject
        canonical.add("evs", convertStats(evsBase))

        val moves = firstArray(json, "moves", "Moves", "moveSet", "MoveSet")
        canonical.add("moves", convertMoves(moves))
        firstArray(json, "benchedMoves", "BenchedMoves")?.let { array ->
            canonical.add("benchedMoves", JsonArray().apply {
                array.forEach { element ->
                    val raw = when {
                        element.isJsonPrimitive -> element.asString
                        element.isJsonObject -> element.asJsonObject.getString("move")
                            ?: element.asJsonObject.getString("MoveName")
                            ?: element.asJsonObject.getString("moveName")
                            ?: element.asJsonObject.getString("id")
                            ?: element.asJsonObject.getString("name")
                        else -> null
                    } ?: return@forEach
                    add(normalizeIdentifier(raw))
                }
            })
        }

        convertCounters(firstObject(json, "evolutionProgress", "EvolutionProgress", "progress"))?.let {
            canonical.add("evolutionProgress", it)
        }
        convertCounters(firstObject(json, "defeatedPokemon", "DefeatedPokemon", "defeated"))?.let {
            canonical.add("defeatedPokemon", it)
        }
        convertFeatures(
            firstArray(json, "features", "Features"),
            firstObject(json, "properties", "Properties", "stringProperties"),
        )?.let { (features, properties) ->
            if (features.size() > 0) canonical.add("features", features)
            if (properties.size() > 0) canonical.add("properties", properties)
        }
        return canonical
    }

    /** Parses legacy NBT/SNBT (including compound tags) into a Pokémon. */
    fun importNbt(text: String): Pokemon {
        val parsed = Snbt.parse(text)
        val canonical = legacyToCanonical(snbtToJson(parsed))
        return codec.decode(canonical)
    }

    /** Imports binary NBT (gzip or raw) from old `.dat`/`.nbt` Pokémon files. */
    fun importBinaryNbt(bytes: ByteArray): Pokemon {
        val canonical = legacyToCanonical(LegacyBinaryNbt.readObject(bytes))
        return codec.decode(canonical)
    }

    /** Imports a MongoDB Extended JSON document (or a wrapper containing `pokemon`). */
    fun importMongo(text: String): Pokemon {
        val parsed = JsonParser.parseString(text)
        require(parsed.isJsonObject) { "MongoDB Pokémon document must be an object" }
        val document = parsed.asJsonObject
        val nested = document.get("pokemon")?.takeIf { it.isJsonObject }?.asJsonObject
        val source = nested ?: document
        val canonical = legacyToCanonical(source.deepCopy())
        val uuid = mongoUuid(document.get("_id"))
        if (uuid != null && document.has("_id")) {
            canonical.addProperty("uuid", uuid)
        }
        return codec.decode(canonical)
    }

    private fun parseJsonArray(array: JsonArray): Pokemon {
        require(array.size() > 0) { "Empty Pokémon JSON array" }
        require(array[0].isJsonObject) { "Pokémon JSON array must contain objects" }
        return importJsonObject(array[0].asJsonObject)
    }

    private fun parseSpecies(raw: String): Species {
        val identifier = Identifier.tryParse(raw)
            ?: throw IllegalArgumentException("Invalid species '$raw'")
        val direct = species.get(identifier) ?: species.get(raw)
        if (direct != null) return direct
        val path = identifier.path.lowercase(Locale.ROOT)
        return species.get(path)
            ?: throw IllegalArgumentException("Unknown species '$raw'")
    }

    private fun convertStats(json: JsonObject?): JsonObject {
        val result = JsonObject()
        if (json == null) return result
        json.entrySet().forEach { (key, element) ->
            val stat = legacyStat(key) ?: return@forEach
            val value = unwrapNumber(element)?.toInt() ?: when {
                element.isJsonPrimitive && element.asJsonPrimitive.isNumber -> element.asInt
                element.isJsonObject -> {
                    val obj = element.asJsonObject
                    obj.get("value")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
                        ?: obj.get("amount")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
                }
                else -> null
            } ?: return@forEach
            result.addProperty(statKey(stat), value)
        }
        return result
    }

    private fun convertMoves(array: JsonArray?): JsonArray {
        val result = JsonArray()
        array?.forEach { element ->
            val moveRaw: String?
            val pp: Int
            val maxPp: Int
            if (element.isJsonObject) {
                val json = element.asJsonObject
                moveRaw = json.getString("move") ?: json.getString("MoveName")
                    ?: json.getString("moveName") ?: json.getString("Move")
                    ?: json.getString("id") ?: json.getString("name")
                    ?: json.getString("moveName")
                pp = json.get("pp")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
                    ?: json.get("MovePP")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
                    ?: json.get("currentPp")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
                    ?: 0
                maxPp = json.get("maxPp")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
                    ?: json.get("ppMax")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
                    ?: json.get("maxPP")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
                    ?: 0
            } else if (element.isJsonPrimitive) {
                moveRaw = element.asString
                pp = 0
                maxPp = 0
            } else {
                return@forEach
            }
            if (moveRaw.isNullOrBlank()) return@forEach
            val move = normalizeIdentifier(moveRaw)
            val templatePp = Moves.getByName(move.substringAfter(':'))?.pp ?: 0
            val effectiveMax = maxOf(maxPp, pp, templatePp).coerceAtLeast(1)
            result.add(JsonObject().apply {
                addProperty("move", move)
                addProperty("pp", pp.coerceIn(0, effectiveMax))
                addProperty("maxPp", effectiveMax)
            })
        }
        return result
    }

    private fun convertCounters(json: JsonObject?): JsonObject? {
        if (json == null) return null
        val result = JsonObject()
        json.entrySet().forEach { (key, element) ->
            val value = when {
                element.isJsonPrimitive && element.asJsonPrimitive.isNumber -> element.asInt
                element.isJsonObject -> unwrapNumber(element)?.toInt()
                else -> null
            } ?: return@forEach
            if (value > 0) result.addProperty(key, value)
        }
        return result
    }

    private fun convertFeatures(features: JsonArray?, properties: JsonObject?): Pair<JsonObject, JsonObject>? {
        if (features == null && properties == null) return null
        val numeric = JsonObject()
        val strings = JsonObject()
        features?.forEach { element ->
            if (element.isJsonObject) {
                val json = element.asJsonObject
                val name = json.getString("name") ?: json.getString("id")
                    ?: json.getString("feature") ?: return@forEach
                val key = name.substringAfter(':').lowercase(Locale.ROOT).replace('-', '_')
                val value = unwrapNumber(json.get("value") ?: json.get("amount") ?: json.get("coins"))
                when {
                    value != null -> numeric.addProperty(key, value.toInt().coerceAtLeast(0))
                    json.get("value")?.let { it.isJsonPrimitive && it.asJsonPrimitive.isString } == true ->
                        strings.addProperty(key, json.get("value").asString)
                }
            } else if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
                val key = element.asString.substringAfter(':').lowercase(Locale.ROOT).replace('-', '_')
                numeric.addProperty(key, 1)
            }
        }
        properties?.entrySet()?.forEach { (key, element) ->
            if (!element.isJsonPrimitive) return@forEach
            if (element.asJsonPrimitive.isNumber) {
                numeric.addProperty(key, element.asInt)
            } else if (element.asJsonPrimitive.isString) {
                strings.addProperty(key, element.asString)
            }
        }
        return numeric to strings
    }

    private fun legacyStat(key: String): Stat? {
        val normalized = key.trim().lowercase(Locale.ROOT)
            .replace(" ", "_").replace("-", "_")
        return when (normalized) {
            "hp", "health" -> Stats.HP
            "attack", "atk" -> Stats.ATTACK
            "defence", "defense", "def" -> Stats.DEFENCE
            "special_attack", "sp_attack", "spatk", "sp_att", "specialattack" -> Stats.SPECIAL_ATTACK
            "special_defence", "special_defense", "sp_defence", "sp_defense", "spdef", "sp_def", "specialdefence", "specialdefense" -> Stats.SPECIAL_DEFENCE
            "speed", "spd", "spe" -> Stats.SPEED
            else -> Stats.fromKey(normalized)
        }
    }

    private fun statKey(stat: Stat): String = when (stat) {
        Stats.HP -> "hp"
        Stats.ATTACK -> "attack"
        Stats.DEFENCE -> "defence"
        Stats.SPECIAL_ATTACK -> "special_attack"
        Stats.SPECIAL_DEFENCE -> "special_defence"
        Stats.SPEED -> "speed"
        else -> stat.identifier.path
    }

    /** Parses legacy NBT/SNBT text into a JSON object (used for old store files). */
    fun snbtToJsonObject(text: String): JsonObject = snbtToJson(Snbt.parse(text))

    private fun normalizeStatus(raw: String): String {
        val value = raw.trim().lowercase(Locale.ROOT)
        return when (value) {
            "burn", "brn", "b" -> "brn"
            "paralysis", "paralyze", "par", "p" -> "par"
            "poison", "psn" -> "psn"
            "toxic", "tox" -> "tox"
            "sleep", "slp", "s" -> "slp"
            "freeze", "frz" -> "frz"
            else -> value
        }
    }

    private fun normalizeGender(raw: String): String {
        val value = raw.trim().lowercase(Locale.ROOT)
        return when (value) {
            "male", "m", "1", "true" -> Gender.MALE.name
            "female", "f", "0", "2", "false" -> Gender.FEMALE.name
            "genderless", "none", "n", "-1", "3" -> Gender.GENDERLESS.name
            else -> raw.trim().uppercase(Locale.ROOT)
        }
    }

    private fun normalizeNature(raw: String): String {
        val normalized = raw.trim().lowercase(Locale.ROOT)
        val nature = Natures.getNature(normalized)
            ?: Natures.getNature(raw.trim())
        return nature?.identifier?.toString() ?: raw.trim()
    }

    private fun normalizeIdentifier(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return trimmed
        val id = Identifier.tryParse(trimmed)
        return when {
            id != null -> id.toString()
            trimmed.contains(':') -> trimmed.lowercase(Locale.ROOT)
            else -> "cobblemon:${trimmed.lowercase(Locale.ROOT)}"
        }
    }

    private fun firstString(json: JsonObject, vararg keys: String): String? {
        for (key in keys) {
            val element = json.get(key) ?: continue
            when {
                element.isJsonPrimitive && element.asJsonPrimitive.isString -> return element.asString
                element.isJsonObject -> {
                    val obj = element.asJsonObject
                    obj.getString("name")?.let { return it }
                    obj.getString("id")?.let { return it }
                    obj.getString("value")?.let { return it }
                    obj.getString("text")?.let { return it }
                    obj.getString("translate")?.let { return it }
                    obj.getString("AbilityName")?.let { return it }
                    obj.getString("StatusName")?.let { return it }
                    obj.getString("NatureName")?.let { return it }
                    obj.getString("FormName")?.let { return it }
                    obj.getString("MoveName")?.let { return it }
                    obj.getString("Item")?.let { return it }
                    obj.getString("item")?.let { return it }
                }
            }
        }
        return null
    }

    private fun firstInt(json: JsonObject, vararg keys: String): Int? {
        for (key in keys) {
            val element = json.get(key) ?: continue
            val number = unwrapNumber(element)
            if (number != null) return number.toInt()
            if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
                element.asString.toIntOrNull()?.let { return it }
            }
        }
        return null
    }

    private fun firstNumber(json: JsonObject, vararg keys: String): Number? {
        for (key in keys) {
            val element = json.get(key) ?: continue
            unwrapNumber(element)?.let { return it }
            if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
                element.asString.toDoubleOrNull()?.let { return it }
            }
        }
        return null
    }

    private fun firstBool(json: JsonObject, vararg keys: String): Boolean? {
        for (key in keys) {
            val element = json.get(key) ?: continue
            when {
                element.isJsonPrimitive && element.asJsonPrimitive.isBoolean -> return element.asBoolean
                element.isJsonPrimitive && element.asJsonPrimitive.isNumber -> return element.asInt != 0
                element.isJsonPrimitive && element.asJsonPrimitive.isString -> {
                    when (element.asString.trim().lowercase(Locale.ROOT)) {
                        "true", "1", "yes" -> return true
                        "false", "0", "no" -> return false
                    }
                }
            }
        }
        return null
    }

    private fun firstObject(json: JsonObject, vararg keys: String): JsonObject? {
        for (key in keys) {
            val element = json.get(key) ?: continue
            if (element.isJsonObject) return element.asJsonObject
        }
        return null
    }

    private fun firstArray(json: JsonObject, vararg keys: String): JsonArray? {
        for (key in keys) {
            val element = json.get(key) ?: continue
            if (element.isJsonArray) return element.asJsonArray
        }
        return null
    }

    private fun firstUuidArray(json: JsonObject, vararg keys: String): String? {
        for (key in keys) {
            val element = json.get(key) ?: continue
            if (element.isJsonArray) return uuidFromArray(element.asJsonArray)
            if (element.isJsonObject) {
                val obj = element.asJsonObject
                obj.get("value")?.takeIf { it.isJsonArray }?.let { return uuidFromArray(it.asJsonArray) }
            }
        }
        return null
    }

    private fun uuidFromArray(array: JsonArray): String? {
        if (array.size() < 4) return null
        val ints = array.take(4).mapNotNull { element ->
            when {
                element.isJsonPrimitive && element.asJsonPrimitive.isNumber -> element.asInt
                else -> null
            }
        }
        if (ints.size != 4) return null
        val high = (ints[0].toLong() and 0xFFFFFFFFL) shl 32 or (ints[1].toLong() and 0xFFFFFFFFL)
        val low = (ints[2].toLong() and 0xFFFFFFFFL) shl 32 or (ints[3].toLong() and 0xFFFFFFFFL)
        return UUID(high, low).toString()
    }

    private fun legacyUuidFromBinary(element: JsonElement?): String? {
        if (element == null) return null
        if (element.isJsonObject) {
            val obj = element.asJsonObject
            val binary = obj.get("\$binary") ?: obj
            val base64 = binary.takeIf { it.isJsonObject }?.asJsonObject?.getString("base64")
                ?: binary.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                ?: return null
            return try {
                val bytes = java.util.Base64.getDecoder().decode(base64)
                if (bytes.size != 16) return null
                var high = 0L
                var low = 0L
                for (i in 0 until 8) {
                    high = (high shl 8) or (bytes[i].toLong() and 0xFF)
                    low = (low shl 8) or (bytes[i + 8].toLong() and 0xFF)
                }
                UUID(high, low).toString()
            } catch (_: RuntimeException) {
                null
            }
        }
        return null
    }

    private fun mongoUuid(element: JsonElement?): String? {
        if (element == null) return null
        if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
            return try {
                UUID.fromString(element.asString).toString()
            } catch (_: RuntimeException) {
                null
            }
        }
        if (element.isJsonObject) {
            val obj = element.asJsonObject
            obj.get("\$binary")?.let { binary ->
                legacyUuidFromBinary(binary)?.let { return it }
            }
            obj.get("\$uuid")?.let { uuid ->
                if (uuid.isJsonPrimitive && uuid.asJsonPrimitive.isString) {
                    return try {
                        UUID.fromString(uuid.asString).toString()
                    } catch (_: RuntimeException) {
                        null
                    }
                }
            }
        }
        return null
    }

    private fun unwrapNumber(element: JsonElement?): Number? {
        if (element == null) return null
        if (element.isJsonPrimitive && element.asJsonPrimitive.isNumber) {
            return element.asNumber
        }
        if (element.isJsonObject) {
            val obj = element.asJsonObject
            for (key in listOf("\$numberInt", "\$numberLong", "\$numberDouble", "\$numberDecimal", "value")) {
                val inner = obj.get(key) ?: continue
                if (inner.isJsonPrimitive && inner.asJsonPrimitive.isNumber) return inner.asNumber
                if (inner.isJsonPrimitive && inner.asJsonPrimitive.isString) {
                    inner.asString.toDoubleOrNull()?.let { return it }
                }
            }
            obj.get("\$numberDouble")?.takeIf { it.isJsonPrimitive }?.asString?.toDoubleOrNull()
                ?.let { return it }
        }
        return null
    }

    private fun looksLikeExtendedJson(json: JsonObject): Boolean =
        json.entrySet().any { (_, value) -> containsExtendedMarker(value) }

    private fun containsExtendedMarker(element: JsonElement): Boolean {
        if (element.isJsonObject) {
            val obj = element.asJsonObject
            if (obj.keySet().any { it.startsWith("\$") }) return true
            return obj.entrySet().any { containsExtendedMarker(it.value) }
        }
        if (element.isJsonArray) {
            return element.asJsonArray.any { containsExtendedMarker(it) }
        }
        return false
    }

    private fun looksLikeSnbt(text: String): Boolean {
        // JSON uses quoted keys and colons; SNBT uses unquoted keys and ':' after keys too.
        // Any trailing type suffixes (1b, 2L, 3.0f) or [I; arrays identify SNBT.
        if (Regex("\\[\\s*[BIL];").containsMatchIn(text)) return true
        if (Regex(":[^,\\]}]*[bBsSlLfFdD]\\s*[,}\\]\\s]").containsMatchIn(text)) return true
        return false
    }

    private fun snbtToJson(value: SnbtValue): JsonObject {
        val map = when (value) {
            is SnbtValue.Compound -> value.values
            is SnbtValue.Wrapped -> value.value as? Map<*, *> ?: emptyMap<String, Any?>()
            else -> emptyMap<String, Any?>()
        }
        val result = JsonObject()
        map.forEach { (key, raw) ->
            val name = key?.toString() ?: return@forEach
            result.add(name, toJson(raw))
        }
        return result
    }

    private fun toJson(value: Any?): JsonElement = when (value) {
        null -> com.google.gson.JsonNull.INSTANCE
        is SnbtValue.Compound -> {
            val obj = JsonObject()
            value.values.forEach { (key, item) -> obj.add(key.toString(), toJson(item)) }
            obj
        }
        is SnbtValue.ListValue -> JsonArray().apply {
            value.values.forEach { add(toJson(it)) }
        }
        is SnbtValue.IntArray -> JsonArray().apply { value.values.forEach { add(it) } }
        is SnbtValue.ByteArray -> JsonArray().apply { value.values.forEach { add(it) } }
        is SnbtValue.LongArray -> JsonArray().apply { value.values.forEach { add(it) } }
        is SnbtValue.Wrapped -> toJson(value.value)
        is Boolean -> com.google.gson.JsonPrimitive(value)
        is Number -> com.google.gson.JsonPrimitive(value)
        is String -> com.google.gson.JsonPrimitive(value)
        else -> com.google.gson.JsonPrimitive(value.toString())
    }

    private sealed interface SnbtValue {
        data class Compound(val values: Map<String, Any?>) : SnbtValue
        data class ListValue(val values: List<Any?>) : SnbtValue
        data class IntArray(val values: List<Int>) : SnbtValue
        data class ByteArray(val values: List<Int>) : SnbtValue
        data class LongArray(val values: List<Long>) : SnbtValue
        data class Wrapped(val value: Any?) : SnbtValue
    }

    /** Minimal SNBT parser covering compounds, lists, typed arrays and numbers. */
    private object Snbt {
        fun parse(text: String): SnbtValue {
            val parser = Parser(text)
            val value = parser.value()
            parser.skipWhitespace()
            require(parser.index >= text.length) { "Unexpected trailing SNBT input at ${parser.index}" }
            return SnbtValue.Wrapped(
                when (value) {
                    is SnbtValue.Compound -> value.values
                    is SnbtValue.Wrapped -> value.value
                    else -> value
                }
            )
        }

        private class Parser(private val text: String) {
            var index = 0

            fun value(): Any? {
                skipWhitespace()
                if (index >= text.length) error("Unexpected end of SNBT")
                return when (text[index]) {
                    '{' -> compound()
                    '[' -> listOrArray()
                    '"', '\'' -> quotedString()
                    else -> bareValue()
                }
            }

            fun skipWhitespace() {
                while (index < text.length && text[index].isWhitespace()) index++
            }

            private fun compound(): SnbtValue.Compound {
                expect('{')
                val values = linkedMapOf<String, Any?>()
                skipWhitespace()
                if (peek('}')) {
                    index++
                    return SnbtValue.Compound(values)
                }
                while (true) {
                    skipWhitespace()
                    val key = when (text.getOrNull(index)) {
                        '"', '\'' -> quotedString()
                        else -> bareKey()
                    }
                    skipWhitespace()
                    expect(':')
                    val value = value()
                    values[key] = value
                    skipWhitespace()
                    if (peek(',')) {
                        index++
                        continue
                    }
                    if (peek('}')) {
                        index++
                        return SnbtValue.Compound(values)
                    }
                    error("Expected ',' or '}' in SNBT compound at $index")
                }
            }

            private fun listOrArray(): Any {
                expect('[')
                skipWhitespace()
                if (index + 1 < text.length && text[index].isLetter() && text[index + 1] == ';') {
                    val type = text[index].uppercaseChar()
                    index += 2
                    val values = mutableListOf<Any>()
                    while (true) {
                        skipWhitespace()
                        if (peek(']')) {
                            index++
                            break
                        }
                        values.add(bareValue() ?: error("Empty typed array element"))
                        skipWhitespace()
                        if (peek(',')) {
                            index++
                            continue
                        }
                        if (peek(']')) {
                            index++
                            break
                        }
                        error("Expected ',' or ']' in SNBT array at $index")
                    }
                    return when (type) {
                        'B' -> SnbtValue.ByteArray(values.map { (it as Number).toInt() })
                        'I' -> SnbtValue.IntArray(values.map { (it as Number).toInt() })
                        'L' -> SnbtValue.LongArray(values.map { (it as Number).toLong() })
                        else -> error("Unknown SNBT array type $type")
                    }
                }
                val values = mutableListOf<Any?>()
                if (peek(']')) {
                    index++
                    return SnbtValue.ListValue(values)
                }
                while (true) {
                    values.add(value())
                    skipWhitespace()
                    if (peek(',')) {
                        index++
                        continue
                    }
                    if (peek(']')) {
                        index++
                        return SnbtValue.ListValue(values)
                    }
                    error("Expected ',' or ']' in SNBT list at $index")
                }
            }

            private fun quotedString(): String {
                val quote = text[index]
                index++
                val builder = StringBuilder()
                while (index < text.length) {
                    val c = text[index++]
                    when {
                        c == quote -> return builder.toString()
                        c == '\\' && index < text.length -> {
                            val escaped = text[index++]
                            builder.append(
                                when (escaped) {
                                    'n' -> '\n'
                                    't' -> '\t'
                                    'r' -> '\r'
                                    'b' -> '\b'
                                    'f' -> '\u000C'
                                    else -> escaped
                                }
                            )
                        }
                        else -> builder.append(c)
                    }
                }
                error("Unterminated SNBT string")
            }

            private fun bareKey(): String {
                skipWhitespace()
                val start = index
                while (index < text.length && text[index] != ':' && !text[index].isWhitespace()) index++
                require(index > start) { "Empty SNBT key at $index" }
                return text.substring(start, index)
            }

            private fun bareValue(): Any? {
                skipWhitespace()
                if (index >= text.length) error("Expected SNBT value")
                val start = index
                while (index < text.length && text[index] !in ",}]" && !text[index].isWhitespace()) index++
                if (start == index) error("Expected SNBT value at $index")
                val raw = text.substring(start, index)
                return parseBare(raw)
            }

            private fun parseBare(raw: String): Any? {
                val lower = raw.lowercase(Locale.ROOT)
                if (lower == "true") return true
                if (lower == "false") return false
                if (raw.length > 1) {
                    val last = raw.last().lowercaseChar()
                    val number = raw.dropLast(1)
                    when (last) {
                        'b' -> number.toIntOrNull()?.let { return it }
                        's' -> number.toIntOrNull()?.let { return it }
                        'l' -> number.toLongOrNull()?.let { return it }
                        'f' -> number.toFloatOrNull()?.let { return it }
                        'd' -> number.toDoubleOrNull()?.let { return it }
                    }
                }
                raw.toLongOrNull()?.let { return it }
                raw.toDoubleOrNull()?.let { return it }
                return raw.trim('"', '\'')
            }

            private fun peek(c: Char): Boolean = index < text.length && text[index] == c

            private fun expect(c: Char) {
                skipWhitespace()
                require(peek(c)) { "Expected '$c' at $index" }
                index++
            }
        }
    }

    private fun JsonObject.getString(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
}
