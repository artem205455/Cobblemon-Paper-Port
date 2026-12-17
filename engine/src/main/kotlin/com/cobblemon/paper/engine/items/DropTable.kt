/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.items

import com.cobblemon.paper.engine.core.Identifier
import com.google.gson.JsonObject
import kotlin.random.Random

/**
 * One entry of a species/form drop table as defined by the original JSON
 * ("item", "percentage" or "quantityRange"). A missing percentage means the
 * entry always drops; a missing quantity range means one item.
 */
data class DropEntry(
    val item: Identifier,
    val percentage: Float = 100F,
    val quantityRange: IntRange = 1..1,
) {
    init {
        require(percentage in 0F..100F) { "Drop percentage must be in 0..100, got $percentage" }
        require(quantityRange.first >= 0) { "Drop quantity must not be negative" }
        require(quantityRange.last >= quantityRange.first) {
            "Drop quantity range ${quantityRange.first}..${quantityRange.last} is reversed"
        }
    }

    /** Rolls this entry, returning the dropped quantity (zero when it does not drop). */
    fun roll(random: Random = Random.Default): Int {
        if (percentage <= 0F) return 0
        if (percentage < 100F && random.nextFloat() * 100F >= percentage) return 0
        if (quantityRange.first == quantityRange.last) return quantityRange.first
        return random.nextInt(quantityRange.first, quantityRange.last + 1)
    }
}

/**
 * Drop table attached to a species or form. [amount] is the original maximum
 * number of drops, preserved for parity and reporting; every entry is rolled
 * independently, as Cobblemon does for the JSON-defined tables.
 */
data class DropTable(
    val amount: Int = 0,
    val entries: List<DropEntry> = emptyList(),
) {
    init {
        require(amount >= 0) { "Drop amount must not be negative, got $amount" }
    }

    fun isEmpty(): Boolean = entries.isEmpty()

    fun roll(random: Random = Random.Default): List<DropEntry> =
        entries.filter { entry -> entry.roll(random) > 0 }

    /** Returns the dropped quantities grouped by item identifier. */
    fun rollQuantities(random: Random = Random.Default): Map<Identifier, Int> {
        val result = linkedMapOf<Identifier, Int>()
        for (entry in entries) {
            val quantity = entry.roll(random)
            if (quantity > 0) {
                result[entry.item] = (result[entry.item] ?: 0) + quantity
            }
        }
        return result
    }

    companion object {
        val EMPTY = DropTable()

        fun fromJson(json: JsonObject?): DropTable {
            if (json == null) return EMPTY
            val amount = json.get("amount")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt ?: 0
            val entriesJson = json.get("entries")?.takeIf { it.isJsonArray }?.asJsonArray
            val entries = entriesJson?.mapNotNull { element ->
                if (!element.isJsonObject) return@mapNotNull null
                val entry = element.asJsonObject
                val itemName = entry.get("item")?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapNotNull null
                val item = Identifier.tryParse(itemName) ?: return@mapNotNull null
                val percentage = entry.get("percentage")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asFloat ?: 100F
                val quantityRange = parseIntRange(entry.get("quantityRange")?.takeIf { it.isJsonPrimitive }?.asString)
                    ?: IntRange(1, 1)
                runCatching { DropEntry(item, percentage, quantityRange) }.getOrNull()
            } ?: emptyList()
            return DropTable(amount, entries)
        }

        private fun parseIntRange(value: String?): IntRange? {
            if (value.isNullOrBlank()) return null
            val trimmed = value.trim()
            val separator = trimmed.indexOf('-')
            if (separator <= 0) {
                val single = trimmed.toIntOrNull() ?: return null
                return single..single
            }
            val first = trimmed.substring(0, separator).trim().toIntOrNull() ?: return null
            val last = trimmed.substring(separator + 1).trim().toIntOrNull() ?: return null
            return if (last >= first) first..last else first..first
        }
    }
}
