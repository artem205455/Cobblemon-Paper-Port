/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Nature table ported from api/pokemon/Natures.kt.
 */
package com.cobblemon.paper.engine.stats

import com.cobblemon.paper.engine.core.Identifier
import java.util.Locale
import kotlin.random.Random

object Natures {
    private val allNatures = mutableListOf<Nature>()

    private fun register(id: String, increased: Stat?, decreased: Stat?): Nature =
        Nature(Identifier.cobblemon(id), increased, decreased).also { allNatures.add(it) }

    @JvmField val HARDY = register("hardy", null, null)
    @JvmField val LONELY = register("lonely", Stats.ATTACK, Stats.DEFENCE)
    @JvmField val BRAVE = register("brave", Stats.ATTACK, Stats.SPEED)
    @JvmField val ADAMANT = register("adamant", Stats.ATTACK, Stats.SPECIAL_ATTACK)
    @JvmField val NAUGHTY = register("naughty", Stats.ATTACK, Stats.SPECIAL_DEFENCE)
    @JvmField val BOLD = register("bold", Stats.DEFENCE, Stats.ATTACK)
    @JvmField val DOCILE = register("docile", null, null)
    @JvmField val RELAXED = register("relaxed", Stats.DEFENCE, Stats.SPEED)
    @JvmField val IMPISH = register("impish", Stats.DEFENCE, Stats.SPECIAL_ATTACK)
    @JvmField val LAX = register("lax", Stats.DEFENCE, Stats.SPECIAL_DEFENCE)
    @JvmField val TIMID = register("timid", Stats.SPEED, Stats.ATTACK)
    @JvmField val HASTY = register("hasty", Stats.SPEED, Stats.DEFENCE)
    @JvmField val SERIOUS = register("serious", null, null)
    @JvmField val JOLLY = register("jolly", Stats.SPEED, Stats.SPECIAL_ATTACK)
    @JvmField val NAIVE = register("naive", Stats.SPEED, Stats.SPECIAL_DEFENCE)
    @JvmField val MODEST = register("modest", Stats.SPECIAL_ATTACK, Stats.ATTACK)
    @JvmField val MILD = register("mild", Stats.SPECIAL_ATTACK, Stats.DEFENCE)
    @JvmField val QUIET = register("quiet", Stats.SPECIAL_ATTACK, Stats.SPEED)
    @JvmField val BASHFUL = register("bashful", null, null)
    @JvmField val RASH = register("rash", Stats.SPECIAL_ATTACK, Stats.SPECIAL_DEFENCE)
    @JvmField val CALM = register("calm", Stats.SPECIAL_DEFENCE, Stats.ATTACK)
    @JvmField val GENTLE = register("gentle", Stats.SPECIAL_DEFENCE, Stats.DEFENCE)
    @JvmField val SASSY = register("sassy", Stats.SPECIAL_DEFENCE, Stats.SPEED)
    @JvmField val CAREFUL = register("careful", Stats.SPECIAL_DEFENCE, Stats.SPECIAL_ATTACK)
    @JvmField val QUIRKY = register("quirky", null, null)

    private val byId = allNatures.associateBy { it.identifier }

    fun getNature(identifier: Identifier): Nature? = byId[identifier]

    /**
     * Matches the original lookup order: the Cobblemon namespace is tried
     * first, then the identifier is parsed as given (so "hardy",
     * "cobblemon:hardy" and "HARDY" all resolve).
     */
    fun getNature(identifier: String): Nature? {
        val normalized = identifier.trim().lowercase(Locale.ROOT)
        Identifier.tryParse(normalized.substringAfter(':'))?.let { byId[it] }?.let { return it }
        return Identifier.tryParse(normalized)?.let { byId[it] }
    }

    fun getRandomNature(random: Random = Random.Default): Nature = allNatures[random.nextInt(allNatures.size)]

    fun all(): Collection<Nature> = allNatures.toList()
}
