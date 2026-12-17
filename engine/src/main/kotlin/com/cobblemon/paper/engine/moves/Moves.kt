/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.moves

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Registry of the moves loaded from the Showdown simulator data. Species
 * learnsets reference moves by their Showdown ids.
 */
object Moves {
    private val byName = ConcurrentHashMap<String, MoveTemplate>()
    private val byNum = ConcurrentHashMap<Int, MoveTemplate>()

    fun register(template: MoveTemplate) {
        val key = toShowdownId(template.name).ifEmpty { template.name.lowercase(Locale.ROOT) }
        byName[key] = template
        if (template.num >= 0) {
            byNum[template.num] = template
        }
    }

    fun getByName(name: String): MoveTemplate? =
        byName[toShowdownId(name).ifEmpty { name.lowercase(Locale.ROOT) }]

    fun getByNumericalId(id: Int): MoveTemplate? = byNum[id]

    fun getByNameOrDummy(name: String): MoveTemplate =
        getByName(name) ?: MoveTemplate.dummy(name)

    fun names(): Collection<String> = byName.keys.toSet()

    fun all(): List<MoveTemplate> = byName.values.toList()

    fun count(): Int = byName.size

    fun exceptional(): MoveTemplate? = getByName("tackle") ?: byName.values.firstOrNull()

    fun replaceAll(templates: Collection<MoveTemplate>) {
        byName.clear()
        byNum.clear()
        templates.forEach(::register)
    }

    fun clear() {
        byName.clear()
        byNum.clear()
    }
}
