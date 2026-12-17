/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Held item registry backed by Showdown's item data. Battle effects of held
 * items are executed by Showdown; the out-of-battle effects used by the port
 * (Everstone and friendship boosting items) live in HeldItemEffects.
 */
package com.cobblemon.paper.engine.item

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.moves.toShowdownId
import com.cobblemon.paper.engine.stats.Stat
import com.cobblemon.paper.engine.stats.Stats
import com.google.gson.JsonObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class HeldItemTemplate(
    val id: Identifier,
    val name: String,
    val num: Int,
) {
    val showdownId: String get() = toShowdownId(id.path)

    companion object {
        fun fromShowdownJson(json: JsonObject): HeldItemTemplate? {
            val rawId = json.get("id")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                ?: return null
            val showdownId = toShowdownId(rawId)
            if (showdownId.isBlank()) return null
            val name = json.get("name")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                ?: rawId
            val num = json.get("num")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt ?: 0
            return HeldItemTemplate(Identifier.cobblemon(showdownId), name, num)
        }
    }
}

object HeldItems {
    private val byShowdownId = ConcurrentHashMap<String, HeldItemTemplate>()

    fun register(template: HeldItemTemplate) {
        byShowdownId[template.showdownId] = template
    }

    fun get(id: String): HeldItemTemplate? =
        byShowdownId[toShowdownId(id).ifEmpty { id.lowercase(Locale.ROOT) }]

    fun get(id: Identifier?): HeldItemTemplate? = id?.let { get(it.path) }

    fun contains(id: String): Boolean = get(id) != null

    fun all(): List<HeldItemTemplate> = byShowdownId.values.toList()

    fun count(): Int = byShowdownId.size

    fun replaceAll(templates: Collection<HeldItemTemplate>) {
        byShowdownId.clear()
        templates.forEach(::register)
    }

    fun clear() {
        byShowdownId.clear()
    }
}

/** Converts between the Cobblemon-side item id and Showdown's held item id. */
object HeldItemProvider {
    /** Returns the Showdown packed-team id for a held item, or null when none is held. */
    fun showdownId(heldItem: Identifier?): String? {
        val path = heldItem?.path ?: return null
        val id = toShowdownId(path)
        return id.ifEmpty { null }
    }

    /** The canonical Cobblemon identifier stored on a Pokémon for a Showdown item id. */
    fun cobblemonIdentifier(showdownId: String): Identifier =
        Identifier.cobblemon(toShowdownId(showdownId).ifEmpty { showdownId.lowercase(Locale.ROOT) })

    fun displayName(showdownId: String): String = HeldItems.get(showdownId)?.name ?: showdownId
}

/**
 * Out-of-battle held item effects that exist outside the Showdown simulator.
 * Everstone (and the Hisuian Everstone rule from the original game, where an
 * Everstone prevents all evolutions) stops evolution unless the evolution
 * ignores it; Soothe Bell raises friendship gains by 50%.
 */
object HeldItemEffects {
    private val EVERSTONE = "everstone"
    private val SOOTHE_BELL = "soothebell"
    private val MACHO_BRACE = "machobrace"
    private val POWER_ITEMS = mapOf(
        "powerweight" to Stats.HP,
        "powerbracer" to Stats.ATTACK,
        "powerbelt" to Stats.DEFENCE,
        "powerlens" to Stats.SPECIAL_ATTACK,
        "powerband" to Stats.SPECIAL_DEFENCE,
        "poweranklet" to Stats.SPEED,
    )

    fun preventsEvolution(heldItem: Identifier?): Boolean =
        heldItem?.let { HeldItemProvider.showdownId(it) } == EVERSTONE

    fun friendshipGainMultiplier(heldItem: Identifier?): Double =
        if (heldItem?.let { HeldItemProvider.showdownId(it) } == SOOTHE_BELL) 1.5 else 1.0

    /**
     * Applies the original EV-yield held item effects: Macho Brace doubles the
     * defeated Pokémon's yield and each Power item adds 8 EVs to its stat.
     */
    fun boostedEvYield(base: Map<Stat, Int>, heldItem: Identifier?): Map<Stat, Int> {
        if (base.isEmpty()) return emptyMap()
        val item = heldItem?.let { HeldItemProvider.showdownId(it) }
        if (item == MACHO_BRACE) {
            return base.mapValues { (_, amount) -> amount * 2 }
        }
        val powerStat = item?.let { POWER_ITEMS[it] }
        if (powerStat != null) {
            val result = base.toMutableMap()
            result[powerStat] = (result[powerStat] ?: 0) + 8
            return result
        }
        return base
    }
}
