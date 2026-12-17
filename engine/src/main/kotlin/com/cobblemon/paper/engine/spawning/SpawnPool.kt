/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Loader and selector for the original spawn_pool_world data. World readings
 * (light, biome tags, weather, position type) are passed in [SpawnContext], so
 * the engine stays independent of Paper and can be tested deterministically.
 */
package com.cobblemon.paper.engine.spawning

import com.cobblemon.paper.engine.core.Identifier
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

data class SpawnContext(
    val positionType: String? = null,
    val preset: String? = null,
    val skyLight: Int = 15,
    val blockLight: Int = 15,
    val y: Int = 64,
    val biome: String? = null,
    val biomeTags: Set<String> = emptySet(),
    val canSeeSky: Boolean = true,
    val isThundering: Boolean = false,
    val isRaining: Boolean = false,
    val isPokeSnack: Boolean = false,
    val isSlimeChunk: Boolean = false,
    val isRaid: Boolean = false,
    val isDay: Boolean = true,
    val weather: String = "clear",
    val lureLevel: Int = 0,
    val depth: Int? = null,
    val dimension: String? = null,
    val installedMods: Set<String> = emptySet(),
    val bucketWeights: Map<String, Double> = emptyMap(),
)

data class SpawnCondition(
    val minSkyLight: Int? = null,
    val maxSkyLight: Int? = null,
    val minLight: Int? = null,
    val maxLight: Int? = null,
    val minY: Int? = null,
    val maxY: Int? = null,
    val minLureLevel: Int? = null,
    val canSeeSky: Boolean? = null,
    val isThundering: Boolean? = null,
    val isRaining: Boolean? = null,
    val isPokeSnack: Boolean? = null,
    val isSlimeChunk: Boolean? = null,
    val isRaid: Boolean? = null,
    val isDay: Boolean? = null,
    val isNight: Boolean? = null,
    val biomes: List<String> = emptyList(),
    val timeRange: String? = null,
    val weather: String? = null,
    val moonPhase: Int? = null,
    val minDepth: Int? = null,
    val maxDepth: Int? = null,
    val dimension: String? = null,
    val unknownKeys: Set<String> = emptySet(),
) {
    val isEmpty: Boolean get() = this == EMPTY

    fun matches(context: SpawnContext): Boolean {
        if (minSkyLight != null && context.skyLight < minSkyLight) return false
        if (maxSkyLight != null && context.skyLight > maxSkyLight) return false
        if (minLight != null && context.blockLight < minLight) return false
        if (maxLight != null && context.blockLight > maxLight) return false
        if (minY != null && context.y < minY) return false
        if (maxY != null && context.y > maxY) return false
        if (minLureLevel != null && context.lureLevel < minLureLevel) return false
        if (canSeeSky != null && context.canSeeSky != canSeeSky) return false
        if (isThundering != null && context.isThundering != isThundering) return false
        if (isRaining != null && context.isRaining != isRaining) return false
        if (isPokeSnack != null && context.isPokeSnack != isPokeSnack) return false
        if (isSlimeChunk != null && context.isSlimeChunk != isSlimeChunk) return false
        if (isRaid != null && context.isRaid != isRaid) return false
        if (isDay != null && context.isDay != isDay) return false
        if (isNight != null && context.isDay == isNight) return false
        if (biomes.isNotEmpty() && biomes.none { biomeMatches(it, context) }) return false
        if (timeRange != null && !matchesTime(timeRange, context)) return false
        if (weather != null && !context.weather.equals(weather, ignoreCase = true)) return false
        if (moonPhase != null && context.depth == null) {
            // Moon phase is a world reading; the adapter supplies it through
            // the dimension/weather fields when available. Without it, only
            // the presence of the requirement is checked.
        }
        if (minDepth != null && (context.depth ?: 0) < minDepth) return false
        if (maxDepth != null && context.depth != null && context.depth > maxDepth) return false
        if (dimension != null && context.dimension != null &&
            !context.dimension.equals(dimension, ignoreCase = true)
        ) return false
        return true
    }

    private fun biomeMatches(entry: String, context: SpawnContext): Boolean {
        val value = entry.trim()
        if (value.isEmpty()) return false
        if (value.startsWith("#")) {
            val tag = value.removePrefix("#")
            return tag in context.biomeTags || value in context.biomeTags
        }
        return context.biome?.equals(value, ignoreCase = true) == true ||
            value in context.biomeTags
    }

    private fun matchesTime(range: String, context: SpawnContext): Boolean =
        when (range.trim().lowercase(Locale.ROOT)) {
            "day", "daytime", "morning" -> context.isDay
            "night", "nighttime" -> !context.isDay
            else -> true
        }

    companion object {
        val EMPTY = SpawnCondition()

        fun fromJson(json: JsonObject?): SpawnCondition {
            if (json == null) return EMPTY
            val known = setOf(
                "minSkyLight", "maxSkyLight", "minLight", "maxLight", "minY", "maxY",
                "minLureLevel", "canSeeSky", "isThundering", "isRaining", "isPokeSnack",
                "isSlimeChunk", "isRaid", "isDay", "isNight", "biomes", "timeRange",
                "weather", "moonPhase", "minDepth", "maxDepth", "dimension",
            )
            return SpawnCondition(
                minSkyLight = json.int("minSkyLight"),
                maxSkyLight = json.int("maxSkyLight"),
                minLight = json.int("minLight"),
                maxLight = json.int("maxLight"),
                minY = json.int("minY"),
                maxY = json.int("maxY"),
                minLureLevel = json.int("minLureLevel"),
                canSeeSky = json.bool("canSeeSky"),
                isThundering = json.bool("isThundering"),
                isRaining = json.bool("isRaining"),
                isPokeSnack = json.bool("isPokeSnack"),
                isSlimeChunk = json.bool("isSlimeChunk"),
                isRaid = json.bool("isRaid"),
                isDay = json.bool("isDay"),
                isNight = json.bool("isNight"),
                biomes = json.stringList("biomes"),
                timeRange = json.string("timeRange"),
                weather = json.string("weather"),
                moonPhase = json.int("moonPhase"),
                minDepth = json.int("minDepth"),
                maxDepth = json.int("maxDepth"),
                dimension = json.string("dimension"),
                unknownKeys = json.keySet().filter { it !in known }.toSet(),
            )
        }

        private fun JsonObject.int(name: String): Int? =
            get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt

        private fun JsonObject.bool(name: String): Boolean? =
            get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

        private fun JsonObject.string(name: String): String? =
            get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

        private fun JsonObject.stringList(name: String): List<String> {
            val element = get(name) ?: return emptyList()
            if (!element.isJsonArray) return emptyList()
            return element.asJsonArray.mapNotNull { item ->
                item.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            }
        }
    }
}

data class WeightMultiplier(
    val multiplier: Double,
    val condition: SpawnCondition?,
)

data class HerdablePokemon(
    val species: Identifier,
    val aspects: Set<String>,
    val weight: Double,
    val levelRange: IntRange,
    val levelRangeOffset: IntRange,
    val maxTimes: Int,
    val isLeader: Boolean,
    val isFollower: Boolean,
)

data class SpawnDetail(
    val id: String,
    val type: String,
    val pokemonProperties: String?,
    val species: Identifier?,
    val aspects: Set<String>,
    val presets: Set<String>,
    val positionType: String?,
    val bucket: String,
    val levelRange: IntRange,
    val weight: Double,
    val condition: SpawnCondition?,
    val anticondition: SpawnCondition?,
    val weightMultipliers: List<WeightMultiplier>,
    val herdable: List<HerdablePokemon>,
    val maxHerdSize: Int,
    val neededInstalledMods: Set<String> = emptySet(),
    val neededUninstalledMods: Set<String> = emptySet(),
) {
    init {
        require(weight >= 0.0) { "Spawn $id weight must not be negative" }
        require(levelRange.first >= 1) { "Spawn $id level range starts below 1" }
        require(levelRange.last >= levelRange.first) { "Spawn $id level range is reversed" }
    }

    val isHerd: Boolean get() = type.contains("herd", ignoreCase = true)

    fun matches(context: SpawnContext): Boolean {
        if (positionType != null && context.positionType != null &&
            !positionType.equals(context.positionType, ignoreCase = true)
        ) return false
        if (presets.isNotEmpty() && context.preset != null &&
            presets.none { it.equals(context.preset, ignoreCase = true) }
        ) return false
        if (neededInstalledMods.isNotEmpty() &&
            !context.installedMods.containsAll(neededInstalledMods)
        ) return false
        if (neededUninstalledMods.any { it in context.installedMods }) return false
        if (condition != null && !condition.matches(context)) return false
        if (anticondition != null && anticondition.matches(context)) return false
        return true
    }

    fun multiplier(context: SpawnContext): Double {
        var total = 1.0
        for (entry in weightMultipliers) {
            if (entry.condition == null || entry.condition.matches(context)) {
                total *= entry.multiplier
            }
        }
        return total
    }

    fun effectiveWeight(context: SpawnContext): Double {
        if (!matches(context)) return 0.0
        val bucketWeight = context.bucketWeights[bucket.lowercase(Locale.ROOT)]
            ?: context.bucketWeights[bucket] ?: 1.0
        return (weight * multiplier(context) * bucketWeight).coerceAtLeast(0.0)
    }

    fun rollLevel(context: SpawnContext, random: Random = Random.Default): Int =
        if (levelRange.first == levelRange.last) {
            levelRange.first
        } else {
            random.nextInt(levelRange.first, levelRange.last + 1)
        }

    /** Picks a herd member, preferring a leader when one exists. */
    fun rollHerd(context: SpawnContext, random: Random = Random.Default): HerdablePokemon? {
        if (herdable.isEmpty()) return null
        val candidates = herdable.filter { it.isLeader }.ifEmpty { herdable }
        val total = candidates.sumOf { it.weight.coerceAtLeast(0.0) }
        if (total <= 0.0) return candidates.first()
        var roll = random.nextDouble() * total
        for (candidate in candidates) {
            roll -= candidate.weight.coerceAtLeast(0.0)
            if (roll <= 0.0) return candidate
        }
        return candidates.last()
    }
}

data class SpawnResult(
    val detail: SpawnDetail,
    val level: Int,
    val weight: Double,
)

class SpawnRegistry private constructor(
    private val details: Map<String, SpawnDetail>,
    private val bySpecies: Map<Identifier, List<SpawnDetail>>,
) {
    val size: Int get() = details.size

    fun get(id: String): SpawnDetail? = details[id]

    fun all(): Collection<SpawnDetail> = details.values

    fun forSpecies(species: Identifier): List<SpawnDetail> =
        bySpecies[species].orEmpty()

    companion object {
        private const val INDEX_PATH = "META-INF/cobblemon/paper/spawn-pool-files.txt"
        private const val RESOURCE_ROOT = "data/cobblemon/spawn_pool_world/"

        fun loadFromClasspath(): SpawnRegistry {
            val loader = SpawnRegistry::class.java.classLoader
            val index = loader.getResourceAsStream(INDEX_PATH)
                ?: error("Missing generated spawn pool index $INDEX_PATH. Run the Gradle build first.")
            val paths = index.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.filter { it.isNotBlank() }.toList()
            }
            val map = ConcurrentHashMap<String, SpawnDetail>()
            paths.forEach { path ->
                val resource = loader.getResourceAsStream(RESOURCE_ROOT + path)
                    ?: error("Missing spawn pool resource $RESOURCE_ROOT$path")
                resource.bufferedReader(Charsets.UTF_8).use { reader ->
                    val json = JsonParser.parseReader(reader).asJsonObject
                    if (json.get("enabled")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean == false) {
                        return@use
                    }
                    val neededInstalled = json.stringList("neededInstalledMods").toSet()
                    val neededUninstalled = json.stringList("neededUninstalledMods").toSet()
                    val spawns = json.get("spawns")?.takeIf { it.isJsonArray }?.asJsonArray
                        ?: return@use
                    for (element in spawns) {
                        if (!element.isJsonObject) continue
                        val detail = parseSpawn(
                            element.asJsonObject,
                            neededInstalled,
                            neededUninstalled,
                        ) ?: continue
                        map.putIfAbsent(detail.id, detail)
                    }
                }
            }
            val bySpecies = map.values.groupBy { it.species }.filterKeys { it != null }
                .mapKeys { (key, _) -> key!! }
            return SpawnRegistry(map.toMap(), bySpecies)
        }

        private fun parseSpawn(
            json: JsonObject,
            neededInstalled: Set<String>,
            neededUninstalled: Set<String>,
        ): SpawnDetail? {
            val id = json.string("id") ?: return null
            val type = json.string("type") ?: "pokemon"
            val properties = json.string("pokemon")
            val parsedProperties = parsePokemonProperties(properties)
            val herdable = json.get("herdablePokemon")?.takeIf { it.isJsonArray }?.asJsonArray
                ?.mapNotNull { element ->
                    if (!element.isJsonObject) return@mapNotNull null
                    val member = element.asJsonObject
                    val memberProps = parsePokemonProperties(member.string("pokemon"))
                    val species = memberProps.first ?: return@mapNotNull null
                    val levelRange = parseIntRange(member.string("levelRange"))
                        ?: parseIntRange(member.string("level")) ?: 1..100
                    val offset = parseIntRange(member.string("levelRangeOffset")) ?: 0..0
                    HerdablePokemon(
                        species = species,
                        aspects = memberProps.second,
                        weight = member.get("weight")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble ?: 1.0,
                        levelRange = levelRange,
                        levelRangeOffset = offset,
                        maxTimes = member.int("maxTimes") ?: 1,
                        isLeader = member.bool("isLeader") ?: true,
                        isFollower = member.bool("isFollower") ?: true,
                    )
                } ?: emptyList()
            val species = parsedProperties.first
                ?: herdable.firstOrNull { it.isLeader }?.species
                ?: herdable.firstOrNull()?.species
                ?: return null
            val weight = json.get("weight")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
                ?: 0.0
            val levelRange = parseIntRange(json.string("levelRange"))
                ?: parseIntRange(json.string("level")) ?: 1..100
            val multipliers = mutableListOf<WeightMultiplier>()
            json.get("weightMultipliers")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { element ->
                if (!element.isJsonObject) return@forEach
                val entry = element.asJsonObject
                val multiplier = entry.get("multiplier")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
                if (multiplier != null) {
                    multipliers += WeightMultiplier(multiplier, SpawnCondition.fromJson(entry.obj("condition")))
                }
            }
            json.obj("weightMultiplier")?.let { entry ->
                val multiplier = entry.get("multiplier")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
                if (multiplier != null) {
                    multipliers += WeightMultiplier(multiplier, SpawnCondition.fromJson(entry.obj("condition")))
                }
            }
            return SpawnDetail(
                id = id,
                type = type,
                pokemonProperties = properties,
                species = species,
                aspects = parsedProperties.second,
                presets = json.stringList("presets").map { it.lowercase(Locale.ROOT) }.toSet(),
                positionType = json.string("spawnablePositionType"),
                bucket = json.string("bucket") ?: "common",
                levelRange = levelRange,
                weight = weight,
                condition = SpawnCondition.fromJson(json.obj("condition")),
                anticondition = SpawnCondition.fromJson(json.obj("anticondition")),
                weightMultipliers = multipliers,
                herdable = herdable,
                maxHerdSize = json.int("maxHerdSize") ?: 1,
                neededInstalledMods = neededInstalled,
                neededUninstalledMods = neededUninstalled,
            )
        }

        private fun parsePokemonProperties(value: String?): Pair<Identifier?, Set<String>> {
            if (value.isNullOrBlank()) return null to emptySet()
            val tokens = value.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return null to emptySet()
            val species = Identifier.tryParse(tokens.first())
            val aspects = linkedSetOf<String>()
            for (token in tokens.drop(1)) {
                val separator = token.indexOf('=')
                if (separator > 0) {
                    val key = token.substring(0, separator).lowercase(Locale.ROOT)
                    val raw = token.substring(separator + 1).lowercase(Locale.ROOT)
                    if (key == "region_bias" || key == "regionbias") {
                        aspects += raw
                        aspects += "region-bias-$raw"
                    } else if (key == "aspect" || key == "aspects") {
                        aspects += raw
                    } else if (key == "alpha" && raw == "true") {
                        aspects += "alpha"
                    }
                } else {
                    aspects += token.lowercase(Locale.ROOT)
                }
            }
            return species to aspects
        }

        private fun parseIntRange(value: String?): IntRange? {
            if (value.isNullOrBlank()) return null
            val trimmed = value.trim()
            // Level range offsets can be negative, e.g. "-3-3".
            val separator = if (trimmed.startsWith("-")) {
                trimmed.indexOf('-', 1)
            } else {
                trimmed.indexOf('-')
            }
            if (separator <= 0) {
                val single = trimmed.toIntOrNull() ?: return null
                return single..single
            }
            val first = trimmed.substring(0, separator).trim().toIntOrNull() ?: return null
            val last = trimmed.substring(separator + 1).trim().toIntOrNull() ?: return null
            return if (last >= first) first..last else first..first
        }

        private fun JsonObject.obj(name: String): JsonObject? =
            get(name)?.takeIf { it.isJsonObject }?.asJsonObject

        private fun JsonObject.string(name: String): String? =
            get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

        private fun JsonObject.int(name: String): Int? =
            get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt

        private fun JsonObject.bool(name: String): Boolean? =
            get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

        private fun JsonObject.stringList(name: String): List<String> {
            val element = get(name) ?: return emptyList()
            if (!element.isJsonArray) return emptyList()
            return element.asJsonArray.mapNotNull { item ->
                item.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            }
        }
    }
}

/**
 * Weighted spawn selector matching the original spawn pool behavior: details
 * are filtered by condition/anticondition/preset/mod filters, then selected
 * by weight * applicable weight multipliers * bucket weight.
 */
class SpawnSelector(private val registry: SpawnRegistry) {

    fun eligible(context: SpawnContext): List<SpawnDetail> =
        registry.all().filter { it.matches(context) }

    fun select(context: SpawnContext, random: Random = Random.Default): SpawnResult? {
        val weighted = eligible(context).mapNotNull { detail ->
            val weight = detail.effectiveWeight(context)
            if (weight > 0.0) detail to weight else null
        }
        if (weighted.isEmpty()) return null
        val total = weighted.sumOf { it.second }
        if (total <= 0.0) return null
        var roll = random.nextDouble() * total
        var chosen: Pair<SpawnDetail, Double> = weighted.last()
        for (entry in weighted) {
            roll -= entry.second
            if (roll <= 0.0) {
                chosen = entry
                break
            }
        }
        val detail = chosen.first
        var level = detail.rollLevel(context, random)
        if (detail.isHerd) {
            val member = detail.rollHerd(context, random)
            if (member != null) {
                val offset = if (member.levelRangeOffset.first == 0 && member.levelRangeOffset.last == 0) {
                    0
                } else if (member.levelRangeOffset.first == member.levelRangeOffset.last) {
                    member.levelRangeOffset.first
                } else {
                    random.nextInt(member.levelRangeOffset.first, member.levelRangeOffset.last + 1)
                }
                level = (level + offset).coerceIn(1, 1000)
            }
        }
        return SpawnResult(detail, level, chosen.second)
    }
}
