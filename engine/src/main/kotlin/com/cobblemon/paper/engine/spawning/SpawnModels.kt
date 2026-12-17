/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Spawn pool, spawn detail preset and condition models. The JSON field names
 * are the original Cobblemon names (`spawn_pool_world`, `spawn_detail_presets`
 * and `spawning/best-spawner-config.json`).
 */
package com.cobblemon.paper.engine.spawning

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.evolution.TimeRanges
import com.google.gson.JsonObject

data class SpawnCondition(
    val biomes: List<String> = emptyList(),
    val timeRange: String? = null,
    val isRaining: Boolean? = null,
    val isThundering: Boolean? = null,
    val isPokeSnack: Boolean? = null,
    val minSkyLight: Int? = null,
    val maxSkyLight: Int? = null,
    val minLight: Int? = null,
    val maxLight: Int? = null,
    val minY: Int? = null,
    val maxY: Int? = null,
    val minDepth: Int? = null,
    val maxDepth: Int? = null,
    val fluid: String? = null,
    val canSeeSky: Boolean? = null,
    val minLureLevel: Int? = null,
    val maxLureLevel: Int? = null,
    val moonPhase: String? = null,
    val isSlimeChunk: Boolean? = null,
    val rodType: Identifier? = null,
    val bait: Identifier? = null,
    val minX: Int? = null,
    val maxX: Int? = null,
    val neededBaseBlocks: List<String> = emptyList(),
    val neededNearbyBlocks: List<String> = emptyList(),
    val dimensions: List<String> = emptyList(),
    val structures: List<String> = emptyList(),
    /** Condition keys this port does not evaluate; kept so tooling can report them. */
    val unhandledKeys: Set<String> = emptySet(),
) {
    val isUnconstrained: Boolean
        get() = biomes.isEmpty() && timeRange == null && isRaining == null && isThundering == null &&
            isPokeSnack == null && minSkyLight == null && maxSkyLight == null && minLight == null &&
            maxLight == null && minY == null && maxY == null && minDepth == null && maxDepth == null &&
            fluid == null && canSeeSky == null && minLureLevel == null && maxLureLevel == null &&
            moonPhase == null && isSlimeChunk == null && rodType == null && bait == null &&
            minX == null && maxX == null &&
            neededBaseBlocks.isEmpty() && neededNearbyBlocks.isEmpty() && dimensions.isEmpty() &&
            structures.isEmpty()

    fun matches(context: SpawnContext): Boolean {
        if (biomes.isNotEmpty() && biomes.none(context.biomeMatches)) return false
        if (timeRange != null && !TimeRanges.contains(timeRange, context.timeOfDay)) return false
        if (isRaining != null && context.isRaining != isRaining) return false
        if (isThundering != null && context.isThundering != isThundering) return false
        if (isPokeSnack != null && context.isPokeSnack != isPokeSnack) return false
        if (minSkyLight != null && context.skyLight < minSkyLight) return false
        if (maxSkyLight != null && context.skyLight > maxSkyLight) return false
        if (minLight != null && context.blockLight < minLight) return false
        if (maxLight != null && context.blockLight > maxLight) return false
        if (minY != null && context.y < minY) return false
        if (maxY != null && context.y > maxY) return false
        if (minDepth != null && context.depth < minDepth) return false
        if (maxDepth != null && context.depth > maxDepth) return false
        if (fluid != null && !context.fluidMatches(fluid)) return false
        if (canSeeSky != null && context.canSeeSky != canSeeSky) return false
        if (minLureLevel != null && context.lureLevel < minLureLevel) return false
        if (maxLureLevel != null && context.lureLevel > maxLureLevel) return false
        if (moonPhase != null && !moonPhaseMatches(moonPhase, context.moonPhase)) return false
        if (isSlimeChunk != null && context.isSlimeChunk != isSlimeChunk) return false
        if (rodType != null && context.rodType != rodType) return false
        if (bait != null && context.bait != bait) return false
        if (minX != null && context.x < minX) return false
        if (maxX != null && context.x > maxX) return false
        if (neededBaseBlocks.isNotEmpty() && neededBaseBlocks.none(context.baseBlockMatches)) return false
        if (neededNearbyBlocks.isNotEmpty() && neededNearbyBlocks.none(context.nearbyBlockMatches)) return false
        if (dimensions.isNotEmpty()) {
            val dimension = context.dimension?.toString() ?: return false
            if (dimensions.none { it.equals(dimension, ignoreCase = true) }) return false
        }
        if (structures.isNotEmpty() && structures.none(context.structureMatches)) return false
        return true
    }

    companion object {
        val ANY = SpawnCondition()

        private val handled = setOf(
            "biomes", "timeRange", "isRaining", "isThundering", "isPokeSnack",
            "minSkyLight", "maxSkyLight", "minLight", "maxLight", "minY", "maxY",
            "minDepth", "maxDepth", "fluid", "canSeeSky", "minLureLevel", "maxLureLevel",
            "moonPhase", "isSlimeChunk", "rodType", "bait", "minX", "maxX",
            "neededBaseBlocks", "neededNearbyBlocks",
            "dimensions", "structures",
        )

        fun parse(json: JsonObject?): SpawnCondition? {
            if (json == null) return null
            return SpawnCondition(
                biomes = json.stringArray("biomes"),
                timeRange = json.string("timeRange"),
                isRaining = json.bool("isRaining"),
                isThundering = json.bool("isThundering"),
                isPokeSnack = json.bool("isPokeSnack"),
                minSkyLight = json.int("minSkyLight"),
                maxSkyLight = json.int("maxSkyLight"),
                minLight = json.int("minLight"),
                maxLight = json.int("maxLight"),
                minY = json.int("minY"),
                maxY = json.int("maxY"),
                minDepth = json.int("minDepth"),
                maxDepth = json.int("maxDepth"),
                fluid = json.string("fluid"),
                canSeeSky = json.bool("canSeeSky"),
                minLureLevel = json.int("minLureLevel"),
                maxLureLevel = json.int("maxLureLevel"),
                moonPhase = json.stringOrNumber("moonPhase"),
                isSlimeChunk = json.bool("isSlimeChunk"),
                rodType = json.string("rodType")?.let { Identifier.tryParse(it) },
                bait = json.string("bait")?.let { Identifier.tryParse(it) },
                minX = json.int("minX"),
                maxX = json.int("maxX"),
                neededBaseBlocks = json.stringArray("neededBaseBlocks"),
                neededNearbyBlocks = json.stringArray("neededNearbyBlocks"),
                dimensions = json.stringArray("dimensions"),
                structures = json.stringArray("structures"),
                unhandledKeys = json.keySet().filterNot { it in handled }.toSet(),
            )
        }
    }
}

data class SpawnWeightMultiplier(val multiplier: Double, val condition: SpawnCondition)

data class SpawnPoolEntry(
    val id: String,
    val species: Identifier,
    val aspects: Set<String>,
    val presets: List<String>,
    val positionType: String,
    val bucket: String,
    val minLevel: Int,
    val maxLevel: Int,
    val weight: Double,
    val condition: SpawnCondition,
    val anticondition: SpawnCondition?,
    val weightMultipliers: List<SpawnWeightMultiplier>,
) {
    init {
        require(id.isNotBlank()) { "Spawn id must not be blank" }
        require(minLevel in 1..100) { "Spawn $id minLevel $minLevel outside 1..100" }
        require(maxLevel in minLevel..1000) { "Spawn $id maxLevel $maxLevel outside $minLevel..1000" }
        require(weight > 0.0) { "Spawn $id weight $weight must be positive" }
        require(positionType in POSITION_TYPES) { "Spawn $id has position type $positionType" }
    }

    fun effectiveWeight(context: SpawnContext): Double {
        var result = weight
        for (multiplier in weightMultipliers) {
            if (multiplier.condition.matches(context)) {
                result *= multiplier.multiplier
            }
        }
        return result.coerceAtLeast(0.0)
    }

    companion object {
        val POSITION_TYPES = setOf("grounded", "submerged", "surface", "fishing", "seafloor")
    }
}

data class SpawnPreset(val name: String, val condition: SpawnCondition?, val anticondition: SpawnCondition?)

data class SpawnContext(
    val positionType: String,
    val biomeMatches: (String) -> Boolean,
    val baseBlockMatches: (String) -> Boolean,
    val nearbyBlockMatches: (String) -> Boolean,
    val structureMatches: (String) -> Boolean = { false },
    val skyLight: Int,
    val blockLight: Int,
    val y: Int,
    val depth: Int = 0,
    val timeOfDay: Int,
    val isRaining: Boolean,
    val isThundering: Boolean,
    val isPokeSnack: Boolean = false,
    val isFishing: Boolean = false,
    val dimension: Identifier? = null,
    val canSeeSky: Boolean = true,
    val lureLevel: Int = 0,
    val fluidMatches: (String) -> Boolean = { false },
    val moonPhase: Int = 0,
    val isSlimeChunk: Boolean = false,
    val x: Int = 0,
    val rodType: Identifier? = null,
    val bait: Identifier? = null,
)

/** A spawn chosen by [SpawnSelector]. The caller resolves the form on the species. */
data class SpawnPick(
    val entry: SpawnPoolEntry,
    val level: Int,
)

private fun JsonObject.string(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

private fun JsonObject.int(key: String): Int? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt

private fun JsonObject.bool(key: String): Boolean? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

private fun JsonObject.stringOrNumber(key: String): String? =
    get(key)?.takeIf {
        it.isJsonPrimitive && (it.asJsonPrimitive.isString || it.asJsonPrimitive.isNumber)
    }?.asString

private fun moonPhaseMatches(spec: String, phase: Int): Boolean {
    for (part in spec.split(',')) {
        val trimmed = part.trim()
        if (trimmed.isEmpty()) continue
        val dash = trimmed.indexOf('-')
        if (dash > 0) {
            val min = trimmed.substring(0, dash).trim().toIntOrNull() ?: continue
            val max = trimmed.substring(dash + 1).trim().toIntOrNull() ?: continue
            if (phase in min..max) return true
        } else {
            val value = trimmed.toIntOrNull() ?: continue
            if (phase == value) return true
        }
    }
    return false
}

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
