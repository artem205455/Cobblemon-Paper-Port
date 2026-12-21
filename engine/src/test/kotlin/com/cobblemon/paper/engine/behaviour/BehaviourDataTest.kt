package com.cobblemon.paper.engine.behaviour

import com.cobblemon.paper.engine.visual.Molang
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BehaviourDataTest {
    private fun registry(): BehaviourRegistry = BehaviourRegistry.loadFromClasspath()

    private fun ownedVariables(): MutableMap<String, Double> = linkedMapOf(
        "q.entity.is_wild" to 0.0,
        "q.entity.is_in_party" to 1.0,
        "q.entity.is_pastured" to 1.0,
        "q.entity.pasture_conflict_enabled" to 1.0,
        "q.entity.behaviour.resting.will_sleep_on_bed" to 1.0,
        "q.entity.behaviour.combat.will_defend_owner" to 1.0,
    )

    @Test
    fun `loads original behavior definitions and molang scripts from the jar`() {
        val registry = registry()
        assertTrue(registry.size() >= 20, "expected original behavior files, found ${registry.size()}")
        assertNotNull(registry["pokemon_owned"])
        assertNotNull(registry["pokemon_non_party"])
        assertNotNull(registry["pokemon_fox"])
        assertNotNull(registry["pokemon_bee"])
        assertNotNull(registry["defend_owner"])
        assertTrue(MolangScripts.count() >= 1, "expected original MoLang scripts in the JAR")
        assertNotNull(MolangScripts.get("pokemon/configurers/apply_fox_properties"))
        val foxScript = MolangScripts.get("pokemon/configurers/apply_fox_properties")
        assertTrue(foxScript?.contains("create_pickup_item") == true)
    }

    @Test
    fun `parses original configuration tasks and conditional object tasks`() {
        val registry = registry()
        val fox = registry["pokemon_fox"]
        assertNotNull(fox)
        assertEquals("cobblemon:pokemon", fox!!.raw.stringValueForTest("entityType"))
        val script = fox.configurations.firstOrNull { it.type == "script" }
        assertNotNull(script)
        assertEquals(listOf("cobblemon:apply_fox_properties"), script!!.script)
        val idle = fox.configurations.firstOrNull { it.type == "add_tasks_to_activity" }
        assertNotNull(idle)
        assertEquals("!q.entity.is_in_party", idle!!.condition)
        assertEquals(
            listOf("harvest_sweet_berry_bush", "move_to_sweet_berry_bush", "stop_moving_to_sweet_berry_bush"),
            idle.tasksByPriority[1]?.map { it.name },
        )
        val bee = registry["pokemon_bee"]
        assertNotNull(bee)
        assertTrue(bee!!.onAdd.any { it.contains("set_pathfinding_malus") })
        val pollination = bee.configurations.firstOrNull {
            it.activity?.contains("pokemon_pollination") == true
        }
        assertNotNull(pollination)
        val activityChange = pollination!!.tasksByPriority[0]?.firstOrNull {
            it.name == "activity_change"
        }
        assertNotNull(activityChange)
        assertEquals("minecraft:idle", activityChange!!.fields["activity"])
        assertTrue(activityChange.condition?.contains("q.entity.lacks_memory_value") == true)
    }

    @Test
    fun `resolves owned auto behaviours into the original brain task graph`() {
        val registry = registry()
        val resolved = registry.resolve(listOf("pokemon_owned"), ownedVariables())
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
        assertTrue("switch_to_sleep_on_trainer_bed" in idle, "idle tasks: $idle")
        val sleep = resolved.tasksByActivity["pokemon_sleep_on_trainer_bed"].orEmpty().map { it.task.name }
        assertTrue("sleep_if_on_trainer_bed" in sleep, "sleep tasks: $sleep")
        assertTrue("nearest_visible_attacker" in resolved.memories, "memories: ${resolved.memories}")
        assertTrue("pokemon_owner_under_attack" in resolved.sensors, "sensors: ${resolved.sensors}")
        val moveToOwner = resolved.tasksByActivity["idle"].orEmpty()
            .first { it.task.name == "move_to_owner" }
        assertEquals("q.entity.is_in_party ? 32 : 99999", moveToOwner.task.fields["teleportDistance"])
    }

    @Test
    fun `wild auto conditions disable owned only behaviours`() {
        val registry = registry()
        val wild = registry.resolve(
            listOf("pokemon_owned"),
            linkedMapOf("q.entity.is_wild" to 1.0),
        )
        assertTrue(wild.tasksByActivity.isEmpty(), "wild owned tasks: ${wild.tasksByActivity}")
        assertTrue(wild.memories.isEmpty())
        val nonParty = registry.resolve(
            listOf("pokemon_non_party"),
            linkedMapOf(
                "q.entity.is_wild" to 1.0,
                "q.entity.is_in_party" to 0.0,
                "q.entity.is_alpha" to 0.0,
                "q.entity.behaviour.moving.walk.can_walk" to 1.0,
                "q.entity.behaviour.moving.fly.can_fly" to 0.0,
                "q.entity.behaviour.moving.swim.can_swim_in_water" to 0.0,
                "q.entity.behaviour.moving.swim.avoids_water" to 0.0,
                "q.entity.behaviour.moving.walk.avoids_land" to 0.0,
                "q.entity.behaviour.combat.will_flee" to 0.0,
                "q.entity.behaviour.combat.will_defend_self" to 0.0,
                "q.entity.config.pickup_items" to 1.0,
            ),
        )
        assertTrue("wanders" in nonParty.appliedBehaviours)
        assertTrue(nonParty.tasksByActivity["idle"].orEmpty().any { it.task.name == "move_to_item" })
    }

    @Test
    fun `auto behaviour detection follows original behavior folders`() {
        val registry = registry()
        val autos = registry.autoBehaviours("cobblemon:pokemon")
        val names = autos.map { it.id.path }.toSet()
        assertTrue("pokemon_owned" in names, "auto behaviours: $names")
        assertTrue("pokemon_non_party" in names, "auto behaviours: $names")
        assertTrue("pokemon_core" in names, "auto behaviours: $names")
        assertFalse(autos.any { it.id.path == "defend_owner" })
        assertTrue(registry.all().any { it.raw.stringValueForTest("entityType") == "cobblemon:npc" })
    }

    @Test
    fun `resolves fox and bee script tasks and original molang conditions`() {
        val registry = registry()
        val fox = registry.resolve(
            listOf("pokemon_fox"),
            linkedMapOf("q.entity.is_in_party" to 0.0),
        )
        assertTrue("cobblemon:apply_fox_properties" in fox.scripts, "scripts: ${fox.scripts}")
        assertTrue(
            fox.tasksByActivity["idle"].orEmpty().any { it.task.name == "harvest_sweet_berry_bush" },
            "fox idle tasks: ${fox.tasksByActivity}",
        )
        val bee = registry.resolve(
            listOf("pokemon_bee"),
            linkedMapOf(
                "q.entity.is_in_party" to 0.0,
                "q.entity.is_wild" to 1.0,
                "q.entity.lacks_memory_value" to 1.0,
                "q.entity.has_memory_value" to 0.0,
                "q.entity.biome.is_in" to 1.0,
                "q.entity.world.time_of_day" to 6000.0,
                "q.entity.world.is_raining" to 0.0,
            ),
        )
        assertTrue("cobblemon:apply_bee_properties" in bee.scripts, "scripts: ${bee.scripts}")
        assertTrue(
            bee.tasksByActivity["core"].orEmpty().any { it.task.name == "memory_aspect" },
            "bee core tasks: ${bee.tasksByActivity}",
        )
        assertTrue(
            bee.tasksByActivity["idle"].orEmpty().any { it.task.name == "run_script" },
            "bee idle tasks: ${bee.tasksByActivity}",
        )
    }

    @Test
    fun `molang evaluator supports comparison, ternary, random and length calls`() {
        assertEquals(1.0, Molang.eval("q.entity.is_in_party ? true : false", mapOf("q.entity.is_in_party" to 1.0)), 1e-9)
        assertEquals(0.0, Molang.eval("q.entity.is_in_party ? true : false", mapOf("q.entity.is_in_party" to 0.0)), 1e-9)
        assertEquals(1.0, Molang.eval("!q.entity.is_wild && q.length(x) > 0", mapOf("q.entity.is_wild" to 0.0, "x" to 2.0)), 1e-9)
        assertEquals(1.0, Molang.eval("math.random(0, 1) <= 1", emptyMap()), 1e-9)
        assertEquals(0.0, Molang.eval("q.entity.distance_to_owner < 40", mapOf("q.entity.distance_to_owner" to 50.0)), 1e-9)
        assertEquals(1.0, Molang.eval("q.entity.is_alpha && (q.entity.level >= 20)", mapOf("q.entity.is_alpha" to 1.0, "q.entity.level" to 25.0)), 1e-9)
    }
}

private fun com.google.gson.JsonObject.stringValueForTest(name: String): String? =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
