/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.spawning

import com.cobblemon.paper.engine.core.Identifier
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.Locale

class SpawnRegistry private constructor(
    val entries: List<SpawnPoolEntry>,
    val presets: Map<String, SpawnPreset>,
    val worldBuckets: Map<String, Double>,
    val fishingBuckets: Map<String, Double>,
    val pokeSnackBuckets: Map<String, Double>,
    val parseErrors: List<String>,
) {
    fun preset(name: String): SpawnPreset? = presets[name.lowercase(Locale.ROOT)]

    val unhandledConditionKeys: Set<String>
        get() = entries.flatMap { entry ->
            entry.condition.unhandledKeys + entry.anticondition?.unhandledKeys.orEmpty() +
                entry.weightMultipliers.flatMap { it.condition.unhandledKeys }
        }.toSet()

    companion object {
        private const val POOL_INDEX = "META-INF/cobblemon/paper/spawn-pool-files.txt"
        private const val POOL_ROOT = "data/cobblemon/spawn_pool_world/"
        private const val PRESET_INDEX = "META-INF/cobblemon/paper/spawn-preset-files.txt"
        private const val PRESET_ROOT = "data/cobblemon/spawn_detail_presets/"
        private const val CONFIG = "data/cobblemon/spawning/best-spawner-config.json"

        fun loadFromClasspath(): SpawnRegistry {
            val loader = SpawnRegistry::class.java.classLoader
            val errors = mutableListOf<String>()
            val entries = mutableListOf<SpawnPoolEntry>()
            for (path in readIndex(loader, POOL_INDEX)) {
                val resource = loader.getResourceAsStream(POOL_ROOT + path)
                    ?: error("Missing spawn pool resource $POOL_ROOT$path")
                resource.bufferedReader(Charsets.UTF_8).use { reader ->
                    parsePoolFile(path, JsonParser.parseReader(reader).asJsonObject, entries, errors)
                }
            }

            val presets = mutableMapOf<String, SpawnPreset>()
            for (path in readIndex(loader, PRESET_INDEX)) {
                val resource = loader.getResourceAsStream(PRESET_ROOT + path)
                    ?: error("Missing spawn preset resource $PRESET_ROOT$path")
                resource.bufferedReader(Charsets.UTF_8).use { reader ->
                    val json = JsonParser.parseReader(reader).asJsonObject
                    val name = path.substringAfterLast('/').removeSuffix(".json").lowercase(Locale.ROOT)
                    presets[name] = SpawnPreset(
                        name = name,
                        condition = SpawnCondition.parse(json.get("condition")?.takeIf { it.isJsonObject }?.asJsonObject),
                        anticondition = SpawnCondition.parse(
                            json.get("anticondition")?.takeIf { it.isJsonObject }?.asJsonObject
                        ),
                    )
                }
            }

            val configStream = loader.getResourceAsStream(CONFIG)
                ?: error("Missing spawner config $CONFIG")
            val config = configStream.bufferedReader(Charsets.UTF_8).use { reader ->
                JsonParser.parseReader(reader).asJsonObject
            }
            return SpawnRegistry(
                entries = entries,
                presets = presets,
                worldBuckets = config.bucketMap("worldBuckets"),
                fishingBuckets = config.bucketMap("fishingBuckets"),
                pokeSnackBuckets = config.bucketMap("pokeSnackBuckets"),
                parseErrors = errors,
            )
        }

        fun of(
            entries: Collection<SpawnPoolEntry>,
            presets: Map<String, SpawnPreset> = emptyMap(),
            buckets: Map<String, Double> = mapOf(
                "common" to 94.0,
                "uncommon" to 5.0,
                "rare" to 0.5,
                "ultra-rare" to 0.2,
                "boss" to 0.3,
            ),
        ): SpawnRegistry = SpawnRegistry(
            entries = entries.toList(),
            presets = presets,
            worldBuckets = buckets,
            fishingBuckets = buckets,
            pokeSnackBuckets = buckets,
            parseErrors = emptyList(),
        )

        private fun readIndex(loader: ClassLoader, path: String): List<String> {
            val stream = loader.getResourceAsStream(path)
                ?: error("Missing generated index $path. Run the Gradle build first.")
            return stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.filter { it.isNotBlank() }.toList()
            }
        }

        private fun JsonObject.bucketMap(key: String): Map<String, Double> {
            val json = get(key)?.takeIf { it.isJsonObject }?.asJsonObject ?: return emptyMap()
            return json.entrySet().mapNotNull { (bucket, value) ->
                if (!value.isJsonPrimitive || !value.asJsonPrimitive.isNumber) return@mapNotNull null
                bucket.lowercase(Locale.ROOT) to value.asDouble
            }.toMap()
        }

        private fun parsePoolFile(
            path: String,
            json: JsonObject,
            entries: MutableList<SpawnPoolEntry>,
            errors: MutableList<String>,
        ) {
            if (json.bool("enabled") == false) return
            val neededInstalled = json.stringArray("neededInstalledMods")
            if (neededInstalled.isNotEmpty()) return
            val spawns = json.get("spawns")?.takeIf { it.isJsonArray }?.asJsonArray ?: return
            spawns.forEachIndexed { index, element ->
                if (!element.isJsonObject) return@forEachIndexed
                val spawn = element.asJsonObject
                try {
                    val parsed = parseSpawn(spawn) ?: return@forEachIndexed
                    entries.add(parsed)
                } catch (e: RuntimeException) {
                    errors.add("$path[$index]: ${e.message}")
                }
            }
        }

        private fun parseSpawn(json: JsonObject): SpawnPoolEntry? {
            val type = json.string("type") ?: "pokemon"
            if (!type.equals("pokemon", true)) return null
            val id = json.string("id") ?: error("spawn is missing 'id'")
            val pokemonText = json.string("pokemon") ?: error("spawn $id is missing 'pokemon'")
            val tokens = pokemonText.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            val species = Identifier.tryParse(tokens.firstOrNull() ?: error("spawn $id has no species"))
                ?: error("spawn $id has an invalid species '$pokemonText'")
            val aspects = tokens.drop(1).map { token ->
                if (token.contains('=')) {
                    val key = token.substringBefore('=').lowercase(Locale.ROOT).replace('_', '-')
                    val value = token.substringAfter('=').lowercase(Locale.ROOT)
                    "$key-$value"
                } else {
                    token.lowercase(Locale.ROOT)
                }
            }.toSet()
            val (minLevel, maxLevel) = parseLevel(json.string("level") ?: "1-100", id)
            val weight = json.double("weight") ?: error("spawn $id is missing 'weight'")
            val condition = SpawnCondition.parse(
                json.get("condition")?.takeIf { it.isJsonObject }?.asJsonObject
            ) ?: SpawnCondition.ANY
            val anticondition = SpawnCondition.parse(
                json.get("anticondition")?.takeIf { it.isJsonObject }?.asJsonObject
            )
            val multipliers = parseWeightMultipliers(json)
            return SpawnPoolEntry(
                id = id,
                species = species,
                aspects = aspects,
                presets = json.stringArray("presets").map { it.lowercase(Locale.ROOT) },
                positionType = (json.string("spawnablePositionType") ?: "grounded").lowercase(Locale.ROOT),
                bucket = (json.string("bucket") ?: "common").lowercase(Locale.ROOT),
                minLevel = minLevel,
                maxLevel = maxLevel,
                weight = weight,
                condition = condition,
                anticondition = anticondition,
                weightMultipliers = multipliers,
            )
        }

        private fun parseWeightMultipliers(json: JsonObject): List<SpawnWeightMultiplier> {
            val result = mutableListOf<SpawnWeightMultiplier>()
            fun add(multiplier: JsonObject) {
                val amount = multiplier.double("multiplier") ?: return
                val conditionJson = multiplier.get("condition")
                    ?.takeIf { it.isJsonObject }?.asJsonObject ?: return
                val condition = SpawnCondition.parse(conditionJson) ?: return
                result.add(SpawnWeightMultiplier(amount, condition))
            }
            json.get("weightMultipliers")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { element ->
                if (element.isJsonObject) add(element.asJsonObject)
            }
            json.get("weightMultiplier")?.let { element ->
                if (element.isJsonObject) {
                    add(element.asJsonObject)
                } else if (element.isJsonArray) {
                    element.asJsonArray.forEach { item ->
                        if (item.isJsonObject) add(item.asJsonObject)
                    }
                }
            }
            return result
        }

        private fun parseLevel(text: String, id: String): Pair<Int, Int> {
            val parts = text.trim().split('-')
            return when (parts.size) {
                1 -> {
                    val level = parts[0].toIntOrNull() ?: error("spawn $id has an invalid level '$text'")
                    level to level
                }
                2 -> {
                    val min = parts[0].toIntOrNull() ?: error("spawn $id has an invalid level '$text'")
                    val max = parts[1].toIntOrNull() ?: error("spawn $id has an invalid level '$text'")
                    min to max
                }
                else -> error("spawn $id has an invalid level '$text'")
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
    }
}
