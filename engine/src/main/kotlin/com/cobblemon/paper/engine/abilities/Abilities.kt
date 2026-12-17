/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Ability pool rules preserved from api/abilities/AbilityPool.kt. Battle
 * effects of abilities are executed by the Showdown simulator.
 */
package com.cobblemon.paper.engine.abilities

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.moves.toShowdownId
import com.google.gson.JsonObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

data class AbilityTemplate(val name: String) {
    init {
        require(name.isNotBlank()) { "Ability name must not be blank" }
    }

    val showdownId: String get() = toShowdownId(name).ifEmpty { name.lowercase(Locale.ROOT) }

    companion object {
        fun fromShowdownJson(json: JsonObject): AbilityTemplate? {
            val id = json.get("id")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                ?: return null
            return AbilityTemplate(toShowdownId(id).ifEmpty { id.lowercase(Locale.ROOT) })
        }
    }
}

/**
 * The abilities of a species or form, in the original JSON order. Entries
 * prefixed with `h:` are hidden abilities; hidden abilities are never picked
 * by wild Pokémon by default, matching the original game's encounter rules.
 */
data class AbilityPool(val entries: List<String>) {
    init {
        entries.forEach { require(it.isNotBlank()) { "Ability entries must not be blank" } }
    }

    val all: List<AbilityTemplate>
        get() = entries.map { AbilityTemplate(normalize(it)) }

    val standard: List<AbilityTemplate>
        get() = entries.filterNot { isHiddenEntry(it) }.map { AbilityTemplate(normalize(it)) }

    val hidden: List<AbilityTemplate>
        get() = entries.filter { isHiddenEntry(it) }.map { AbilityTemplate(normalize(it)) }

    val isEmpty: Boolean get() = entries.isEmpty()

    fun getRandom(random: Random, includeHidden: Boolean = false): AbilityTemplate? {
        val candidates = if (includeHidden) entries else entries.filterNot { isHiddenEntry(it) }
        val pool = candidates.ifEmpty { entries }
        if (pool.isEmpty()) return null
        return AbilityTemplate(normalize(pool[random.nextInt(pool.size)]))
    }

    fun contains(name: String): Boolean {
        val id = toShowdownId(name)
        return entries.any { toShowdownId(normalize(it)) == id }
    }

    fun isHidden(name: String): Boolean = entries.any { entry ->
        isHiddenEntry(entry) && toShowdownId(normalize(entry)) == toShowdownId(name)
    }

    companion object {
        val EMPTY = AbilityPool(emptyList())

        fun normalize(entry: String): String = entry.removePrefix("h:").trim()

        /** True when an ability list entry uses the original hidden `h:` prefix. */
        fun isHiddenEntry(entry: String): Boolean = entry.startsWith("h:")
    }
}

object Abilities {
    val DUMMY = AbilityTemplate("dummy")

    private val byName = ConcurrentHashMap<String, AbilityTemplate>()

    fun register(template: AbilityTemplate) {
        byName[template.showdownId] = template
    }

    fun get(name: String): AbilityTemplate? = byName[toShowdownId(name)]

    fun getOrDummy(name: String): AbilityTemplate = get(name) ?: DUMMY

    fun getOrException(name: String): AbilityTemplate =
        get(name) ?: throw IllegalArgumentException("Unable to find ability of name: $name")

    fun all(): List<AbilityTemplate> = byName.values.toList()

    fun count(): Int = byName.size

    fun replaceAll(templates: Collection<AbilityTemplate>) {
        byName.clear()
        templates.forEach(::register)
    }

    fun clear() {
        byName.clear()
    }
}

/** Resolves the ability id used on the Cobblemon side of the port. */
fun abilityIdentifier(template: AbilityTemplate): Identifier =
    Identifier.cobblemon(template.showdownId)
