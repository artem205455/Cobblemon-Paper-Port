/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.items

import com.cobblemon.paper.engine.capture.CaptureContext
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.types.ElementalType
import java.util.Locale

enum class CatchRateBehavior {
    ADD,
    SUBTRACT,
    MULTIPLY,
    DIVIDE;

    fun apply(input: Float, value: Float): Float = when (this) {
        ADD -> input + value
        SUBTRACT -> input - value
        MULTIPLY -> input * value
        DIVIDE -> if (value == 0F) input else input / value
    }
}

/**
 * Result of a ball's catch-rate modifier. [valid] is false when the ball's
 * special condition does not apply, in which case the calculator uses 1x.
 */
data class CatchRateEffect(
    val guaranteed: Boolean = false,
    val valid: Boolean = true,
    val value: Float = 1F,
    val behavior: CatchRateBehavior = CatchRateBehavior.MULTIPLY,
)

fun interface PokeBallModifier {
    fun evaluate(context: CaptureContext, pokemon: Pokemon): CatchRateEffect
}

/** Server-side Poke Ball definition with its original catch-rate behavior. */
data class PokeBall(
    val id: Identifier,
    val name: String,
    val modifier: PokeBallModifier,
    val throwPower: Float = 1.25F,
    val ancient: Boolean = false,
) {
    fun effect(context: CaptureContext, pokemon: Pokemon): CatchRateEffect =
        modifier.evaluate(context, pokemon)

    companion object {
        fun simple(value: Float, valid: Boolean = true): PokeBallModifier = PokeBallModifier { _, _ ->
            CatchRateEffect(valid = valid, value = value)
        }
    }
}

/**
 * Registry of the default Poke Balls. Values and behavior mirror the original
 * `PokeBalls` definitions (Poke Ball, Great Ball, Ultra Ball, Master Ball,
 * functional balls, Apricorn balls and ancient balls). The original effects
 * that only change friendship/healing are represented by [PokeBall.id] and
 * handled by the capture/recall services.
 */
class PokeBallRegistry private constructor(
    private val balls: Map<Identifier, PokeBall>,
) {
    val size: Int get() = balls.size

    fun get(id: Identifier): PokeBall? = balls[id]

    fun get(name: String): PokeBall? {
        val normalized = name.trim().lowercase(Locale.ROOT)
        Identifier.tryParse(normalized)?.let { id -> balls[id]?.let { return it } }
        return balls.values.firstOrNull { it.id.path == normalized.substringAfter(':') }
    }

    fun require(id: Identifier): PokeBall = get(id) ?: error("Unknown Poke Ball $id")

    fun require(name: String): PokeBall = get(name) ?: error("Unknown Poke Ball $name")

    fun contains(id: Identifier): Boolean = id in balls

    fun contains(name: String): Boolean = get(name) != null

    fun all(): Collection<PokeBall> = balls.values

    fun defaultBall(): PokeBall = require(DEFAULT_BALL)

    companion object {
        private val DEFAULT_BALL = Identifier.cobblemon("poke_ball")

        private val instance: PokeBallRegistry by lazy { build() }

        fun builtin(): PokeBallRegistry = instance

        private fun multiplier(value: Float): PokeBallModifier = PokeBall.simple(value)

        private fun conditional(
            value: Float,
            predicate: (CaptureContext, Pokemon) -> Boolean,
        ): PokeBallModifier = PokeBallModifier { context, pokemon ->
            val applies = predicate(context, pokemon)
            CatchRateEffect(valid = applies, value = if (applies) value else 1F)
        }

        private fun build(): PokeBallRegistry {
            val map = LinkedHashMap<Identifier, PokeBall>()
            fun add(
                path: String,
                modifier: PokeBallModifier = multiplier(1F),
                guaranteed: Boolean = false,
                throwPower: Float = 1.25F,
                ancient: Boolean = false,
            ) {
                val id = Identifier.cobblemon(path)
                val resolved = if (guaranteed) {
                    PokeBallModifier { _, _ -> CatchRateEffect(guaranteed = true) }
                } else {
                    modifier
                }
                map[id] = PokeBall(id, humanize(path), resolved, throwPower, ancient)
            }

            add("poke_ball")
            add("slate_ball")
            add("azure_ball")
            add("verdant_ball")
            add("roseate_ball")
            add("citrine_ball")
            add("great_ball", multiplier(1.5F))
            add("ultra_ball", multiplier(2F))
            add("master_ball", guaranteed = true)
            add("safari_ball", multiplier(1.5F))
            add("fast_ball", conditional(4F) { _, pokemon -> pokemon.species.baseStats[com.cobblemon.paper.engine.stats.Stats.SPEED]?.let { it >= 100 } ?: false })
            add("level_ball", conditional(1F) { context, pokemon ->
                if (context.throwerLevel > pokemon.level * 2) true else context.throwerLevel > pokemon.level
            }.let { base ->
                PokeBallModifier { context, pokemon ->
                    val value = when {
                        context.throwerLevel > pokemon.level * 2 -> 4F
                        context.throwerLevel > pokemon.level -> 2F
                        else -> 1F
                    }
                    CatchRateEffect(valid = value > 1F, value = value)
                }
            })
            add("lure_ball", conditional(5F) { context, _ -> context.fishing })
            add("heavy_ball", PokeBallModifier { context, _ ->
                val value = when {
                    context.targetWeightKg < 50F -> -20F
                    context.targetWeightKg < 100F -> 0F
                    context.targetWeightKg < 200F -> 20F
                    context.targetWeightKg < 300F -> 30F
                    else -> 40F
                }
                CatchRateEffect(valid = value != 0F, value = value, behavior = CatchRateBehavior.ADD)
            })
            add("love_ball", conditional(8F) { context, _ ->
                context.sameSpeciesAsThrower &&
                    context.targetGender != null &&
                    context.throwerGender != null &&
                    context.targetGender != context.throwerGender &&
                    context.targetGender != Gender.GENDERLESS
            })
            add("friend_ball", multiplier(1F))
            add("moon_ball", conditional(4F) { context, _ -> context.targetHasMoonStoneEvolution })
            add("sport_ball", multiplier(1.5F))
            add("net_ball", conditional(3.5F) { _, pokemon ->
                pokemon.form.types.any { type ->
                    val elemental = ElementalType.fromIdentifier(type)
                    elemental == ElementalType.WATER || elemental == ElementalType.BUG
                }
            })
            add("dive_ball", conditional(3.5F) { context, _ -> context.submerged || context.fishing })
            add("nest_ball", conditional(3.5F) { _, pokemon -> pokemon.level < 20 })
            add("repeat_ball", conditional(3F) { context, _ -> context.alreadyCaught })
            add("timer_ball", PokeBallModifier { context, _ ->
                val value = (1F + context.turn * (1229F / 4096F)).coerceAtMost(4F)
                CatchRateEffect(value = value)
            })
            add("luxury_ball", multiplier(1F))
            add("premier_ball", multiplier(1F))
            add("dusk_ball", conditional(3F) { context, _ -> context.lightLevel <= 8 || context.isNight })
            add("heal_ball", multiplier(1F))
            add("quick_ball", conditional(5F) { context, _ -> context.turn == 1 })
            add("cherish_ball", multiplier(1F))
            add("park_ball", multiplier(1.5F))
            add("dream_ball", conditional(4F) { context, pokemon ->
                val status = pokemon.status?.lowercase(Locale.ROOT)
                status == "sleep" || status == "freeze" || status == "frozen" || context.isNight
            })
            add("beast_ball", conditional(5F) { context, _ -> context.targetHasUltraBeastLabel }.let { _ ->
                PokeBallModifier { context, _ ->
                    val value = if (context.targetHasUltraBeastLabel) 5F else 0.1F
                    CatchRateEffect(value = value)
                }
            })
            add("ancient_poke_ball", ancient = true)
            add("ancient_citrine_ball", ancient = true)
            add("ancient_verdant_ball", ancient = true)
            add("ancient_azure_ball", ancient = true)
            add("ancient_roseate_ball", ancient = true)
            add("ancient_slate_ball", ancient = true)
            add("ancient_ivory_ball", ancient = true)
            add("ancient_great_ball", multiplier(1.5F), ancient = true)
            add("ancient_ultra_ball", multiplier(2F), ancient = true)
            add("ancient_heavy_ball", throwPower = 0.75F, ancient = true)
            add("ancient_leaden_ball", multiplier(1.5F), throwPower = 0.75F, ancient = true)
            add("ancient_gigaton_ball", multiplier(2F), throwPower = 0.75F, ancient = true)
            add("ancient_feather_ball", throwPower = 2.5F, ancient = true)
            add("ancient_wing_ball", multiplier(1.5F), throwPower = 2.5F, ancient = true)
            add("ancient_jet_ball", multiplier(2F), throwPower = 2.5F, ancient = true)
            add("ancient_origin_ball", guaranteed = true, ancient = true)

            return PokeBallRegistry(map.toMap())
        }

        private fun humanize(path: String): String =
            path.split('_', '-').filter { it.isNotEmpty() }
                .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase(Locale.ROOT) } }
    }
}
