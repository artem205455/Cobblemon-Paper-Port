/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.pokedex

import com.cobblemon.paper.engine.core.Identifier
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap

/** One dex from the original `data/cobblemon/dexes` registry. */
data class PokedexDefinition(
    val id: Identifier,
    val type: String,
    val sortOrder: Int,
    val entries: List<Identifier>,
) {
    init {
        require(entries.distinct().size == entries.size) { "Dex $id contains duplicate entries" }
    }

    val size: Int get() = entries.size

    fun contains(species: Identifier): Boolean = entries.any { it == species || it.path == species.path }
}

class PokedexRegistry private constructor(
    private val dexes: Map<Identifier, PokedexDefinition>,
) {
    private val ordered: List<PokedexDefinition> = dexes.values.sortedWith(
        compareBy<PokedexDefinition> { it.sortOrder }.thenBy { it.id.toString() }
    )

    val size: Int get() = dexes.size

    fun get(id: Identifier): PokedexDefinition? = dexes[id]

    fun get(name: String): PokedexDefinition? {
        val normalized = name.trim().lowercase()
        Identifier.tryParse(normalized)?.let { id -> dexes[id]?.let { return it } }
        return ordered.firstOrNull { it.id.path == normalized.substringAfter(':') }
    }

    fun require(id: Identifier): PokedexDefinition = get(id) ?: error("Unknown dex $id")

    fun all(): List<PokedexDefinition> = ordered

    fun forSpecies(species: Identifier): List<PokedexDefinition> =
        ordered.filter { dex -> dex.contains(species) }

    companion object {
        private const val INDEX_PATH = "META-INF/cobblemon/paper/dex-files.txt"
        private const val RESOURCE_ROOT = "data/cobblemon/dexes/"

        private data class RawDex(
            val id: Identifier,
            val type: String,
            val sortOrder: Int,
            val entries: List<Identifier>,
            val subDexIds: List<Identifier>,
        )

        fun loadFromClasspath(): PokedexRegistry {
            val loader = PokedexRegistry::class.java.classLoader
            val index = loader.getResourceAsStream(INDEX_PATH)
                ?: error("Missing generated dex index $INDEX_PATH. Run the Gradle build first.")
            val paths = index.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.filter { it.isNotBlank() }.toList()
            }
            val raw = linkedMapOf<Identifier, RawDex>()
            paths.forEach { path ->
                val resource = loader.getResourceAsStream(RESOURCE_ROOT + path)
                    ?: error("Missing dex resource $RESOURCE_ROOT$path")
                resource.bufferedReader(Charsets.UTF_8).use { reader ->
                    val json = JsonParser.parseReader(reader).asJsonObject
                    val idText = json.string("id") ?: path.substringAfterLast('/').removeSuffix(".json")
                    val id = Identifier.tryParse(idText)
                        ?: Identifier.cobblemon(path.substringAfterLast('/').removeSuffix(".json"))
                    val entries = json.get("entries")?.takeIf { it.isJsonArray }?.asJsonArray
                        ?.mapNotNull { element ->
                            element.takeIf { it.isJsonPrimitive }?.asString?.let { Identifier.tryParse(it) }
                        } ?: emptyList()
                    val subDexIds = json.get("subDexIds")?.takeIf { it.isJsonArray }?.asJsonArray
                        ?.mapNotNull { element ->
                            element.takeIf { it.isJsonPrimitive }?.asString?.let { Identifier.tryParse(it) }
                        } ?: emptyList()
                    val previous = raw.putIfAbsent(
                        id,
                        RawDex(
                            id = id,
                            type = json.string("type") ?: "cobblemon:simple_pokedex_def",
                            sortOrder = json.get("sortOrder")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0,
                            entries = entries,
                            subDexIds = subDexIds,
                        ),
                    )
                    require(previous == null) { "Duplicate dex $id from $path" }
                }
            }

            val resolved = ConcurrentHashMap<Identifier, PokedexDefinition>()
            fun resolve(id: Identifier, stack: MutableSet<Identifier>): PokedexDefinition {
                resolved[id]?.let { return it }
                val definition = raw[id] ?: error("Unknown sub-dex $id")
                require(stack.add(id)) { "Cyclic dex reference involving $id" }
                val allEntries = linkedSetOf<Identifier>()
                allEntries.addAll(definition.entries)
                for (subId in definition.subDexIds) {
                    allEntries.addAll(resolve(subId, stack).entries)
                }
                stack.remove(id)
                val dex = PokedexDefinition(
                    id = definition.id,
                    type = definition.type,
                    sortOrder = definition.sortOrder,
                    entries = allEntries.toList(),
                )
                resolved[id] = dex
                return dex
            }
            raw.keys.forEach { id -> resolve(id, mutableSetOf()) }
            return PokedexRegistry(resolved.toMap())
        }

        private fun JsonObject.string(name: String): String? =
            get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
    }
}

/**
 * Seen/caught progress of one player. Sets are sorted so serialization is
 * deterministic. The class is not thread-safe; the Paper session owns one
 * instance per online player and mutates it on the main thread only.
 */
class PlayerPokedex(
    seen: Collection<Identifier> = emptySet(),
    caught: Collection<Identifier> = emptySet(),
) {
    private val seenSet: TreeSet<Identifier> = TreeSet(seen)
    private val caughtSet: TreeSet<Identifier> = TreeSet(caught)

    init {
        // Every caught species has necessarily been seen.
        seenSet.addAll(caughtSet)
    }

    fun markSeen(species: Identifier): Boolean = seenSet.add(species)

    /** Marks a species caught; returns true when caught state changed. */
    fun markCaught(species: Identifier): Boolean {
        seenSet.add(species)
        return caughtSet.add(species)
    }

    fun isSeen(species: Identifier): Boolean = seenSet.contains(species)

    fun isCaught(species: Identifier): Boolean = caughtSet.contains(species)

    fun seen(): Set<Identifier> = seenSet.toSet()

    fun caught(): Set<Identifier> = caughtSet.toSet()

    fun seenCount(): Int = seenSet.size

    fun caughtCount(): Int = caughtSet.size

    fun copy(): PlayerPokedex = PlayerPokedex(seenSet, caughtSet)
}

data class PokedexProgress(
    val dex: PokedexDefinition,
    val seen: Int,
    val caught: Int,
) {
    val total: Int get() = dex.size
    val complete: Boolean get() = total > 0 && seen >= total && caught >= total
    val isSeenAll: Boolean get() = total > 0 && seen >= total
    val isCaughtAll: Boolean get() = total > 0 && caught >= total
    val fractionSeen: Float get() = if (total == 0) 1F else seen.toFloat() / total.toFloat()
    val fractionCaught: Float get() = if (total == 0) 1F else caught.toFloat() / total.toFloat()
}

class PokedexService(private val registry: PokedexRegistry) {

    fun markSeen(pokedex: PlayerPokedex, species: Identifier): Boolean =
        pokedex.markSeen(species)

    fun markCaught(pokedex: PlayerPokedex, species: Identifier): Boolean =
        pokedex.markCaught(species)

    fun progress(pokedex: PlayerPokedex, dex: PokedexDefinition): PokedexProgress {
        val seen = dex.entries.count { pokedex.isSeen(it) }
        val caught = dex.entries.count { pokedex.isCaught(it) }
        return PokedexProgress(dex, seen, caught)
    }

    fun progressFor(pokedex: PlayerPokedex, dexName: String): PokedexProgress? =
        registry.get(dexName)?.let { progress(pokedex, it) }

    fun allProgress(pokedex: PlayerPokedex): List<PokedexProgress> =
        registry.all().map { progress(pokedex, it) }

    fun dexesFor(species: Identifier): List<PokedexDefinition> = registry.forSpecies(species)

    fun caughtDexes(pokedex: PlayerPokedex): List<PokedexDefinition> =
        registry.all().filter { dex -> dex.entries.any { pokedex.isCaught(it) } }

    /** Number of distinct species caught, used by critical capture. */
    fun caughtCount(pokedex: PlayerPokedex): Int = pokedex.caughtCount()
}

/** Canonical JSON payload for `player_pokedex` rows. */
object PlayerPokedexJsonCodec {
    fun encode(pokedex: PlayerPokedex): JsonObject = JsonObject().apply {
        add("seen", JsonArray().apply { pokedex.seen().sorted().forEach { add(it.toString()) } })
        add("caught", JsonArray().apply { pokedex.caught().sorted().forEach { add(it.toString()) } })
    }

    fun decode(json: JsonObject): PlayerPokedex {
        val seen = decodeSet(json, "seen")
        val caught = decodeSet(json, "caught")
        return PlayerPokedex(seen, caught)
    }

    private fun decodeSet(json: JsonObject, key: String): Set<Identifier> {
        val element = json.get(key) ?: return emptySet()
        require(element.isJsonArray) { "Field '$key' must be an array" }
        val result = linkedSetOf<Identifier>()
        for (item in element.asJsonArray) {
            require(item.isJsonPrimitive && item.asJsonPrimitive.isString) {
                "Field '$key' entries must be strings"
            }
            val id = Identifier.tryParse(item.asString)
                ?: throw IllegalArgumentException("Invalid species identifier '${item.asString}' in '$key'")
            result += id
        }
        return result
    }
}
