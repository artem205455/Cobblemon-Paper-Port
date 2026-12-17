/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.pokedex

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonElement
import java.util.UUID

/**
 * Canonical JSON payload for the persisted player Pokédex. Records are sorted
 * by species/form/aspects so encoding the same progress always produces the
 * same payload.
 */
object PokedexJsonCodec {
    fun encode(progress: PokedexProgress): JsonObject = JsonObject().apply {
        add("records", JsonArray().apply {
            progress.records().forEach { record ->
                add(JsonObject().apply {
                    addProperty("key", record.key.encode())
                    addProperty("seen", record.seen)
                    addProperty("caught", record.caught)
                })
            }
        })
    }

    fun decode(owner: UUID, json: JsonObject): PokedexProgress {
        val progress = PokedexProgress(owner)
        val element = json.get("records") ?: return progress
        require(element.isJsonArray) { "Pokedex 'records' must be an array" }
        val records = mutableListOf<PokedexProgress.Record>()
        for (item in element.asJsonArray) {
            require(item.isJsonObject) { "Pokedex record must be an object" }
            val entry = item.asJsonObject
            val keyText = string(entry, "key")
                ?: throw IllegalArgumentException("Pokedex record is missing 'key'")
            val key = PokedexKey.decode(keyText)
                ?: throw IllegalArgumentException("Invalid Pokedex key '$keyText'")
            val seen = boolean(entry, "seen") ?: false
            val caught = boolean(entry, "caught") ?: false
            records.add(PokedexProgress.Record(key, seen || caught, caught))
        }
        progress.merge(records)
        return progress
    }

    private fun string(json: JsonObject, key: String): String? =
        json.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun boolean(json: JsonObject, key: String): Boolean? {
        val element: JsonElement = json.get(key) ?: return null
        if (element.isJsonNull) return null
        require(element.isJsonPrimitive && element.asJsonPrimitive.isBoolean) {
            "Pokedex field '$key' must be a boolean"
        }
        return element.asBoolean
    }
}
