/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.data

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.pokemon.Species
import com.google.gson.JsonParser
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class SpeciesRegistry private constructor(
    private val speciesById: Map<Identifier, Species>,
) {
    private val byShowdownName: Map<String, Species> = speciesById.values.associateBy {
        it.id.path.lowercase(Locale.ROOT)
    }

    val size: Int get() = speciesById.size

    fun get(id: Identifier): Species? = speciesById[id]

    fun get(id: String): Species? =
        Identifier.tryParse(id)?.let { speciesById[it] }
            ?: byShowdownName[id.substringAfter(':').lowercase(Locale.ROOT)]

    fun getByShowdownName(name: String): Species? =
        byShowdownName[name.lowercase(Locale.ROOT)]

    fun require(id: Identifier): Species =
        get(id) ?: error("Unknown species $id")

    fun require(id: String): Species =
        get(id) ?: error("Unknown species $id")

    fun all(): Collection<Species> = speciesById.values

    companion object {
        private const val INDEX_PATH = "META-INF/cobblemon/paper/species-files.txt"
        private const val RESOURCE_ROOT = "data/cobblemon/species/"

        fun loadFromClasspath(): SpeciesRegistry {
            val loader = SpeciesRegistry::class.java.classLoader
            val index = loader.getResourceAsStream(INDEX_PATH)
                ?: error("Missing generated species index $INDEX_PATH. Run the Gradle build first.")
            val paths = index.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.filter { it.isNotBlank() }.toList()
            }
            val map = ConcurrentHashMap<Identifier, Species>()

            paths.forEach { path ->
                val resource = loader.getResourceAsStream(RESOURCE_ROOT + path)
                    ?: error("Missing species resource $RESOURCE_ROOT$path")
                resource.bufferedReader(Charsets.UTF_8).use { reader ->
                    val json = JsonParser.parseReader(reader).asJsonObject
                    val fileName = path.substringAfterLast('/').removeSuffix(".json")
                    val id = Identifier.cobblemon(fileName)
                    val species = SpeciesJsonParser.parse(id, json)
                    val previous = map.putIfAbsent(id, species)
                    require(previous == null) { "Duplicate species $id from $path" }
                }
            }
            return SpeciesRegistry(map.toMap())
        }
    }
}
