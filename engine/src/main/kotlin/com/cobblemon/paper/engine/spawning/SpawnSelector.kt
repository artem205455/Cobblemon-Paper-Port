/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.spawning

import kotlin.random.Random

data class SpawnCandidate(val entry: SpawnPoolEntry, val effectiveWeight: Double)

/**
 * Weighted spawn selection matching Cobblemon's best-spawner model: the
 * configured bucket weights choose a bucket first, then the eligible spawns
 * in that bucket are chosen by their weight (including weight multipliers).
 */
object SpawnSelector {
    fun eligible(
        registry: SpawnRegistry,
        context: SpawnContext,
    ): List<SpawnCandidate> {
        return registry.entries.mapNotNull { entry ->
            if (entry.positionType != context.positionType) return@mapNotNull null
            if (!conditionsMatch(entry, registry, context)) return@mapNotNull null
            val weight = entry.effectiveWeight(context)
            if (weight <= 0.0) return@mapNotNull null
            SpawnCandidate(entry, weight)
        }
    }

    fun conditionsMatch(
        entry: SpawnPoolEntry,
        registry: SpawnRegistry,
        context: SpawnContext,
    ): Boolean {
        if (entry.positionType != context.positionType) return false
        if (!entry.condition.matches(context)) return false
        if (entry.anticondition?.matches(context) == true) return false
        for (presetName in entry.presets) {
            val preset = registry.preset(presetName) ?: continue
            if (preset.condition != null && !preset.condition.matches(context)) return false
            if (preset.anticondition?.matches(context) == true) return false
        }
        return true
    }

    fun bucketWeights(registry: SpawnRegistry, context: SpawnContext): Map<String, Double> = when {
        context.isPokeSnack -> registry.pokeSnackBuckets
        context.isFishing -> registry.fishingBuckets
        else -> registry.worldBuckets
    }

    fun choose(
        registry: SpawnRegistry,
        context: SpawnContext,
        random: Random = Random.Default,
    ): SpawnPick? {
        val candidates = eligible(registry, context)
        if (candidates.isEmpty()) return null
        val buckets = bucketWeights(registry, context)
        val byBucket = candidates.groupBy { it.entry.bucket }
            .filterKeys { (buckets[it] ?: 0.0) > 0.0 }
        if (byBucket.isEmpty()) return null

        val bucketChoice = weightedPick(
            items = byBucket.keys.toList(),
            weight = { bucket -> buckets[bucket] ?: 0.0 },
            random = random,
        ) ?: return null
        val bucketCandidates = byBucket.getValue(bucketChoice)
        val entryChoice = weightedPick(
            items = bucketCandidates,
            weight = { candidate -> candidate.effectiveWeight },
            random = random,
        ) ?: return null
        val entry = entryChoice.entry
        val level = if (entry.minLevel >= entry.maxLevel) {
            entry.minLevel
        } else {
            random.nextInt(entry.minLevel, entry.maxLevel + 1)
        }
        return SpawnPick(entry, level)
    }

    private fun <T> weightedPick(items: List<T>, weight: (T) -> Double, random: Random): T? {
        val total = items.sumOf { weight(it).coerceAtLeast(0.0) }
        if (total <= 0.0) return null
        var roll = random.nextDouble() * total
        for (item in items) {
            roll -= weight(item).coerceAtLeast(0.0)
            if (roll < 0.0) return item
        }
        return items.lastOrNull()
    }
}
