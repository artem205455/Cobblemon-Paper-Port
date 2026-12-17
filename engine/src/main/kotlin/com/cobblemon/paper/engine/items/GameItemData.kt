/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Registries for original Cobblemon item data: Technical Machines, berries
 * and fossils. The JSON files are provided by the Gradle data copy step.
 */
package com.cobblemon.paper.engine.items

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.moves.toShowdownId
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.Locale

data class TmRecipeIngredient(val item: Identifier, val count: Int)

data class TechnicalMachine(
    val id: Identifier,
    val moveName: Identifier,
    val type: Identifier,
    val obtainMethods: List<String>,
    val recipe: List<TmRecipeIngredient>,
) {
    /** Payload used for Showdown item/learnset lookups. */
    val movePath: String get() = toShowdownId(moveName.path)

    /** True when the original TM has the `cobblemon:default` obtain method. */
    val passivelyObtained: Boolean get() = obtainMethods.any { it.substringAfter(':') == "default" }
}

class TmRegistry(private val byId: Map<Identifier, TechnicalMachine>) {
    private val byPath = byId.values.associateBy { it.id.path.lowercase(Locale.ROOT) }
    private val byMove = byId.values.associateBy { it.movePath }

    val size: Int get() = byId.size

    fun get(id: Identifier): TechnicalMachine? = byId[id]

    fun get(id: String): TechnicalMachine? {
        val normalized = toShowdownId(id)
        return byMove[normalized] ?: byPath[normalized] ?: byId.entries.firstOrNull {
            it.key.path.equals(id.substringAfter(':'), ignoreCase = true)
        }?.value
    }

    fun forMove(move: String): TechnicalMachine? = byMove[toShowdownId(move)]

    /** True when the item is used as a crafting ingredient by any original TM recipe. */
    fun isRecipeIngredient(itemId: String): Boolean {
        val normalized = toShowdownId(itemId)
        if (normalized.isEmpty()) return false
        return byId.values.any { tm ->
            tm.recipe.any { entry ->
                val recipeItem = entry.item.toString()
                toShowdownId(recipeItem) == normalized ||
                    toShowdownId(recipeItem.substringAfter(':')) == normalized
            }
        }
    }

    fun all(): Collection<TechnicalMachine> = byId.values

    companion object {
        private const val INDEX_PATH = "META-INF/cobblemon/paper/tm-files.txt"
        private const val RESOURCE_ROOT = "data/cobblemon/tms/"

        fun loadFromClasspath(): TmRegistry {
            val loader = TmRegistry::class.java.classLoader
            val index = loader.getResourceAsStream(INDEX_PATH)
                ?: error("Missing generated TM index $INDEX_PATH. Run the Gradle build first.")
            val paths = index.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.filter { it.isNotBlank() }.toList()
            }
            val map = linkedMapOf<Identifier, TechnicalMachine>()
            paths.forEach { path ->
                val resource = loader.getResourceAsStream(RESOURCE_ROOT + path)
                    ?: error("Missing TM resource $RESOURCE_ROOT$path")
                resource.bufferedReader(Charsets.UTF_8).use { reader ->
                    val json = JsonParser.parseReader(reader).asJsonObject
                    val fileName = path.substringAfterLast('/').removeSuffix(".json")
                    val id = Identifier.cobblemon(fileName)
                    val moveRaw = json.string("moveName") ?: error("TM $id is missing moveName")
                    val moveName = Identifier.tryParse(toShowdownId(moveRaw))
                        ?: error("TM $id has invalid moveName $moveRaw")
                    val typeRaw = json.string("type") ?: error("TM $id is missing type")
                    val type = Identifier.parse(typeRaw, Identifier.COBBLEMON_NAMESPACE)
                    val obtainMethods = json.objects("obtainMethods")?.mapNotNull { it.string("variant") } ?: emptyList()
                    val recipe = json.objects("recipe")?.mapNotNull { entry ->
                        val item = entry.string("item")?.let { Identifier.tryParse(it) } ?: return@mapNotNull null
                        val count = entry.int("count") ?: 1
                        TmRecipeIngredient(item, count)
                    } ?: emptyList()
                    map[id] = TechnicalMachine(id, moveName, type, obtainMethods, recipe)
                }
            }
            return TmRegistry(map)
        }
    }
}

data class BerryDefinition(
    val id: Identifier,
    val flavours: Map<String, Int>,
) {
    val name: String get() = id.path

    fun flavour(name: String): Int = flavours[name.uppercase(Locale.ROOT)] ?: 0
}

class BerryRegistry(private val byId: Map<Identifier, BerryDefinition>) {
    private val byPath = byId.values.associateBy { it.id.path.lowercase(Locale.ROOT) }
    private val byShowdown = byId.values.associateBy { toShowdownId(it.id.path) }

    val size: Int get() = byId.size

    fun get(id: Identifier): BerryDefinition? = byId[id]

    fun get(id: String): BerryDefinition? {
        val trimmed = id.trim()
        Identifier.tryParse(trimmed)?.let { byId[it] }?.let { return it }
        val raw = trimmed.substringAfter(':').lowercase(Locale.ROOT).replace('-', '_').replace(' ', '_')
        val withSuffix = if (raw.endsWith("_berry")) raw else "${raw}_berry"
        byPath[withSuffix]?.let { return it }
        return byShowdown[toShowdownId(trimmed)]
    }

    fun all(): Collection<BerryDefinition> = byId.values

    companion object {
        private const val INDEX_PATH = "META-INF/cobblemon/paper/berry-files.txt"
        private const val RESOURCE_ROOT = "data/cobblemon/berries/"

        fun loadFromClasspath(): BerryRegistry {
            val loader = BerryRegistry::class.java.classLoader
            val index = loader.getResourceAsStream(INDEX_PATH)
                ?: error("Missing generated berry index $INDEX_PATH. Run the Gradle build first.")
            val paths = index.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.filter { it.isNotBlank() }.toList()
            }
            val map = linkedMapOf<Identifier, BerryDefinition>()
            paths.forEach { path ->
                val resource = loader.getResourceAsStream(RESOURCE_ROOT + path)
                    ?: error("Missing berry resource $RESOURCE_ROOT$path")
                resource.bufferedReader(Charsets.UTF_8).use { reader ->
                    val json = JsonParser.parseReader(reader).asJsonObject
                    val fileName = path.substringAfterLast('/').removeSuffix(".json")
                    val id = Identifier.cobblemon(fileName)
                    val flavours = linkedMapOf<String, Int>()
                    json.get("flavours")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.forEach { (key, value) ->
                        if (value.isJsonPrimitive && value.asJsonPrimitive.isNumber) {
                            flavours[key.uppercase(Locale.ROOT)] = value.asInt
                        }
                    }
                    map[id] = BerryDefinition(id, flavours)
                }
            }
            return BerryRegistry(map)
        }
    }
}

data class PokeRod(
    val id: Identifier,
    val pokeBallId: Identifier,
    val lineColor: String,
)

class PokeRodRegistry(private val byId: Map<Identifier, PokeRod>) {
    private val byPath = byId.values.associateBy { it.id.path.lowercase(Locale.ROOT) }
    private val byShowdown = byId.values.associateBy { toShowdownId(it.id.path) }

    val size: Int get() = byId.size

    fun get(id: Identifier): PokeRod? = byId[id]

    fun get(id: String): PokeRod? {
        Identifier.tryParse(id)?.let { byId[it] }?.let { return it }
        val normalized = toShowdownId(id)
        return byShowdown[normalized] ?: byPath[normalized]
    }

    fun all(): Collection<PokeRod> = byId.values

    companion object {
        private const val INDEX_PATH = "META-INF/cobblemon/paper/poke-rod-files.txt"
        private const val RESOURCE_ROOT = "data/cobblemon/pokerods/"

        fun loadFromClasspath(): PokeRodRegistry {
            val loader = PokeRodRegistry::class.java.classLoader
            val index = loader.getResourceAsStream(INDEX_PATH)
                ?: error("Missing generated Poké Rod index $INDEX_PATH. Run the Gradle build first.")
            val paths = index.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.filter { it.isNotBlank() }.toList()
            }
            val map = linkedMapOf<Identifier, PokeRod>()
            paths.forEach { path ->
                val resource = loader.getResourceAsStream(RESOURCE_ROOT + path)
                    ?: error("Missing Poké Rod resource $RESOURCE_ROOT$path")
                resource.bufferedReader(Charsets.UTF_8).use { reader ->
                    val json = JsonParser.parseReader(reader).asJsonObject
                    val fileName = path.substringAfterLast('/').removeSuffix(".json")
                    val id = Identifier.cobblemon(fileName)
                    val ball = json.string("pokeBallId")?.let { Identifier.parse(it, Identifier.COBBLEMON_NAMESPACE) }
                        ?: Identifier.cobblemon("poke_ball")
                    val color = json.string("lineColor") ?: "#000000"
                    map[id] = PokeRod(id, ball, color)
                }
            }
            return PokeRodRegistry(map)
        }
    }
}

data class FossilDefinition(
    val id: Identifier,
    val result: Identifier,
    val fossils: List<Identifier>,
) {
    fun matches(ingredients: Collection<String>): Boolean {
        if (fossils.isEmpty() || fossils.size != ingredients.size) return false
        val normalized = ingredients.map { toShowdownId(it) }.toSet()
        return fossils.all { toShowdownId(it.path) in normalized }
    }

    fun isIngredient(itemId: String): Boolean {
        val normalized = toShowdownId(itemId)
        return fossils.any { toShowdownId(it.path) == normalized }
    }
}

class FossilRegistry(private val byId: Map<Identifier, FossilDefinition>) {
    private val byPath = byId.values.associateBy { it.id.path.lowercase(Locale.ROOT) }
    private val byItem = buildMap<String, MutableList<FossilDefinition>> {
        byId.values.forEach { fossil ->
            fossil.fossils.forEach { item ->
                getOrPut(toShowdownId(item.path)) { mutableListOf() }.add(fossil)
            }
        }
    }

    val size: Int get() = byId.size

    fun get(id: Identifier): FossilDefinition? = byId[id]

    fun get(id: String): FossilDefinition? {
        Identifier.tryParse(id)?.let { byId[it] }?.let { return it }
        return byPath[id.substringAfter(':').lowercase(Locale.ROOT)]
    }

    fun forItem(itemId: String): List<FossilDefinition> = byItem[toShowdownId(itemId)] ?: emptyList()

    fun revive(itemIds: Collection<String>): FossilDefinition? =
        byId.values.firstOrNull { it.matches(itemIds) }

    fun all(): Collection<FossilDefinition> = byId.values

    companion object {
        private const val INDEX_PATH = "META-INF/cobblemon/paper/fossil-files.txt"
        private const val RESOURCE_ROOT = "data/cobblemon/fossils/"

        fun loadFromClasspath(): FossilRegistry {
            val loader = FossilRegistry::class.java.classLoader
            val index = loader.getResourceAsStream(INDEX_PATH)
                ?: error("Missing generated fossil index $INDEX_PATH. Run the Gradle build first.")
            val paths = index.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.filter { it.isNotBlank() }.toList()
            }
            val map = linkedMapOf<Identifier, FossilDefinition>()
            paths.forEach { path ->
                val resource = loader.getResourceAsStream(RESOURCE_ROOT + path)
                    ?: error("Missing fossil resource $RESOURCE_ROOT$path")
                resource.bufferedReader(Charsets.UTF_8).use { reader ->
                    val json = JsonParser.parseReader(reader).asJsonObject
                    val fileName = path.substringAfterLast('/').removeSuffix(".json")
                    val id = Identifier.cobblemon(fileName)
                    val resultRaw = json.string("result") ?: error("Fossil $id is missing result")
                    val result = Identifier.parse(resultRaw, Identifier.COBBLEMON_NAMESPACE)
                    val fossils = json.stringArray("fossils").mapNotNull { Identifier.tryParse(it) }
                    map[id] = FossilDefinition(id, result, fossils)
                }
            }
            return FossilRegistry(map)
        }
    }
}

private fun JsonObject.string(name: String): String? =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

private fun JsonObject.int(name: String): Int? =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt

private fun JsonObject.objects(name: String): List<JsonObject>? =
    get(name)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull {
        it.takeIf { element -> element.isJsonObject }?.asJsonObject
    }

private fun JsonObject.stringArray(name: String): List<String> =
    get(name)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull {
        it.takeIf { element -> element.isJsonPrimitive && element.asJsonPrimitive.isString }?.asString
    } ?: emptyList()
