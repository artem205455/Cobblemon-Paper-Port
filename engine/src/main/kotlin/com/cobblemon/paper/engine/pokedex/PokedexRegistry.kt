/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.pokedex

import com.cobblemon.paper.engine.core.Identifier
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.concurrent.ConcurrentHashMap

/** The original dex definitions (`dexes`) and dex entries (`dex_entries`). */
class PokedexRegistry private constructor(
    private val dexes: Map<Identifier, PokedexDefinition>,
    private val entriesBySpecies: Map<Identifier, List<DexEntry>>,
) {
    val dexCount: Int get() = dexes.size
    val entryCount: Int get() = entriesBySpecies.values.sumOf { it.size }

    val allDexes: List<PokedexDefinition>
        get() = dexes.values.sortedWith(compareBy({ it.sortOrder }, { it.id.toString() }))

    fun getDex(id: Identifier): PokedexDefinition? = dexes[id]

    fun getDex(id: String): PokedexDefinition? =
        Identifier.tryParse(id)?.let { dexes[it] }

    fun entriesFor(species: Identifier): List<DexEntry> = entriesBySpecies[species].orEmpty()

    fun entryFor(species: Identifier): DexEntry? =
        entriesBySpecies[species]?.let { entries ->
            entries.firstOrNull { it.id == species } ?: entries.firstOrNull()
        }

    fun allEntries(): List<DexEntry> = entriesBySpecies.values.flatten()

    companion object {
        private const val DEX_INDEX = "META-INF/cobblemon/paper/dex-files.txt"
        private const val DEX_ROOT = "data/cobblemon/dexes/"
        private const val ENTRY_INDEX = "META-INF/cobblemon/paper/dex-entry-files.txt"
        private const val ENTRY_ROOT = "data/cobblemon/dex_entries/"

        private data class RawDex(
            val id: Identifier,
            val type: String,
            val sortOrder: Int,
            val entries: List<Identifier>,
            val subDexIds: List<Identifier>,
        )

        fun loadFromClasspath(): PokedexRegistry {
            val loader = PokedexRegistry::class.java.classLoader
            val raw = linkedMapOf<Identifier, RawDex>()
            for (path in readIndex(loader, DEX_INDEX)) {
                val resource = loader.getResourceAsStream(DEX_ROOT + path)
                    ?: error("Missing dex resource $DEX_ROOT$path")
                val json = resource.bufferedReader(Charsets.UTF_8).use { reader ->
                    JsonParser.parseReader(reader).asJsonObject
                }
                val idText = json.string("id") ?: continue
                val id = Identifier.tryParse(idText) ?: continue
                val entries = json.get("entries")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull {
                    if (it.isJsonPrimitive && it.asJsonPrimitive.isString) Identifier.tryParse(it.asString) else null
                } ?: emptyList()
                val subDexIds = json.stringArray("subDexIds").mapNotNull { Identifier.tryParse(it) }
                raw[id] = RawDex(
                    id = id,
                    type = json.string("type") ?: "cobblemon:simple_pokedex_def",
                    sortOrder = json.int("sortOrder") ?: 0,
                    entries = entries,
                    subDexIds = subDexIds,
                )
            }

            val resolved = linkedMapOf<Identifier, PokedexDefinition>()
            fun resolve(id: Identifier, stack: MutableSet<Identifier>): PokedexDefinition {
                resolved[id]?.let { return it }
                val dex = raw[id] ?: error("Unknown sub-dex $id")
                require(stack.add(id)) { "Cyclic dex reference involving $id" }
                val entries = linkedSetOf<Identifier>()
                entries.addAll(dex.entries)
                for (subId in dex.subDexIds) {
                    entries.addAll(resolve(subId, stack).entries)
                }
                stack.remove(id)
                val definition = PokedexDefinition(
                    id = dex.id,
                    type = dex.type,
                    sortOrder = dex.sortOrder,
                    entries = entries.toList(),
                )
                resolved[id] = definition
                return definition
            }
            raw.keys.forEach { id -> resolve(id, mutableSetOf()) }

            val entryMap = ConcurrentHashMap<Identifier, MutableList<DexEntry>>()
            for (path in readIndex(loader, ENTRY_INDEX)) {
                val resource = loader.getResourceAsStream(ENTRY_ROOT + path)
                    ?: error("Missing dex entry resource $ENTRY_ROOT$path")
                val parsed = resource.bufferedReader(Charsets.UTF_8).use { reader ->
                    parseEntry(JsonParser.parseReader(reader).asJsonObject)
                } ?: error("Malformed dex entry $path")
                entryMap.getOrPut(parsed.speciesId) { mutableListOf() }.add(parsed)
            }
            return PokedexRegistry(resolved.toMap(), entryMap.mapValues { it.value.toList() })
        }

        fun of(dexes: Collection<PokedexDefinition>, entries: Collection<DexEntry>): PokedexRegistry =
            PokedexRegistry(
                dexes.associateBy { it.id },
                entries.groupBy { it.speciesId },
            )

        private fun readIndex(loader: ClassLoader, path: String): List<String> {
            val stream = loader.getResourceAsStream(path)
                ?: error("Missing generated index $path. Run the Gradle build first.")
            return stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.filter { it.isNotBlank() }.toList()
            }
        }

        fun parseDex(json: JsonObject): PokedexDefinition? {
            val id = Identifier.tryParse(json.string("id") ?: return null) ?: return null
            val type = json.string("type") ?: "cobblemon:simple_pokedex_def"
            val sortOrder = json.int("sortOrder") ?: 0
            val entries = json.get("entries")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull {
                if (it.isJsonPrimitive && it.asJsonPrimitive.isString) Identifier.tryParse(it.asString) else null
            } ?: emptyList()
            return PokedexDefinition(id, type, sortOrder, entries)
        }

        fun parseEntry(json: JsonObject): DexEntry? {
            val id = Identifier.tryParse(json.string("id") ?: return null) ?: return null
            val speciesId = Identifier.tryParse(json.string("speciesId") ?: id.toString()) ?: return null
            val displayAspects = json.stringArray("displayAspects").toSet()
            val conditionAspects = json.stringArray("conditionAspects").toSet()
            val forms = json.get("forms")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { element ->
                if (!element.isJsonObject) return@mapNotNull null
                val form = element.asJsonObject
                val displayForm = form.string("displayForm") ?: return@mapNotNull null
                val unlockForms = form.stringArray("unlockForms").ifEmpty { listOf(displayForm) }
                DexForm(displayForm, unlockForms)
            }?.toMutableList() ?: mutableListOf()
            if (forms.isEmpty()) {
                forms.add(DexForm("Normal", listOf("Normal")))
            }
            val variations = json.get("variations")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { element ->
                if (!element.isJsonObject) return@mapNotNull null
                val variation = element.asJsonObject
                val displayForm = variation.string("displayForm") ?: return@mapNotNull null
                val unlockForms = variation.stringArray("unlockForms").ifEmpty {
                    variation.stringArray("aspects")
                }
                DexVariation(displayForm, unlockForms)
            } ?: emptyList()
            return DexEntry(id, speciesId, displayAspects, conditionAspects, forms, variations)
        }

        private fun JsonObject.string(key: String): String? =
            get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

        private fun JsonObject.int(key: String): Int? =
            get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt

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
