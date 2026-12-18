package com.cobblemon.paper.engine.data

import com.cobblemon.paper.engine.pokemon.Pokemon
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Reads old Cobblemon store files (PartyStore `SlotCount`/`SlotN` and
 * PCStore `BoxCount`/`BoxN`/`SlotN` JSON or SNBT compounds) and exported
 * MongoDB Extended JSON documents, converting every Pokémon with
 * [LegacyPokemonImporter] into the canonical [Pokemon] model.
 */
class LegacyStoreImporter(
    species: SpeciesRegistry,
    codec: PokemonJsonCodec = PokemonJsonCodec(species),
) {
    private val importer = LegacyPokemonImporter(species, codec)

    /** Imports the Pokémon in an old PartyStore JSON/SNBT-derived object. */
    fun importPartyStore(json: JsonObject): List<Pokemon> {
        val slotCount = int(json, "SlotCount") ?: int(json, "slotCount") ?: 6
        val result = mutableListOf<Pokemon>()
        for (slot in 0 until slotCount.coerceIn(0, 6)) {
            val element = json.get("Slot$slot") ?: json.get("slot$slot") ?: continue
            if (!element.isJsonObject) continue
            try {
                result.add(importer.importJsonObject(element.asJsonObject))
            } catch (_: RuntimeException) {
                // Skip an invalid slot but keep importing the rest of the store.
            }
        }
        return result
    }

    /** Imports the Pokémon in an old PCStore JSON/SNBT-derived object. */
    fun importPcStore(json: JsonObject): List<Pokemon> {
        val boxCount = int(json, "BoxCount") ?: int(json, "boxCount") ?: 0
        val result = mutableListOf<Pokemon>()
        for (box in 0 until boxCount.coerceIn(0, 30)) {
            val boxElement = json.get("Box$box") ?: json.get("box$box") ?: continue
            if (!boxElement.isJsonObject) continue
            val boxJson = boxElement.asJsonObject
            for (slot in 0 until 30) {
                val element = boxJson.get("Slot$slot") ?: boxJson.get("slot$slot") ?: continue
                if (!element.isJsonObject) continue
                try {
                    result.add(importer.importJsonObject(element.asJsonObject))
                } catch (_: RuntimeException) {
                    // Skip an invalid slot but keep importing the rest of the box.
                }
            }
        }
        // Some exports wrap the boxes in a Boxes array.
        val boxes = json.get("Boxes") ?: json.get("boxes")
        if (result.isEmpty() && boxes != null && boxes.isJsonArray) {
            for (boxElement in boxes.asJsonArray) {
                if (!boxElement.isJsonObject) continue
                val boxJson = boxElement.asJsonObject
                for (slot in 0 until 30) {
                    val element = boxJson.get("Slot$slot") ?: boxJson.get("slot$slot") ?: continue
                    if (!element.isJsonObject) continue
                    try {
                        result.add(importer.importJsonObject(element.asJsonObject))
                    } catch (_: RuntimeException) {
                        // Skip an invalid slot.
                    }
                }
            }
        }
        return result
    }

    /** Imports any old store object, or an empty list when it is not a store. */
    fun importStore(json: JsonObject): List<Pokemon> {
        return when {
            json.has("SlotCount") || json.has("slotCount") || json.has("Slot0") || json.has("slot0") ->
                importPartyStore(json)
            json.has("BoxCount") || json.has("boxCount") || json.has("Box0") || json.has("box0") ||
                json.has("Boxes") || json.has("boxes") -> importPcStore(json)
            else -> emptyList()
        }
    }

    /**
     * Imports a file that may be an old PartyStore/PCStore JSON or SNBT
     * compound, a single legacy Pokémon JSON/MongoDB document, an array of
     * documents or newline-delimited MongoDB export documents.
     */
    fun importAnyFile(text: String): List<Pokemon> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        val parsed = try {
            JsonParser.parseString(trimmed)
        } catch (_: RuntimeException) {
            null
        }
        if (parsed != null) return importElement(parsed)
        if (trimmed.startsWith("{")) {
            val snbt = try {
                importer.snbtToJsonObject(trimmed)
            } catch (_: RuntimeException) {
                null
            }
            if (snbt != null) return importElement(snbt)
        }
        return importLines(trimmed) { element -> importElement(element) }
    }

    /** Imports a binary NBT (`.dat`/`.nbt`) PartyStore/PCStore or Pokémon file. */
    fun importBinaryFile(bytes: ByteArray): List<Pokemon> {
        val json = LegacyBinaryNbt.readObject(bytes)
        val store = importStore(json)
        if (store.isNotEmpty()) return store
        return listOf(importer.importJsonObject(json))
    }

    /** Imports exported MongoDB Extended JSON documents (single, array or NDJSON). */
    fun importMongoDocuments(text: String): List<Pokemon> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        val parsed = try {
            JsonParser.parseString(trimmed)
        } catch (_: RuntimeException) {
            null
        }
        if (parsed != null) return importMongoElement(parsed)
        return importLines(trimmed) { element -> importMongoElement(element) }
    }

    private fun importElement(element: JsonElement): List<Pokemon> {
        if (element.isJsonArray) {
            val result = mutableListOf<Pokemon>()
            for (entry in element.asJsonArray) result.addAll(importElement(entry))
            return result
        }
        if (!element.isJsonObject) return emptyList()
        val json = element.asJsonObject
        val store = importStore(json)
        if (store.isNotEmpty()) return store
        return try {
            listOf(importer.importJsonObject(json))
        } catch (_: RuntimeException) {
            emptyList()
        }
    }

    private fun importMongoElement(element: JsonElement): List<Pokemon> {
        if (element.isJsonArray) {
            val result = mutableListOf<Pokemon>()
            for (entry in element.asJsonArray) result.addAll(importMongoElement(entry))
            return result
        }
        if (!element.isJsonObject) return emptyList()
        val json = element.asJsonObject
        val nested = json.get("pokemon")
        if (nested != null && nested.isJsonArray) {
            val result = mutableListOf<Pokemon>()
            for (entry in nested.asJsonArray) result.addAll(importMongoElement(entry))
            if (result.isNotEmpty()) return result
        }
        // Exported player documents can hold the party and PC arrays.
        val result = mutableListOf<Pokemon>()
        for (key in listOf("party", "Party", "pc", "PC", "pokemon", "Pokemon")) {
            val value = json.get(key) ?: continue
            if (value.isJsonArray) {
                for (entry in value.asJsonArray) result.addAll(importMongoElement(entry))
            } else if (value.isJsonObject) {
                val store = importStore(value.asJsonObject)
                if (store.isNotEmpty()) result.addAll(store) else result.addAll(importMongoElement(value))
            }
        }
        if (result.isNotEmpty()) return result
        return try {
            listOf(importer.importMongo(json.toString()))
        } catch (_: RuntimeException) {
            // Also accept a plain legacy Pokémon JSON document inside a Mongo export.
            try {
                listOf(importer.importJsonObject(json))
            } catch (_: RuntimeException) {
                emptyList()
            }
        }
    }

    private fun importLines(text: String, handler: (JsonElement) -> List<Pokemon>): List<Pokemon> {
        val result = mutableListOf<Pokemon>()
        for (line in text.lines()) {
            val trimmed = line.trim().trimEnd(',')
            if (trimmed.isEmpty() || trimmed == "[" || trimmed == "]") continue
            val parsed = try {
                JsonParser.parseString(trimmed)
            } catch (_: RuntimeException) {
                continue
            }
            result.addAll(handler(parsed))
        }
        return result
    }

    private fun int(json: JsonObject, key: String): Int? =
        json.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
}
