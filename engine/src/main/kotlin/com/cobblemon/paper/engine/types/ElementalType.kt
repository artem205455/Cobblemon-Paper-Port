/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.types

import com.cobblemon.paper.engine.core.Identifier

/** The eighteen elemental types ported from Cobblemon/Showdown. */
enum class ElementalType(val identifier: Identifier) {
    NORMAL(Identifier.cobblemon("normal")),
    FIRE(Identifier.cobblemon("fire")),
    WATER(Identifier.cobblemon("water")),
    ELECTRIC(Identifier.cobblemon("electric")),
    GRASS(Identifier.cobblemon("grass")),
    ICE(Identifier.cobblemon("ice")),
    FIGHTING(Identifier.cobblemon("fighting")),
    POISON(Identifier.cobblemon("poison")),
    GROUND(Identifier.cobblemon("ground")),
    FLYING(Identifier.cobblemon("flying")),
    PSYCHIC(Identifier.cobblemon("psychic")),
    BUG(Identifier.cobblemon("bug")),
    ROCK(Identifier.cobblemon("rock")),
    GHOST(Identifier.cobblemon("ghost")),
    DRAGON(Identifier.cobblemon("dragon")),
    DARK(Identifier.cobblemon("dark")),
    STEEL(Identifier.cobblemon("steel")),
    FAIRY(Identifier.cobblemon("fairy"));

    companion object {
        private val byIdentifier: Map<Identifier, ElementalType> =
            entries.associateBy { it.identifier }
        private val byPath: Map<String, ElementalType> =
            entries.associateBy { it.identifier.path }

        fun fromIdentifier(identifier: Identifier): ElementalType? = byIdentifier[identifier]

        fun fromPath(path: String?): ElementalType? =
            path?.trim()?.lowercase()?.substringAfter(':')?.let { byPath[it] }

        fun require(identifier: Identifier): ElementalType =
            fromIdentifier(identifier) ?: error("Unknown elemental type $identifier")
    }
}

/**
 * Gen 1–9 type effectiveness chart. A missing entry means neutral (1x);
 * effectiveness is the product over all defender types.
 */
object TypeEffectiveness {
    private val chart: Map<ElementalType, Map<ElementalType, Float>> = mapOf(
        ElementalType.NORMAL to mapOf(
            ElementalType.ROCK to 0.5F, ElementalType.GHOST to 0F, ElementalType.STEEL to 0.5F,
        ),
        ElementalType.FIRE to mapOf(
            ElementalType.FIRE to 0.5F, ElementalType.WATER to 0.5F, ElementalType.GRASS to 2F,
            ElementalType.ICE to 2F, ElementalType.BUG to 2F, ElementalType.ROCK to 0.5F,
            ElementalType.DRAGON to 0.5F, ElementalType.STEEL to 2F,
        ),
        ElementalType.WATER to mapOf(
            ElementalType.FIRE to 2F, ElementalType.WATER to 0.5F, ElementalType.GRASS to 0.5F,
            ElementalType.GROUND to 2F, ElementalType.ROCK to 2F, ElementalType.DRAGON to 0.5F,
        ),
        ElementalType.ELECTRIC to mapOf(
            ElementalType.WATER to 2F, ElementalType.ELECTRIC to 0.5F, ElementalType.GRASS to 0.5F,
            ElementalType.GROUND to 0F, ElementalType.FLYING to 2F, ElementalType.DRAGON to 0.5F,
        ),
        ElementalType.GRASS to mapOf(
            ElementalType.FIRE to 0.5F, ElementalType.WATER to 2F, ElementalType.GRASS to 0.5F,
            ElementalType.POISON to 0.5F, ElementalType.GROUND to 2F, ElementalType.FLYING to 0.5F,
            ElementalType.BUG to 0.5F, ElementalType.ROCK to 2F, ElementalType.DRAGON to 0.5F,
            ElementalType.STEEL to 0.5F,
        ),
        ElementalType.ICE to mapOf(
            ElementalType.FIRE to 0.5F, ElementalType.WATER to 0.5F, ElementalType.GRASS to 2F,
            ElementalType.ICE to 0.5F, ElementalType.GROUND to 2F, ElementalType.FLYING to 2F,
            ElementalType.DRAGON to 2F, ElementalType.STEEL to 0.5F,
        ),
        ElementalType.FIGHTING to mapOf(
            ElementalType.NORMAL to 2F, ElementalType.ICE to 2F, ElementalType.POISON to 0.5F,
            ElementalType.FLYING to 0.5F, ElementalType.PSYCHIC to 0.5F, ElementalType.BUG to 0.5F,
            ElementalType.ROCK to 2F, ElementalType.GHOST to 0F, ElementalType.DARK to 2F,
            ElementalType.STEEL to 2F, ElementalType.FAIRY to 0.5F,
        ),
        ElementalType.POISON to mapOf(
            ElementalType.GRASS to 2F, ElementalType.POISON to 0.5F, ElementalType.GROUND to 0.5F,
            ElementalType.ROCK to 0.5F, ElementalType.GHOST to 0.5F, ElementalType.STEEL to 0F,
            ElementalType.FAIRY to 2F,
        ),
        ElementalType.GROUND to mapOf(
            ElementalType.FIRE to 2F, ElementalType.ELECTRIC to 2F, ElementalType.GRASS to 0.5F,
            ElementalType.POISON to 2F, ElementalType.FLYING to 0F, ElementalType.BUG to 0.5F,
            ElementalType.ROCK to 2F, ElementalType.STEEL to 2F,
        ),
        ElementalType.FLYING to mapOf(
            ElementalType.ELECTRIC to 0.5F, ElementalType.GRASS to 2F, ElementalType.FIGHTING to 2F,
            ElementalType.BUG to 2F, ElementalType.ROCK to 0.5F, ElementalType.STEEL to 0.5F,
        ),
        ElementalType.PSYCHIC to mapOf(
            ElementalType.FIGHTING to 2F, ElementalType.POISON to 2F, ElementalType.PSYCHIC to 0.5F,
            ElementalType.DARK to 0F, ElementalType.STEEL to 0.5F,
        ),
        ElementalType.BUG to mapOf(
            ElementalType.FIRE to 0.5F, ElementalType.GRASS to 2F, ElementalType.FIGHTING to 0.5F,
            ElementalType.POISON to 0.5F, ElementalType.FLYING to 0.5F, ElementalType.PSYCHIC to 2F,
            ElementalType.GHOST to 0.5F, ElementalType.DARK to 2F, ElementalType.STEEL to 0.5F,
            ElementalType.FAIRY to 0.5F,
        ),
        ElementalType.ROCK to mapOf(
            ElementalType.FIRE to 2F, ElementalType.ICE to 2F, ElementalType.FIGHTING to 0.5F,
            ElementalType.GROUND to 0.5F, ElementalType.FLYING to 2F, ElementalType.BUG to 2F,
            ElementalType.STEEL to 0.5F,
        ),
        ElementalType.GHOST to mapOf(
            ElementalType.NORMAL to 0F, ElementalType.PSYCHIC to 2F, ElementalType.GHOST to 2F,
            ElementalType.DARK to 0.5F,
        ),
        ElementalType.DRAGON to mapOf(
            ElementalType.DRAGON to 2F, ElementalType.STEEL to 0.5F, ElementalType.FAIRY to 0F,
        ),
        ElementalType.DARK to mapOf(
            ElementalType.FIGHTING to 0.5F, ElementalType.PSYCHIC to 2F, ElementalType.GHOST to 2F,
            ElementalType.DARK to 0.5F, ElementalType.FAIRY to 0.5F,
        ),
        ElementalType.STEEL to mapOf(
            ElementalType.FIRE to 0.5F, ElementalType.WATER to 0.5F, ElementalType.ELECTRIC to 0.5F,
            ElementalType.ICE to 2F, ElementalType.ROCK to 2F, ElementalType.STEEL to 0.5F,
            ElementalType.FAIRY to 2F,
        ),
        ElementalType.FAIRY to mapOf(
            ElementalType.FIRE to 0.5F, ElementalType.FIGHTING to 2F, ElementalType.POISON to 0.5F,
            ElementalType.DRAGON to 2F, ElementalType.DARK to 2F, ElementalType.STEEL to 0.5F,
        ),
    )

    fun multiplier(attack: ElementalType, defenders: List<ElementalType>): Float =
        defenders.fold(1F) { total, defender -> total * (chart[attack]?.get(defender) ?: 1F) }

    fun multiplier(attack: Identifier, defenders: List<Identifier>): Float {
        val attackType = ElementalType.fromIdentifier(attack) ?: return 1F
        return multiplier(attackType, defenders.mapNotNull(ElementalType::fromIdentifier))
    }

    fun multiplier(attack: ElementalType, defender: ElementalType): Float =
        chart[attack]?.get(defender) ?: 1F

    fun isImmune(attack: ElementalType, defenders: List<ElementalType>): Boolean =
        multiplier(attack, defenders) == 0F
}
