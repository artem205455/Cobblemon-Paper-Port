/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Builds the `q.entity` query object used by the original Pokémon MoLang
 * scripts and behaviour conditions, and converts the script-produced
 * `q.entity.config.pickup_items` back into engine ObtainableItem entries.
 */
package com.cobblemon.paper.engine.behaviour

import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.visual.MoArray
import com.cobblemon.paper.engine.visual.MoNumber
import com.cobblemon.paper.engine.visual.MoObject
import com.cobblemon.paper.engine.visual.MoString
import com.cobblemon.paper.engine.visual.MoValue
import java.util.Locale
import java.util.Random

/** Mutable live state exposed to original Pokémon behaviour scripts. */
class PokemonQueryState {
    var isWild: Boolean = false
    var isInParty: Boolean = false
    var isPastured: Boolean = false
    var pastureConflictEnabled: Boolean = false
    var ownerPresent: Boolean = false
    var ownerVisible: Boolean = false
    var ownerUuid: String = ""
    var ownerDistance: Double = Double.MAX_VALUE
    var isSleeping: Boolean = false
    var isInBattle: Boolean = false
    var isInWater: Boolean = false
    var isOnGround: Boolean = true
    var canFloat: Boolean = false
    var worldTime: Long = 0L
    var timeOfDay: Int = 0
    var isRaining: Boolean = false
    var biomeId: String = "minecraft:plains"
    val biomeTags: MutableSet<String> = linkedSetOf()
    var thrower: MoObject? = null
    var walkTargetX: Double? = null
    var walkTargetY: Double? = null
    var walkTargetZ: Double? = null
    val malus: MutableMap<String, Double> = linkedMapOf()
    var forcedAspects: MutableSet<String> = linkedSetOf()
    var onForcedAspectChanged: (() -> Unit)? = null
    var onHeal: ((Double) -> Unit)? = null
    var onWalkTo: ((Double, Double, Double) -> Unit)? = null

    fun clearWalkTarget() {
        walkTargetX = null
        walkTargetY = null
        walkTargetZ = null
    }
}

/** One real Pokémon brain with its query objects and script-derived pickup items. */
class PokemonBehaviourBundle(
    val pokemon: Pokemon,
    val state: PokemonQueryState,
    val entity: MoObject,
    val query: MoObject,
    val brain: BehaviourBrain,
) {
    fun pickupItems(): List<ObtainableItem> =
        PokemonBehaviourFactory.obtainableItemsFromConfig(entity)
}

object PokemonBehaviourFactory {
    /**
     * Builds the original `q.entity` query object, resolves the original
     * auto/species behaviours and executes their configuration scripts.
     */
    fun create(
        registry: BehaviourRegistry,
        pokemon: Pokemon,
        state: PokemonQueryState = PokemonQueryState(),
        random: Random? = null,
        includeAuto: Boolean = true,
    ): PokemonBehaviourBundle {
        val query = buildQuery(pokemon, state)
        val entity = query.first
        val root = query.second
        val brain = BehaviourBrain(
            registry = registry,
            entity = entity,
            query = root,
            entityType = "cobblemon:pokemon",
            behaviourIds = pokemon.form.ai.behaviours.toList(),
            random = random,
            includeAuto = includeAuto,
        )
        brain.aspectSetter = { aspect, enabled ->
            val normalized = aspect.trim().lowercase(Locale.ROOT)
            if (normalized.isNotEmpty()) {
                if (enabled) state.forcedAspects.add(normalized) else state.forcedAspects.remove(normalized)
                state.onForcedAspectChanged?.invoke()
            }
        }
        try {
            brain.initialize()
        } catch (e: RuntimeException) {
            brain.scriptErrors.add("initialize: ${e.message}")
        }
        return PokemonBehaviourBundle(pokemon, state, entity, root, brain)
    }

    private fun buildQuery(pokemon: Pokemon, state: PokemonQueryState): Pair<MoObject, MoObject> {
        val config = MoObject().property("pickup_items", MoArray())
        val data = MoObject()
        val behaviourData = pokemon.form.behaviour
        val moving = pokemon.form.moving
        val displayState = state

        val sourceItems = MoArray()
        behaviourData.pickupItems.forEachIndexed { index, item ->
            sourceItems.set(index, itemToMoObject(item))
        }
        val itemInteract = MoObject()
            .property("pickup_items", sourceItems)
            .method("add_pickup_item") { _, _ -> MoNumber(0.0) }

        val blockData = behaviourData.blockInteract
        val blockInteract = MoObject()
            .method("immune_to_sweet_berry_bush_block") { _, _ -> bool(blockData.immuneToSweetBerryBushBlock) }
            .method("immune_to_cobweb_block") { _, _ -> bool(blockData.immuneToCobwebBlock) }
            .method("can_stand_on_powder_snow") { _, _ -> bool(blockData.canStandOnPowderSnow) }
            .method("can_path_through_sacc_leaves") { _, _ -> bool(blockData.canPathThroughSaccLeaves) }

        val walk = MoObject()
            .method("can_walk") { _, _ -> bool(moving.walk.canWalk) }
            .method("avoids_land") { _, _ -> bool(moving.walk.avoidsLand) }
            .method("walk_speed") { _, _ -> MoNumber(moving.walk.speed()) }
        val swim = MoObject()
            .method("avoids_water") { _, _ -> bool(moving.swim.avoidsWater) }
            .method("can_swim_in_water") { _, _ -> bool(moving.swim.canSwimInWater) }
            .method("can_swim_in_lava") { _, _ -> bool(moving.swim.canSwimInLava) }
            .method("can_breathe_underwater") { _, _ -> bool(moving.swim.canBreatheUnderwater) }
            .method("can_breathe_underlava") { _, _ -> bool(moving.swim.canBreatheUnderlava) }
            .method("can_walk_on_water") { _, _ -> bool(moving.swim.canWalkOnWater) }
            .method("can_walk_on_lava") { _, _ -> bool(moving.swim.canWalkOnLava) }
            .method("swim_speed") { _, _ -> MoNumber(moving.swim.speed()) }
        val fly = MoObject()
            .method("can_fly") { _, _ -> bool(moving.fly.canFly) }
            .method("fly_speed_horizontal") { _, _ -> MoNumber(moving.fly.speed()) }
        val movingObject = MoObject()
            .property("walk", walk)
            .property("swim", swim)
            .property("fly", fly)
            .method("can_look") { _, _ -> bool(moving.canLook) }
            .method("can_move") { _, _ -> bool(moving.canMove) }
            .method("wander_chance") { _, _ -> MoNumber(moving.wanderChance.toDouble()) }
            .method("wander_speed") { _, _ -> MoNumber(moving.wanderSpeed.toDouble()) }
            .method("step_height") { _, _ -> MoNumber(moving.stepHeight.toDouble()) }

        val restingData = behaviourData.resting
        val resting = MoObject()
            .method("can_sleep") { _, _ -> bool(restingData.canSleep) }
            .method("will_sleep_on_bed") { _, _ -> bool(restingData.willSleepOnBed) }
            .method("min_light") { _, _ -> MoNumber(restingData.light.first.toDouble()) }
            .method("max_light") { _, _ -> MoNumber(restingData.light.last.toDouble()) }

        val combatData = behaviourData.combat
        val combat = MoObject()
            .method("will_defend_self") { _, _ -> bool(combatData.willDefendSelf) }
            .method("will_flee") { _, _ -> bool(combatData.willFlee) }
            .method("will_defend_owner") { _, _ -> bool(combatData.willDefendOwner) }
            .method("fights_melee") { _, _ -> bool(combatData.fightsMelee) }

        val herdData = behaviourData.herd
        val herd = MoObject()
            .method("has_tolerated_leaders") { _, _ -> bool(herdData.toleratedLeaders.isNotEmpty()) }
            .method("max_size") { _, _ -> MoNumber(herdData.maxSize.toDouble()) }

        val behaviour = MoObject()
            .property("item_interact", itemInteract)
            .property("entity_interact", MoObject())
            .property("block_interact", blockInteract)
            .property("moving", movingObject)
            .property("resting", resting)
            .property("combat", combat)
            .property("herd", herd)
            .property("idle", MoObject())

        val biome = MoObject().method("is_in") { args, _ ->
            val tag = args.getOrNull(0)?.asString()?.trim()?.removePrefix("#")?.lowercase(Locale.ROOT) ?: ""
            val matches = tag.isNotEmpty() &&
                (tag in displayState.biomeTags || tag == displayState.biomeId.lowercase(Locale.ROOT))
            bool(matches)
        }
        val world = MoObject()
            .method("game_time") { _, _ -> MoNumber(displayState.worldTime.toDouble()) }
            .method("time_of_day") { _, _ -> MoNumber(displayState.timeOfDay.toDouble()) }
            .method("is_raining") { _, _ -> bool(displayState.isRaining) }
            .property("biome", biome)
        val owner = MoObject()
            .property("uuid", MoString(displayState.ownerUuid))
            .property("name", MoString(""))

        val entity = MoObject()
            .property("config", config)
            .property("data", data)
            .property("behaviour", behaviour)
            .property("world", world)
            .property("biome", biome)
            .method("owner") { _, _ -> if (displayState.ownerPresent) owner else MoNumber(0.0) }
            .method("is_wild") { _, _ -> bool(displayState.isWild) }
            .method("is_in_party") { _, _ -> bool(displayState.isInParty) }
            .method("is_pastured") { _, _ -> bool(displayState.isPastured) }
            .method("pasture_conflict_enabled") { _, _ -> bool(displayState.pastureConflictEnabled) }
            .method("is_alpha") { _, _ -> bool(pokemon.isAlpha) }
            .method("level") { _, _ -> MoNumber(pokemon.level.toDouble()) }
            .method("health") { _, _ -> MoNumber(pokemon.currentHealth.toDouble()) }
            .method("max_health") { _, _ -> MoNumber(pokemon.maxHealth.toDouble()) }
            .method("has_aspect") { args, _ ->
                val aspect = args.getOrNull(0)?.asString()?.trim()?.lowercase(Locale.ROOT) ?: ""
                val active = aspect in pokemon.activeAspects || aspect in displayState.forcedAspects
                bool(active)
            }
            .method("distance_to_owner") { _, _ -> MoNumber(displayState.ownerDistance) }
            .method("can_see") { _, _ -> bool(displayState.ownerVisible) }
            .method("is_sleeping") { _, _ -> bool(displayState.isSleeping) }
            .method("is_in_battle") { _, _ -> bool(displayState.isInBattle) }
            .method("is_in_water") { _, _ -> bool(displayState.isInWater) }
            .method("is_on_ground") { _, _ -> bool(displayState.isOnGround) }
            .method("can_float") { _, _ -> bool(displayState.canFloat) }
            .method("set_can_float") { args, _ ->
                displayState.canFloat = (args.getOrNull(0)?.asNumber() ?: 0.0) > 0.5
                MoNumber(1.0)
            }
            .method("has_walk_target") { _, _ -> bool(displayState.walkTargetX != null) }
            .method("walk_to") { args, _ ->
                val x = args.getOrNull(0)?.asNumber() ?: 0.0
                val y = args.getOrNull(1)?.asNumber() ?: 0.0
                val z = args.getOrNull(2)?.asNumber() ?: 0.0
                displayState.walkTargetX = x
                displayState.walkTargetY = y
                displayState.walkTargetZ = z
                displayState.onWalkTo?.invoke(x, y, z)
                MoNumber(1.0)
            }
            .method("heal") { args, _ ->
                val amount = args.getOrNull(0)?.asNumber() ?: 0.0
                if (amount > 0.0) {
                    pokemon.currentHealth = (pokemon.currentHealth + amount.toInt()).coerceAtMost(pokemon.maxHealth)
                }
                displayState.onHeal?.invoke(amount)
                MoNumber(1.0)
            }
            .method("get_pathfinding_malus") { args, _ ->
                val type = args.getOrNull(0)?.asString() ?: ""
                MoNumber(displayState.malus[type] ?: 0.0)
            }
            .method("set_pathfinding_malus") { args, _ ->
                val type = args.getOrNull(0)?.asString() ?: return@method MoNumber(0.0)
                displayState.malus[type] = args.getOrNull(1)?.asNumber() ?: 0.0
                MoNumber(1.0)
            }

        val pokeball = MoObject().method("thrower") { _, _ -> displayState.thrower ?: MoNumber(0.0) }
        val item = MoObject().method("is_food") { _, _ -> MoNumber(0.0) }
        val query = MoObject()
            .method("entity") { _, _ -> entity }
            .method("pokeball") { _, _ -> pokeball }
            .method("item") { _, _ -> item }
        return entity to query
    }

    /** Converts an original ObtainableItem into its MoLang object shape. */
    fun itemToMoObject(item: ObtainableItem): MoObject {
        val obj = MoObject()
        item.item?.let { obj.property("item", MoString(it)) }
        item.tag?.let { obj.property("tag", MoString(it)) }
        item.condition?.let { obj.property("condition", MoString(it)) }
        item.returnItem?.let { obj.property("return_item", MoString(it)) }
        item.onUseEffect?.let { obj.property("on_use_effect", MoString(it)) }
        obj.property("pickup_priority", MoNumber(item.pickupPriority.toDouble()))
        obj.property("fullness_value", MoNumber(item.fullnessValue.toDouble()))
        obj
            .method("set_item") { args, _ ->
                obj.members["item"] = MoString(args.getOrNull(0)?.asString() ?: "")
                obj.members.remove("tag")
                obj.members.remove("condition")
                obj
            }
            .method("set_tag") { args, _ ->
                obj.members["tag"] = MoString(args.getOrNull(0)?.asString() ?: "")
                obj.members.remove("item")
                obj.members.remove("condition")
                obj
            }
            .method("set_condition") { args, _ ->
                obj.members["condition"] = MoString(args.getOrNull(0)?.asString() ?: "")
                obj.members.remove("item")
                obj.members.remove("tag")
                obj
            }
            .method("set_pickup_priority") { args, _ ->
                obj.members["pickup_priority"] = MoNumber(args.getOrNull(0)?.asNumber() ?: 0.0)
                obj
            }
            .method("set_fullness_value") { args, _ ->
                obj.members["fullness_value"] = MoNumber(args.getOrNull(0)?.asNumber() ?: 0.0)
                obj
            }
            .method("set_return_item") { args, _ ->
                obj.members["return_item"] = MoString(args.getOrNull(0)?.asString() ?: "")
                obj
            }
            .method("set_on_use_effect") { args, _ ->
                obj.members["on_use_effect"] = MoString(args.getOrNull(0)?.asString() ?: "")
                obj
            }
        return obj
    }

    /**
     * Reads the script-produced `q.entity.config.pickup_items` array back into
     * engine `ObtainableItem` values. Returns an empty list when the original
     * configuration scripts did not populate it.
     */
    fun obtainableItemsFromConfig(entity: MoObject): List<ObtainableItem> {
        val config = entity.members["config"] as? MoObject ?: return emptyList()
        val items = config.members["pickup_items"] as? MoArray ?: return emptyList()
        return items.valuesInOrder().mapNotNull { value ->
            val obj = value as? MoObject ?: return@mapNotNull null
            fun text(name: String): String? = obj.members[name]?.asString()
                ?.takeIf { it.isNotBlank() && it != "0" && it != "0.0" }
            val item = text("item")
            val tag = text("tag")?.removePrefix("#")
            val condition = text("condition")
            if (item == null && tag == null && condition == null) return@mapNotNull null
            ObtainableItem(
                item = item,
                tag = tag,
                condition = condition,
                pickupPriority = obj.members["pickup_priority"]?.asNumber()?.toInt() ?: 0,
                fullnessValue = obj.members["fullness_value"]?.asNumber()?.toInt() ?: 0,
                returnItem = text("return_item"),
                onUseEffect = text("on_use_effect"),
            )
        }
    }

    private fun bool(value: Boolean): MoNumber = MoNumber(if (value) 1.0 else 0.0)
}
