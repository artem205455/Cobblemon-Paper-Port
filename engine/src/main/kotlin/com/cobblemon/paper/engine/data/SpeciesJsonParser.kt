/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Parser for the original Cobblemon species schema. The parser deliberately
 * reads the original JSON keys rather than introducing a new data format.
 */
package com.cobblemon.paper.engine.data

import com.cobblemon.paper.engine.behaviour.SpeciesAi
import com.cobblemon.paper.engine.behaviour.SpeciesAiParser
import com.cobblemon.paper.engine.behaviour.WildBehaviour
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.evolution.EvolutionJsonParser
import com.cobblemon.paper.engine.experience.ExperienceGroup
import com.cobblemon.paper.engine.loot.DropEntry
import com.cobblemon.paper.engine.loot.DropTable
import com.cobblemon.paper.engine.movement.FlyBehaviour
import com.cobblemon.paper.engine.movement.MoveBehaviour
import com.cobblemon.paper.engine.movement.SwimBehaviour
import com.cobblemon.paper.engine.movement.WalkBehaviour
import com.cobblemon.paper.engine.pokemon.FormData
import com.cobblemon.paper.engine.pokemon.Hitbox
import com.cobblemon.paper.engine.pokemon.Learnset
import com.cobblemon.paper.engine.pokemon.Species
import com.cobblemon.paper.engine.riding.parseRidingProperties
import com.cobblemon.paper.engine.stats.Stat
import com.cobblemon.paper.engine.stats.Stats
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.util.Locale

object SpeciesJsonParser {
    fun parse(id: Identifier, json: JsonObject): Species {
        val baseStats = parseBaseStats(json.obj("baseStats"))
            ?: Stats.PERMANENT.associateWith { 1 }
        val evYield = parseEvYield(json.obj("evYield")) ?: emptyMap()
        val species = Species(
            id = id,
            name = json.string("name") ?: id.path,
            nationalPokedexNumber = json.int("nationalPokedexNumber") ?: 0,
            implemented = json.bool("implemented") ?: false,
            primaryType = parseIdentifier(json.string("primaryType") ?: error("$id missing primaryType")),
            secondaryType = json.string("secondaryType")?.let(::parseIdentifier),
            maleRatio = json.float("maleRatio") ?: 0.5F,
            baseStats = baseStats,
            evYield = evYield,
            baseExperienceYield = json.int("baseExperienceYield") ?: 10,
            experienceGroup = ExperienceGroup.byId(
                json.string("experienceGroup") ?: ExperienceGroup.ERRATIC.id
            ) ?: error("$id has unknown experienceGroup"),
            catchRate = json.int("catchRate") ?: 45,
            eggCycles = json.int("eggCycles") ?: 120,
            baseFriendship = json.int("baseFriendship") ?: 0,
            baseScale = json.float("baseScale") ?: 1F,
            height = json.float("height") ?: 1F,
            weight = json.float("weight") ?: 1F,
            hitbox = parseHitbox(json.obj("hitbox")) ?: Hitbox(),
            abilities = json.stringArray("abilities"),
            moves = Learnset(json.stringArray("moves")),
            eggGroups = json.stringArray("eggGroups").map { it.lowercase() }.toSet(),
            labels = json.stringArray("labels").toSet(),
            pokedex = json.stringArray("pokedex"),
            aspects = json.stringArray("aspects").toSet(),
            evolutions = EvolutionJsonParser.parseEvolutions(json.get("evolutions")) ?: emptyList(),
            preEvolution = json.string("preEvolution")?.let(EvolutionJsonParser::parsePreEvolution),
            drops = parseDrops(json.obj("drops")) ?: DropTable.EMPTY,
            riding = parseRidingProperties(json.obj("riding")),
            moving = parseMoveBehaviour(json.obj("behaviour")?.obj("moving")) ?: MoveBehaviour(),
            behaviour = WildBehaviour.parse(json.obj("behaviour")) ?: WildBehaviour.DEFAULT,
            ai = SpeciesAiParser.parse(json.get("ai")) ?: SpeciesAi.EMPTY,
            features = json.stringArray("features").map { it.lowercase(Locale.ROOT) }.toSet(),
        )

        val formsJson = json.array("forms")
        species.forms = formsJson.map { parseForm(it, species) }
        return species
    }

    private fun parseForm(json: JsonObject, species: Species): FormData {
        val override = FormData.Overrides(
            baseStats = parseBaseStats(json.obj("baseStats")),
            maleRatio = json.float("maleRatio"),
            baseScale = json.float("baseScale"),
            hitbox = parseHitbox(json.obj("hitbox")),
            catchRate = json.int("catchRate"),
            experienceGroup = json.string("experienceGroup")?.let { id ->
                ExperienceGroup.byId(id) ?: error("${species.id} form has unknown experienceGroup $id")
            },
            baseExperienceYield = json.int("baseExperienceYield"),
            baseFriendship = json.int("baseFriendship"),
            evYield = parseEvYield(json.obj("evYield")),
            primaryType = json.string("primaryType")?.let(::parseIdentifier),
            secondaryType = json.string("secondaryType")?.let(::parseIdentifier),
            abilities = if (json.has("abilities")) json.stringArray("abilities") else null,
            moves = if (json.has("moves")) Learnset(json.stringArray("moves")) else null,
            eggGroups = if (json.has("eggGroups")) {
                json.stringArray("eggGroups").map { it.lowercase() }.toSet()
            } else null,
            labels = if (json.has("labels")) json.stringArray("labels").toSet() else null,
            pokedex = if (json.has("pokedex")) json.stringArray("pokedex") else null,
            height = json.float("height"),
            weight = json.float("weight"),
            aspects = json.stringArray("aspects").toSet(),
            evolutions = EvolutionJsonParser.parseEvolutions(json.get("evolutions")),
            preEvolution = json.string("preEvolution")?.let(EvolutionJsonParser::parsePreEvolution),
            battleOnly = json.bool("battleOnly"),
            drops = parseDrops(json.obj("drops")),
            riding = json.obj("riding")?.let(::parseRidingProperties),
            moving = json.obj("behaviour")?.obj("moving")?.let { parseMoveBehaviour(it) },
            behaviour = WildBehaviour.parseForm(json.obj("behaviour"), species.behaviour),
            ai = SpeciesAiParser.parse(json.get("ai")),
            features = if (json.has("features")) {
                json.stringArray("features").map { it.lowercase(Locale.ROOT) }.toSet()
            } else {
                null
            },
        )
        return FormData(json.string("name") ?: "Normal", species, override)
    }

    private fun parseBaseStats(json: JsonObject?): Map<Stat, Int>? {
        if (json == null) return null
        val parsed = linkedMapOf<Stat, Int>()
        json.entrySet().forEach { (key, value) ->
            val stat = Stats.fromKey(key) ?: return@forEach
            if (stat.type == Stat.Type.PERMANENT) {
                parsed[stat] = value.asInt
            }
        }
        // CobblemonStatProvider.allocate fills missing permanent stats with 1.
        return Stats.PERMANENT.associateWith { parsed[it] ?: 1 }
    }

    private fun parseEvYield(json: JsonObject?): Map<Stat, Int>? {
        if (json == null) return null
        return buildMap {
            json.entrySet().forEach { (key, value) ->
                val stat = Stats.fromKey(key) ?: return@forEach
                if (stat.type == Stat.Type.PERMANENT) {
                    put(stat, value.asInt)
                }
            }
        }
    }

    private fun parseHitbox(json: JsonObject?): Hitbox? {
        if (json == null) return null
        return Hitbox(
            width = json.float("width") ?: 1F,
            height = json.float("height") ?: 1F,
            fixed = json.bool("fixed") ?: false,
        )
    }

    private fun parseMoveBehaviour(json: JsonObject?): MoveBehaviour? {
        if (json == null) return null
        val walkJson = json.obj("walk")
        val walk = WalkBehaviour(
            canWalk = walkJson?.bool("canWalk") ?: true,
            avoidsLand = walkJson?.bool("avoidsLand") ?: false,
            walkSpeed = walkJson?.expression("walkSpeed") ?: "0.35",
        )
        val swimJson = json.obj("swim")
        val swim = SwimBehaviour(
            avoidsWater = swimJson?.bool("avoidsWater") ?: false,
            canSwimInWater = swimJson?.bool("canSwimInWater") ?: true,
            swimSpeed = swimJson?.expression("swimSpeed") ?: "0.3",
            canBreatheUnderwater = swimJson?.bool("canBreatheUnderwater") ?: false,
            canWalkOnWater = swimJson?.bool("canWalkOnWater") ?: false,
            canSwimInLava = swimJson?.bool("canSwimInLava") ?: false,
            canBreatheUnderlava = swimJson?.bool("canBreatheUnderlava") ?: false,
            canWalkOnLava = swimJson?.bool("canWalkOnLava") ?: false,
        )
        val flyJson = json.obj("fly")
        val fly = FlyBehaviour(
            canFly = flyJson?.bool("canFly") ?: false,
            flySpeedHorizontal = flyJson?.expression("flySpeedHorizontal") ?: "0.3",
        )
        return MoveBehaviour(
            walk = walk,
            swim = swim,
            fly = fly,
            stepHeight = json.float("stepHeight") ?: 0.6F,
            wanderChance = json.int("wanderChance") ?: 120,
            wanderSpeed = json.float("wanderSpeed") ?: 1.0F,
            canLook = json.bool("canLook") ?: true,
        )
    }

    private fun parseDrops(json: JsonObject?): DropTable? {
        if (json == null) return null
        val amount = json.int("amount") ?: 0
        val entries = json.array("entries").mapNotNull { entry ->
            val item = entry.string("item")?.let { Identifier.tryParse(it) } ?: return@mapNotNull null
            val percentage = entry.double("percentage") ?: 100.0
            val quantityRange = entry.obj("quantityRange")?.let { range ->
                val min = range.int("min") ?: 1
                val max = range.int("max") ?: min
                min..max
            }
            val quantity = quantityRange
                ?: entry.int("quantity")?.let { it..it }
                ?: 1..1
            DropEntry(item = item, percentage = percentage, quantity = quantity)
        }
        return DropTable(amount = amount, entries = entries)
    }

    private fun parseIdentifier(value: String): Identifier =
        Identifier.parse(value, Identifier.COBBLEMON_NAMESPACE)

    private fun JsonObject.obj(name: String): JsonObject? =
        get(name)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.array(name: String): List<JsonObject> =
        get(name)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull {
            it.takeIf { element -> element.isJsonObject }?.asJsonObject
        } ?: emptyList()

    private fun JsonObject.string(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun JsonObject.int(name: String): Int? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt

    private fun JsonObject.float(name: String): Float? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asFloat

    private fun JsonObject.double(name: String): Double? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble

    private fun JsonObject.bool(name: String): Boolean? {
        val element = get(name) ?: return null
        if (!element.isJsonPrimitive) return null
        val primitive = element.asJsonPrimitive
        return when {
            primitive.isBoolean -> primitive.asBoolean
            primitive.isString -> primitive.asString.trim().lowercase() == "true"
            primitive.isNumber -> primitive.asInt > 0
            else -> null
        }
    }

    private fun JsonObject.expression(name: String): String? {
        val element = get(name) ?: return null
        if (!element.isJsonPrimitive) return null
        val primitive = element.asJsonPrimitive
        return if (primitive.isString || primitive.isNumber) primitive.asString else null
    }

    private fun JsonObject.stringArray(name: String): List<String> {
        val element = get(name) ?: return emptyList()
        if (!element.isJsonArray) return emptyList()
        return element.asJsonArray.mapNotNull { item ->
            when {
                item.isJsonPrimitive -> item.asString
                item.isJsonObject -> item.asJsonObject.get("name")
                    ?.takeIf { it.isJsonPrimitive }?.asString
                else -> null
            }
        }
    }
}
