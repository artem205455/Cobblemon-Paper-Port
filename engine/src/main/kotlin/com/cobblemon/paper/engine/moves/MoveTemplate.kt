/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Move data model ported from api/moves/MoveTemplate.kt and MoveTarget.kt.
 */
package com.cobblemon.paper.engine.moves

import com.cobblemon.paper.engine.core.Identifier
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.util.Locale

/** Converts a display name or identifier to the lowercase alphanumeric Showdown id. */
fun toShowdownId(value: String): String = buildString {
    val lower = value.lowercase(Locale.ROOT)
    for (character in lower) {
        if (character in 'a'..'z' || character in '0'..'9') append(character)
    }
}

enum class DamageCategory(val showdownId: String) {
    PHYSICAL("Physical"),
    SPECIAL("Special"),
    STATUS("Status");

    companion object {
        fun fromShowdownId(value: String): DamageCategory =
            entries.firstOrNull { it.showdownId.equals(value, true) }
                ?: error("Unknown damage category '$value'")
    }
}

enum class MoveTarget {
    any,
    all,
    allAdjacent,
    allAdjacentFoes,
    self,
    normal,
    randomNormal,
    allies,
    allySide,
    allyTeam,
    adjacentAlly,
    adjacentAllyOrSelf,
    adjacentFoe,
    foeSide,
    scripted;

    companion object {
        fun fromShowdownId(value: String): MoveTarget =
            entries.firstOrNull { it.name.equals(value, true) }
                ?: error("Unknown move target '$value'")
    }
}

data class MoveTemplate(
    /** Showdown move id, lowercase alphanumeric (for example `thundershock`). */
    val name: String,
    val displayName: String = name,
    val num: Int,
    val elementalType: Identifier,
    val damageCategory: DamageCategory,
    val power: Double,
    val target: MoveTarget,
    val accuracy: Double,
    val pp: Int,
    val priority: Int,
    val critRatio: Double = 1.0,
    val effectChances: List<Double> = emptyList(),
    val weight: Float = 50F,
) {
    init {
        require(name.isNotBlank()) { "Move name must not be blank" }
        require(num >= 0) { "Move $name has a negative number $num" }
        require(pp >= 0) { "Move $name has negative PP $pp" }
        require(power >= 0.0) { "Move $name has negative power $power" }
        require(weight >= 0F) { "Move $name has negative weight $weight" }
    }

    companion object {
        fun dummy(name: String): MoveTemplate = MoveTemplate(
            name = toShowdownId(name).ifEmpty { name.lowercase(Locale.ROOT) },
            displayName = name,
            num = -1,
            elementalType = Identifier.cobblemon("normal"),
            damageCategory = DamageCategory.STATUS,
            power = 0.0,
            target = MoveTarget.normal,
            accuracy = -1.0,
            pp = 0,
            priority = 0,
        )

        /**
         * Parses one move returned by Showdown's `getData("move")`. The object
         * has the fields of Showdown's `Move` class; unsupported or malformed
         * entries are reported to [onError] and skipped by [Moves].
         */
        fun fromShowdownJson(json: JsonObject, onError: (String) -> Unit = {}): MoveTemplate? {
            val id = json.string("id") ?: run {
                onError("Showdown move entry is missing 'id'")
                return null
            }
            return try {
                val type = json.string("type") ?: error("Move $id is missing 'type'")
                val category = json.string("category") ?: error("Move $id is missing 'category'")
                val target = json.string("target") ?: "normal"
                val accuracy = when {
                    json.get("accuracy") == null -> -1.0
                    json.get("accuracy")!!.isJsonPrimitive && json.get("accuracy")!!.asJsonPrimitive.isNumber ->
                        json.get("accuracy")!!.asDouble
                    else -> -1.0
                }
                MoveTemplate(
                    name = toShowdownId(id),
                    displayName = json.string("name") ?: id,
                    num = json.int("num") ?: error("Move $id is missing 'num'"),
                    elementalType = Identifier.cobblemon(type.lowercase(Locale.ROOT).replace(" ", "")),
                    damageCategory = DamageCategory.fromShowdownId(category),
                    power = json.double("basePower") ?: 0.0,
                    target = MoveTarget.fromShowdownId(target),
                    accuracy = accuracy,
                    pp = json.int("pp") ?: error("Move $id is missing 'pp'"),
                    priority = json.int("priority") ?: 0,
                    critRatio = json.double("critRatio") ?: 1.0,
                    effectChances = parseEffectChances(json),
                )
            } catch (e: RuntimeException) {
                onError("Could not parse Showdown move '$id': ${e.message}")
                null
            }
        }

        private fun parseEffectChances(json: JsonObject): List<Double> {
            val chances = mutableListOf<Double>()
            val secondaries = json.get("secondaries")
            if (secondaries != null && secondaries.isJsonArray) {
                secondaries.asJsonArray.forEach { element ->
                    if (element.isJsonObject) {
                        element.asJsonObject.double("chance")?.let(chances::add)
                    }
                }
            } else {
                val secondary = json.get("secondary")
                if (secondary != null && secondary.isJsonObject) {
                    secondary.asJsonObject.double("chance")?.let(chances::add)
                }
            }
            return chances
        }
    }
}

private fun JsonObject.string(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

private fun JsonObject.int(key: String): Int? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt

private fun JsonObject.double(key: String): Double? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble

@Suppress("unused")
private fun JsonArray.numbers(): List<Double> = mapNotNull {
    if (it.isJsonPrimitive && it.asJsonPrimitive.isNumber) it.asDouble else null
}
