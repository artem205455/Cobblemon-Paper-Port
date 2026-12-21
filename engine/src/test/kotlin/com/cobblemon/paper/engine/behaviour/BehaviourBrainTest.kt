package com.cobblemon.paper.engine.behaviour

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.visual.MoArray
import com.cobblemon.paper.engine.visual.MoNumber
import com.cobblemon.paper.engine.visual.MoObject
import com.cobblemon.paper.engine.visual.MoLangScope
import com.cobblemon.paper.engine.visual.MoString
import com.cobblemon.paper.engine.visual.Molang
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BehaviourBrainTest {
    private fun richRegistry(vararg entries: Pair<String, String>): BehaviourRegistry {
        val definitions = linkedMapOf<String, BehaviourDefinition>()
        for ((id, json) in entries) {
            val identifier = Identifier.cobblemon(id)
            definitions[identifier.path] = BehaviourData.parse(
                identifier,
                JsonParser.parseString(json).asJsonObject,
            )
        }
        return BehaviourRegistry(definitions)
    }

    @Test
    fun `resolves original owned behaviours with rich query conditions`() {
        val registry = BehaviourRegistry.loadFromClasspath()
        val config = MoObject().property("pickup_items", MoArray())
        val itemInteract = MoObject()
            .property("pickup_items", MoArray())
            .method("add_pickup_item") { _, _ -> MoNumber(0.0) }
        val blockInteract = MoObject()
            .method("immune_to_sweet_berry_bush_block") { _, _ -> MoNumber(0.0) }
            .method("can_stand_on_powder_snow") { _, _ -> MoNumber(0.0) }
            .method("can_path_through_sacc_leaves") { _, _ -> MoNumber(0.0) }
        val resting = MoObject().method("will_sleep_on_bed") { _, _ -> MoNumber(1.0) }
        val combat = MoObject().method("will_defend_owner") { _, _ -> MoNumber(1.0) }
        val behaviour = MoObject()
            .property("item_interact", itemInteract)
            .property("block_interact", blockInteract)
            .property("resting", resting)
            .property("combat", combat)
        val entity = MoObject()
            .property("config", config)
            .property("behaviour", behaviour)
            .method("is_wild") { _, _ -> MoNumber(0.0) }
            .method("is_in_party") { _, _ -> MoNumber(1.0) }
            .method("is_pastured") { _, _ -> MoNumber(1.0) }
            .method("pasture_conflict_enabled") { _, _ -> MoNumber(1.0) }
        val query = MoObject().method("entity") { _, _ -> entity }
        val scope = MolangScope(query = query)

        val resolved = registry.resolve(listOf("pokemon_owned"), scope)
        assertTrue("pokemon_owned" in resolved.appliedBehaviours)
        assertTrue("pokemon_follows_owner" in resolved.appliedBehaviours)
        assertTrue("pokemon_sleeps_on_trainer_bed" in resolved.appliedBehaviours)
        assertTrue("attack_hostile_mobs" in resolved.appliedBehaviours)
        assertTrue("defend_owner" in resolved.appliedBehaviours)
        val core = resolved.tasksByActivity["core"].orEmpty().map { it.task.name }
        assertTrue("attack_hostile_mobs" in core, "core tasks: $core")
        assertTrue("defend_owner" in core, "core tasks: $core")
        val idle = resolved.tasksByActivity["idle"].orEmpty().map { it.task.name }
        assertTrue("move_to_owner" in idle, "idle tasks: $idle")
        assertTrue("switch_to_fight" in idle, "idle tasks: $idle")
        assertTrue("nearest_visible_attacker" in resolved.memories)
        assertTrue("pokemon_owner_under_attack" in resolved.sensors)
    }

    @Test
    fun `brain executes original fox configurer script and dispatches its tasks`() {
        val registry = BehaviourRegistry.loadFromClasspath()
        val config = MoObject()
            .property("pickup_items", MoArray())
            .property("can_stand_on_powder_snow", MoNumber(0.0))
            .property("immune_to_sweet_berry_bush_block", MoNumber(0.0))
            .property("can_path_through_sacc_leaves", MoNumber(0.0))
        val sourceItems = MoArray()
        val itemInteract = MoObject()
            .property("pickup_items", sourceItems)
            .method("add_pickup_item") { _, _ -> MoNumber(0.0) }
        val blockInteract = MoObject()
            .method("immune_to_sweet_berry_bush_block") { _, _ -> MoNumber(1.0) }
            .method("can_stand_on_powder_snow") { _, _ -> MoNumber(1.0) }
            .method("can_path_through_sacc_leaves") { _, _ -> MoNumber(1.0) }
        val entity = MoObject()
            .property("config", config)
            .property("behaviour", MoObject()
                .property("item_interact", itemInteract)
                .property("block_interact", blockInteract))
            .method("is_in_party") { _, _ -> MoNumber(0.0) }
            .method("is_wild") { _, _ -> MoNumber(1.0) }
        val brain = BehaviourBrain(
            registry = registry,
            entity = entity,
            query = MoObject().method("entity") { _, _ -> entity },
            behaviourIds = listOf("pokemon_fox"),
            includeAuto = false,
        )
        brain.initialize()

        assertTrue("pokemon_fox" in brain.applied)
        assertTrue("cobblemon:apply_fox_properties" in brain.resolvedBehaviour.scripts)
        val pickupItems = config.members["pickup_items"] as MoArray
        assertEquals(3, pickupItems.size(), "the original fox script must append its three pickup items")
        val foxFood = pickupItems.get(0) as MoObject
        assertEquals("minecraft:fox_food", foxFood.members["tag"]?.asString())
        assertEquals(2, (foxFood.members["fullness_value"]?.asNumber() ?: 0.0).toInt())
        assertTrue(
            brain.resolvedBehaviour.tasksByActivity["idle"].orEmpty().any { it.task.name == "harvest_sweet_berry_bush" },
        )

        val ran = mutableListOf<String>()
        brain.taskHandler = { task, _, _ ->
            if (task.name == "harvest_sweet_berry_bush") {
                ran.add(task.name)
                true
            } else {
                null
            }
        }
        val outcome = brain.tick(10)
        assertEquals("harvest_sweet_berry_bush", outcome.task?.name)
        assertEquals(listOf("harvest_sweet_berry_bush"), ran)
    }

    @Test
    fun `brain memory query functions execute the original wander around hive script`() {
        val entity = MoObject()
        val brain = BehaviourBrain(
            registry = BehaviourRegistry(emptyMap()),
            entity = entity,
            query = MoObject().method("entity") { _, _ -> entity },
            includeAuto = false,
        )
        brain.initialize()
        brain.setMemory(
            "cobblemon:hive_location",
            MoObject()
                .property("x", MoNumber(12.0))
                .property("y", MoNumber(64.0))
                .property("z", MoNumber(-3.0)),
        )

        val result = MolangScripts.execute("cobblemon:wander_around_hive", brain.scope)
        assertNotNull(result)
        val wander = brain.wanderControlMemory
        assertEquals(12.0, wander.members["center_x"]?.asNumber() ?: 0.0)
        assertEquals(64.0, wander.members["center_y"]?.asNumber() ?: 0.0)
        assertEquals(-3.0, wander.members["center_z"]?.asNumber() ?: 0.0)
        assertEquals(2.0, wander.members["vertical_range"]?.asNumber() ?: 0.0)
        assertEquals(32.0, wander.members["horizontal_range"]?.asNumber() ?: 0.0)
        assertEquals(50.0, wander.members["path_cooldown_ticks"]?.asNumber() ?: 0.0)

        assertTrue(brain.hasMemory("cobblemon:hive_location"))
        brain.eraseMemory("cobblemon:hive_location")
        assertFalse(brain.hasMemory("cobblemon:hive_location"))
    }

    @Test
    fun `brain memories expire after their original tick duration`() {
        val entity = MoObject()
        val brain = BehaviourBrain(
            registry = BehaviourRegistry(emptyMap()),
            entity = entity,
            query = MoObject().method("entity") { _, _ -> entity },
            includeAuto = false,
        )
        brain.initialize()
        val result = Molang.executeScript(
            "q.entity.set_uuid_memory('minecraft:angry_at', '11111111-2222-3333-4444-555555555555', 20); return 1;",
            brain.scope,
        )
        assertEquals(1.0, result.asNumber())
        assertTrue(brain.hasMemory("minecraft:angry_at"))
        assertEquals(
            "11111111-2222-3333-4444-555555555555",
            brain.memoryValue("minecraft:angry_at")?.asString(),
        )

        brain.tick(10)
        assertTrue(brain.hasMemory("minecraft:angry_at"), "memory must still exist before expiry")
        brain.tick(20)
        assertFalse(brain.hasMemory("minecraft:angry_at"), "memory must expire at its duration")
        assertNull(brain.memoryValue("minecraft:angry_at"))
    }

    @Test
    fun `brain runs onAdd activity change memory aspects scripts and onRemove undo`() {
        val registry = richRegistry(
            "brain_test" to """
                {
                  "onAdd": ["q.entity.added = true"],
                  "onRemove": ["q.entity.removed = true"],
                  "undo": ["q.entity.undone = true"],
                  "configurations": [
                    {
                      "type": "add_tasks_to_activity",
                      "activity": "idle",
                      "tasksByPriority": {
                        "0": [{"type": "activity_change", "activity": "fight"}]
                      }
                    },
                    {
                      "type": "add_tasks_to_activity",
                      "activity": "fight",
                      "tasksByPriority": {
                        "0": [{
                          "type": "memory_aspect",
                          "memory": "cobblemon:has_nectar",
                          "aspect": "has_nectar",
                          "condition": "q.entity.flag == 1"
                        }],
                        "1": [{
                          "type": "run_script",
                          "script": "q.entity.set_memory_value('ran', 1.0); return 1;"
                        }]
                      }
                    }
                  ]
                }
            """.trimIndent(),
        )
        val entity = MoObject().property("flag", MoNumber(0.0))
        val brain = BehaviourBrain(
            registry = registry,
            entity = entity,
            query = MoObject().method("entity") { _, _ -> entity },
            behaviourIds = listOf("brain_test"),
            includeAuto = false,
        )
        val aspects = mutableListOf<Pair<String, Boolean>>()
        brain.aspectSetter = { aspect, enabled -> aspects.add(aspect to enabled) }
        brain.initialize()
        assertTrue("brain_test" in brain.applied)
        assertEquals(1.0, entity.members["added"]?.asNumber() ?: 0.0, "onAdd script must run during configuration")

        val first = brain.tick(1)
        assertEquals("activity_change", first.task?.name)
        assertTrue(first.switchedActivity)
        assertEquals("fight", first.activity)

        val second = brain.tick(2)
        assertEquals("run_script", second.task?.name)
        assertTrue(brain.hasMemory("cobblemon:ran"), "the run_script task must execute its script")
        assertTrue(aspects.isEmpty(), "memory_aspect is skipped while its condition is false")

        entity.members["flag"] = MoNumber(1.0)
        val third = brain.tick(3)
        assertEquals("memory_aspect", third.task?.name)
        assertEquals(listOf("has_nectar" to false), aspects)
        brain.setMemory("cobblemon:has_nectar", MoNumber(1.0))
        val fourth = brain.tick(4)
        assertEquals("memory_aspect", fourth.task?.name)
        assertEquals(listOf("has_nectar" to false, "has_nectar" to true), aspects)

        brain.shutdown()
        assertEquals(1.0, entity.members["removed"]?.asNumber() ?: 0.0, "onRemove script must run on shutdown")
        assertEquals(1.0, entity.members["undone"]?.asNumber() ?: 0.0, "undo script must run on shutdown")
        assertTrue(brain.currentTasksByActivity.isEmpty(), "shutdown must clear the resolved task graph")
    }

    @Test
    fun `pokemon query executes original species and fox scripts into pickup config`() {
        val registry = BehaviourRegistry.loadFromClasspath()
        val speciesRegistry = SpeciesRegistry.loadFromClasspath()
        val vulpix = PokemonFactory.create(
            speciesRegistry.require("vulpix"),
            level = 20,
            random = kotlin.random.Random(1),
        )
        val state = PokemonQueryState().apply {
            isWild = false
            isInParty = false
            isPastured = true
            pastureConflictEnabled = true
            forcedAspects = vulpix.forcedAspects
        }
        val bundle = PokemonBehaviourFactory.create(
            registry = registry,
            pokemon = vulpix,
            state = state,
            random = java.util.Random(1),
        )

        assertTrue("pokemon_core" in bundle.brain.applied, "auto behaviours: ${bundle.brain.applied}")
        assertTrue("pokemon_owned" in bundle.brain.applied)
        assertTrue("pokemon_non_party" in bundle.brain.applied)
        assertTrue("pokemon_fox" in bundle.brain.applied)
        val config = bundle.entity.members["config"] as MoObject
        assertEquals(1.0, config.members["can_stand_on_powder_snow"]?.asNumber() ?: 0.0)
        assertEquals(1.0, config.members["immune_to_sweet_berry_bush_block"]?.asNumber() ?: 0.0)

        val items = bundle.pickupItems()
        assertTrue(
            items.any { it.item == "minecraft:glass_bottle" && it.pickupPriority == -1 },
            "species items must be copied by apply_species_properties: $items",
        )
        assertTrue(
            items.any {
                it.tag == "minecraft:fox_food" &&
                    it.pickupPriority == 5 &&
                    it.fullnessValue == 2 &&
                    it.onUseEffect == "q.entity.heal(2)"
            },
            "fox food must be created by apply_fox_properties: $items",
        )
        assertTrue(
            items.any { it.condition == "q.item.is_food()" && it.pickupPriority == 4 },
            "regular food must be created by apply_fox_properties: $items",
        )
        assertTrue(
            bundle.brain.resolvedBehaviour.tasksByActivity["idle"].orEmpty()
                .any { it.task.name == "harvest_sweet_berry_bush" },
        )
        bundle.brain.shutdown()
    }
}
