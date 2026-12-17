/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.pokedex

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.pokemon.Pokemon
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class PokedexDefinition(
    val id: Identifier,
    val type: String,
    val sortOrder: Int,
    val entries: List<Identifier>,
)

data class DexForm(val displayForm: String, val unlockForms: List<String>)

data class DexVariation(val displayForm: String, val unlockForms: List<String>)

data class DexEntry(
    val id: Identifier,
    val speciesId: Identifier,
    val displayAspects: Set<String>,
    val conditionAspects: Set<String>,
    val forms: List<DexForm>,
    val variations: List<DexVariation>,
) {
    val displayForms: List<String>
        get() = forms.map { it.displayForm }.ifEmpty { listOf("Normal") }

    /**
     * The main display form ("Normal") counts every caught form of the
     * species, including regional forms whose species form name is not listed
     * as an unlock form. Other display forms unlock only when one of their
     * unlockForms was caught.
     */
    fun isUnlocked(progress: PokedexProgress, displayIndex: Int, caught: Boolean): Boolean {
        val records = progress.records().filter { record ->
            record.key.species == speciesId && (if (caught) record.caught else record.seen)
        }
        if (records.isEmpty()) return false
        if (displayIndex <= 0) return true
        val unlockForms = forms.getOrNull(displayIndex)?.unlockForms.orEmpty()
        if (unlockForms.isEmpty()) return records.any { it.key.form.equals("Normal", true) }
        return records.any { record ->
            unlockForms.any { unlock -> unlock.equals(record.key.form, true) }
        }
    }
}

/** A species, form and aspect triple stored in the player's Pokédex. */
data class PokedexKey(
    val species: Identifier,
    val form: String = "Normal",
    val aspects: Set<String> = emptySet(),
) {
    fun encode(): String = "$species|$form|${aspects.sorted().joinToString(",")}"

    companion object {
        fun of(pokemon: Pokemon): PokedexKey =
            PokedexKey(pokemon.species.id, pokemon.form.name, pokemon.form.aspects)

        fun decode(text: String): PokedexKey? {
            val parts = text.split('|')
            if (parts.size != 3) return null
            val species = Identifier.tryParse(parts[0]) ?: return null
            val form = parts[1].ifBlank { "Normal" }
            val aspects = parts[2].split(',').filter { it.isNotBlank() }.map { it.trim() }.toSet()
            return PokedexKey(species, form, aspects)
        }
    }
}

/**
 * Per-player Pokédex progress. Seen and caught are monotonic: a caught entry
 * is always also seen, and entries are never removed by normal gameplay.
 */
class PokedexProgress(val owner: UUID) {
    data class Record(val key: PokedexKey, val seen: Boolean, val caught: Boolean)

    private val records = ConcurrentHashMap<PokedexKey, BooleanArray>()

    fun recordSeen(pokemon: Pokemon): Boolean = record(PokedexKey.of(pokemon), caught = false)

    fun recordCaught(pokemon: Pokemon): Boolean = record(PokedexKey.of(pokemon), caught = true)

    fun record(key: PokedexKey, caught: Boolean): Boolean {
        while (true) {
            val existing = records[key]
            if (existing == null) {
                if (records.putIfAbsent(key, booleanArrayOf(true, caught)) == null) {
                    return true
                }
            } else {
                synchronized(existing) {
                    if (existing[0] && (!caught || existing[1])) return false
                    existing[0] = true
                    if (caught) existing[1] = true
                    return true
                }
            }
        }
    }

    fun isSeen(key: PokedexKey): Boolean = records[key]?.let { synchronized(it) { it[0] } } ?: false

    fun isCaught(key: PokedexKey): Boolean = records[key]?.let { synchronized(it) { it[1] } } ?: false

    fun records(): List<Record> = records.entries.map { (key, flags) ->
        synchronized(flags) { Record(key, flags[0], flags[1]) }
    }.sortedWith(compareBy({ it.key.species }, { it.key.form }))

    fun seenCount(): Int = records.values.count { synchronized(it) { it[0] } }

    fun caughtCount(): Int = records.values.count { synchronized(it) { it[1] } }

    /** Merges persisted records without ever clearing a seen or caught flag. */
    fun merge(loaded: List<Record>): Boolean {
        var changed = false
        for (record in loaded) {
            val merged = record.copy(seen = record.seen || record.caught)
            if (record(merged.key, merged.caught)) changed = true
        }
        return changed
    }
}
