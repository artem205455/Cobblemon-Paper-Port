/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Type effectiveness data comes from the Showdown simulator
 * (`getTypeChart()`), so custom type changes in the simulation stay in sync.
 */
package com.cobblemon.paper.engine.types

import com.cobblemon.paper.engine.core.Identifier
import com.google.gson.JsonObject
import java.util.Locale

class TypeChart private constructor(
    private val chart: Map<String, Map<String, Float>>,
) {
    val size: Int get() = chart.size

    fun effectiveness(attacking: Identifier, defending: Identifier): Float =
        effectiveness(attacking.path, defending.path)

    fun effectiveness(attacking: String, defending: String): Float {
        val atk = normalize(attacking)
        val def = normalize(defending)
        return chart[atk]?.get(def) ?: 1F
    }

    fun all(): Map<String, Map<String, Float>> = chart

    companion object {
        private fun normalize(type: String): String =
            type.trim().substringAfter(':').lowercase(Locale.ROOT).replace(" ", "")

        /**
         * Parses the object returned by Showdown's `getTypeChart()`. Showdown's
         * `Dex.data.TypeChart` is indexed by defending type and contains a
         * `damageTaken` object of attacking type to code (0 normal, 1 weak,
         * 2 resist, 3 immune). A processed chart indexed by attacker with direct
         * multipliers is accepted as well.
         */
        fun fromShowdown(json: JsonObject): TypeChart {
            val result = mutableMapOf<String, MutableMap<String, Float>>()
            for ((outerKey, outerValue) in json.entrySet()) {
                if (!outerValue.isJsonObject) continue
                val outer = outerValue.asJsonObject
                val outerType = normalize(outerKey)
                val damageTaken = outer.get("damageTaken")
                if (damageTaken != null && damageTaken.isJsonObject) {
                    // Defending type -> attacking type -> damageTaken code.
                    for ((attackerKey, codeValue) in damageTaken.asJsonObject.entrySet()) {
                        if (!codeValue.isJsonPrimitive || !codeValue.asJsonPrimitive.isNumber) continue
                        val attacker = normalize(attackerKey)
                        val multiplier = when (codeValue.asInt) {
                            0 -> 1F
                            1 -> 2F
                            2 -> 0.5F
                            3 -> 0F
                            else -> 1F
                        }
                        result.getOrPut(attacker) { mutableMapOf() }[outerType] = multiplier
                    }
                } else {
                    // Attacker -> defending type -> multiplier (or damageTaken
                    // code, which is distinguished by the presence of 3s and
                    // non-fractional values). The standard Showdown shape above
                    // is the primary one.
                    for ((innerKey, value) in outer.entrySet()) {
                        if (!value.isJsonPrimitive || !value.asJsonPrimitive.isNumber) continue
                        val defender = normalize(innerKey)
                        result.getOrPut(outerType) { mutableMapOf() }[defender] = value.asFloat
                    }
                }
            }
            require(result.isNotEmpty()) { "Showdown returned an empty type chart" }
            return TypeChart(result.mapValues { it.value.toMap() })
        }

        /** A standard chart used only when a unit test constructs it explicitly. */
        fun of(chart: Map<String, Map<String, Float>>): TypeChart =
            TypeChart(chart.mapKeys { normalize(it.key) }.mapValues { entry ->
                entry.value.mapKeys { normalize(it.key) }
            })
    }
}
