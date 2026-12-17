/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.loot

import com.cobblemon.paper.engine.core.Identifier
import kotlin.random.Random

data class DropEntry(
    val item: Identifier,
    val percentage: Double = 100.0,
    val quantity: IntRange = 1..1,
) {
    init {
        require(percentage in 0.0..100.0) {
            "Drop entry $item has percentage $percentage outside 0..100"
        }
        require(quantity.first >= 1 && quantity.last >= quantity.first) {
            "Drop entry $item has invalid quantity $quantity"
        }
    }
}

/** The original species/form `drops` table. */
data class DropTable(
    val amount: Int = 0,
    val entries: List<DropEntry> = emptyList(),
) {
    init {
        require(amount >= 0) { "Drop table amount must not be negative, got $amount" }
    }

    /**
     * Rolls the drop table: each of [amount] rolls tests every entry against
     * its percentage and picks a quantity from its range. The original data
     * uses small percentages, so a fail yields no item.
     */
    fun roll(random: Random = Random.Default): List<Pair<Identifier, Int>> {
        if (amount <= 0 || entries.isEmpty()) return emptyList()
        val drops = mutableListOf<Pair<Identifier, Int>>()
        repeat(amount) {
            for (entry in entries) {
                if (entry.percentage >= 100.0 || random.nextDouble() * 100.0 < entry.percentage) {
                    val quantity = if (entry.quantity.first == entry.quantity.last) {
                        entry.quantity.first
                    } else {
                        random.nextInt(entry.quantity.first, entry.quantity.last + 1)
                    }
                    drops.add(entry.item to quantity)
                }
            }
        }
        return drops
    }

    companion object {
        val EMPTY = DropTable()
    }
}
