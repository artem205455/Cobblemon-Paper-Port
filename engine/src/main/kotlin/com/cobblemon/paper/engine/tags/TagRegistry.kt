/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Loads the original Cobblemon block, item and biome tags. Minecraft's own
 * tags (for example #minecraft:is_jungle) are resolved through the caller's
 * external resolver because Paper exposes them through its Tag registry.
 */
package com.cobblemon.paper.engine.tags

import com.cobblemon.paper.engine.core.Identifier
import com.google.gson.JsonParser
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class TagRegistry private constructor(
    private val tags: Map<String, Map<Identifier, List<String>>>,
) {
    val size: Int get() = tags.values.sumOf { it.size }

    fun tags(type: String): Map<Identifier, List<String>> = tags[type].orEmpty()

    /**
     * Checks whether [id] is in [tag] (`#cobblemon:is_jungle` or
     * `cobblemon:is_jungle`). References to other namespaces are delegated to
     * [external] as `(type, "namespace:tag") -> Boolean`.
     */
    fun matches(
        type: String,
        tag: String,
        id: Identifier,
        external: (String, String, Identifier) -> Boolean = { _, _, _ -> false },
    ): Boolean {
        val normalized = tag.removePrefix("#")
        val tagId = Identifier.tryParse(normalized) ?: return false
        return matchesTag(type, tagId, id, external, mutableSetOf())
    }

    private fun matchesTag(
        type: String,
        tagId: Identifier,
        id: Identifier,
        external: (String, String, Identifier) -> Boolean,
        visited: MutableSet<Identifier>,
    ): Boolean {
        if (!visited.add(tagId)) return false
        val values = tags[type]?.get(tagId) ?: return false
        return values.any { value ->
            if (value.startsWith("#")) {
                val reference = Identifier.tryParse(value.substring(1)) ?: return@any false
                if (reference.namespace == Identifier.COBBLEMON_NAMESPACE) {
                    matchesTag(type, reference, id, external, visited)
                } else {
                    external(type, reference.toString(), id)
                }
            } else {
                Identifier.tryParse(value) == id
            }
        }
    }

    companion object {
        private const val INDEX_PATH = "META-INF/cobblemon/paper/tag-files.txt"
        private const val RESOURCE_ROOT = "data/cobblemon/tags/"

        fun loadFromClasspath(): TagRegistry {
            val loader = TagRegistry::class.java.classLoader
            val index = loader.getResourceAsStream(INDEX_PATH)
                ?: error("Missing generated tag index $INDEX_PATH. Run the Gradle build first.")
            val paths = index.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.filter { it.isNotBlank() }.toList()
            }
            val map = ConcurrentHashMap<String, MutableMap<Identifier, List<String>>>()
            for (path in paths) {
                val resource = loader.getResourceAsStream(RESOURCE_ROOT + path)
                    ?: error("Missing tag resource $RESOURCE_ROOT$path")
                val (type, name) = tagTypeAndName(path)
                val tagId = Identifier.cobblemon(name)
                val values = resource.bufferedReader(Charsets.UTF_8).use { reader ->
                    val json = JsonParser.parseReader(reader).asJsonObject
                    parseValues(json)
                }
                map.getOrPut(type) { ConcurrentHashMap() }[tagId] = values
            }
            return TagRegistry(map.mapValues { it.value.toMap() })
        }

        /** Builds a registry from already parsed tag values (used by tests). */
        fun of(tags: Map<String, Map<Identifier, List<String>>>): TagRegistry =
            TagRegistry(tags)

        fun tagTypeAndName(relativePath: String): Pair<String, String> {
            val withoutExtension = relativePath.removeSuffix(".json")
            return when {
                withoutExtension.startsWith("worldgen/biome/") ->
                    "biome" to withoutExtension.removePrefix("worldgen/biome/")
                withoutExtension.startsWith("block/") ->
                    "block" to withoutExtension.removePrefix("block/")
                withoutExtension.startsWith("item/") ->
                    "item" to withoutExtension.removePrefix("item/")
                withoutExtension.startsWith("entity_type/") ->
                    "entity_type" to withoutExtension.removePrefix("entity_type/")
                else -> {
                    val type = withoutExtension.substringBefore('/').lowercase(Locale.ROOT)
                    type to withoutExtension.substringAfter('/')
                }
            }
        }

        private fun parseValues(json: com.google.gson.JsonObject): List<String> {
            val array = json.get("values")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
            return array.mapNotNull { element ->
                when {
                    element.isJsonPrimitive && element.asJsonPrimitive.isString -> element.asString
                    element.isJsonObject -> element.asJsonObject.get("id")
                        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                    else -> null
                }
            }
        }
    }
}
