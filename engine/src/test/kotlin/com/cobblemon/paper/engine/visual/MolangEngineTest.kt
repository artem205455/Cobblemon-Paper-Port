package com.cobblemon.paper.engine.visual

import com.cobblemon.paper.engine.behaviour.MolangScripts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Random

class MolangEngineTest {
    private fun number(value: Double): MoNumber = MoNumber(value)
    private fun string(value: String): MoString = MoString(value)

    @Test
    fun `executes original species and fox configurer scripts against query objects`() {
        val config = MoObject()
            .property("pickup_items", MoArray())
            .property("can_stand_on_powder_snow", number(0.0))
            .property("immune_to_sweet_berry_bush_block", number(0.0))
            .property("can_path_through_sacc_leaves", number(0.0))

        val speciesPickupItems = MoArray()
        speciesPickupItems.append(
            MoObject()
                .property("item", string("minecraft:glass_bottle"))
                .property("pickup_priority", number(-1.0)),
        )

        val addedPickupItems = mutableListOf<MoValue>()
        val itemInteract = MoObject()
            .property("pickup_items", speciesPickupItems)
            .method("add_pickup_item") { args, _ ->
                args.firstOrNull()?.let(addedPickupItems::add)
                number(0.0)
            }
        val blockInteract = MoObject()
            .method("immune_to_sweet_berry_bush_block") { _, _ -> number(1.0) }
            .method("can_stand_on_powder_snow") { _, _ -> number(1.0) }
            .method("can_path_through_sacc_leaves") { _, _ -> number(1.0) }

        val behaviour = MoObject()
            .property("item_interact", itemInteract)
            .property("block_interact", blockInteract)

        val entity = MoObject()
            .property("config", config)
            .property("behaviour", behaviour)
        val query = MoObject().method("entity") { _, _ -> entity }
        val scope = MolangScope(query = query, random = Random(1))

        val speciesResult = MolangScripts.execute("cobblemon:apply_species_properties", scope)
        assertNotNull(speciesResult)
        assertTrue(config.members["immune_to_sweet_berry_bush_block"] == number(1.0))
        assertTrue(config.members["can_stand_on_powder_snow"] == number(1.0))
        assertTrue(config.members["can_path_through_sacc_leaves"] == number(1.0))
        val fromSpecies = config.members["pickup_items"] as? MoArray
        assertNotNull(fromSpecies)
        assertEquals(1, fromSpecies!!.size())
        val copiedItem = fromSpecies.get(0) as? MoObject
        assertNotNull(copiedItem)
        assertEquals("minecraft:glass_bottle", copiedItem!!.members["item"]?.asString())

        val foxResult = MolangScripts.execute("cobblemon:apply_fox_properties", scope)
        assertNotNull(foxResult)
        val pickupItems = config.members["pickup_items"] as MoArray
        assertEquals(4, pickupItems.size())

        val foxFood = pickupItems.get(1) as MoObject
        assertEquals("minecraft:fox_food", foxFood.members["tag"]?.asString())
        assertEquals(5, foxFood.members["pickup_priority"]?.asNumber()?.toInt())
        assertEquals(2, foxFood.members["fullness_value"]?.asNumber()?.toInt())
        assertEquals("q.entity.heal(2)", foxFood.members["on_use_effect"]?.asString())

        val regularFood = pickupItems.get(2) as MoObject
        assertEquals("q.item.is_food()", regularFood.members["condition"]?.asString())
        assertEquals(4, regularFood.members["pickup_priority"]?.asNumber()?.toInt())
        assertEquals(1, regularFood.members["fullness_value"]?.asNumber()?.toInt())
        assertEquals("q.entity.heal(1)", regularFood.members["on_use_effect"]?.asString())

        val genericItem = pickupItems.get(3) as MoObject
        assertEquals("1", genericItem.members["condition"]?.asString())
        assertEquals(1, genericItem.members["pickup_priority"]?.asNumber()?.toInt())
        assertEquals(0, genericItem.members["fullness_value"]?.asNumber()?.toInt())
        assertEquals(1, addedPickupItems.size)
        assertTrue(addedPickupItems[0] === genericItem)
    }

    @Test
    fun `executes original step sound script with loop ternary return and sound query`() {
        val played = mutableListOf<Triple<String, Double, Double>>()
        val query = MoObject()
            .method("is_standing_on_blocks") { args, _ ->
                val depth = args.getOrNull(0)?.asNumber()?.toInt() ?: -1
                val tag = args.getOrNull(1)?.asString() ?: ""
                if (depth == 1 && tag == "#cobblemon:stepsound/grass") number(1.0) else number(0.0)
            }
        val scope = MolangScope(
            query = query,
            random = Random(7),
            soundPlayer = { path, volume, pitch -> played.add(Triple(path, volume, pitch)) },
        )

        val result = MolangScripts.execute("stepsound_standard_large", scope)
        assertNotNull(result)
        assertEquals(1, played.size, "the original loop must stop at the matching block tag")
        val (path, volume, pitch) = played.single()
        assertEquals("stepsound.grass.standard.large", path)
        assertEquals(1.0, volume, 1e-9)
        assertTrue(pitch in 0.9..1.05, "pitch was $pitch")
        assertTrue(scope.temp["i"]!!.asNumber() >= 1.0, "loop must advance t.i")
    }

    @Test
    fun `executes original home walk task with method calls and conditional block`() {
        val walkedTo = mutableListOf<Triple<Double, Double, Double>>()
        val config = MoObject()
            .property("home_x", number(10.0))
            .property("home_y", number(64.0))
            .property("home_z", number(-5.0))
            .property("home_radius", number(32.0))
        val world = MoObject().property("game_time", number(40.0))
        val entity = MoObject()
            .property("config", config)
            .property("world", world)
            .method("is_doing_activity") { args, _ ->
                number(if (args.firstOrNull()?.asString() == "idle") 1.0 else 0.0)
            }
            .method("has_walk_target") { _, _ -> number(0.0) }
            .method("distance_to_pos") { _, _ -> number(50.0) }
            .method("walk_to") { args, _ ->
                walkedTo.add(
                    Triple(
                        args.getOrNull(0)?.asNumber() ?: 0.0,
                        args.getOrNull(1)?.asNumber() ?: 0.0,
                        args.getOrNull(2)?.asNumber() ?: 0.0,
                    ),
                )
                number(1.0)
            }
        val scope = MolangScope(
            query = MoObject().method("entity") { _, _ -> entity },
            random = Random(3),
        )

        MolangScripts.execute("home_walk_task", scope)
        assertEquals(1.0, scope.temp["should_run"]?.asNumber() ?: 0.0)
        assertEquals(1.0, scope.temp["is_too_far_from_home"]?.asNumber() ?: 0.0)
        assertEquals(listOf(Triple(10.0, 64.0, -5.0)), walkedTo)
    }

    @Test
    fun `supports loops break continue arrays strings and standard functions`() {
        val scope = MolangScope(random = Random(5))
        val sum = Molang.executeScript(
            """
            t.sum = 0;
            t.i = 0;
            loop(5, {
                t.i += 1;
                t.i == 2 ? continue;
                t.i == 4 ? break;
                t.sum += t.i;
            });
            return t.sum;
            """.trimIndent(),
            scope,
        )
        assertEquals(4.0, sum.asNumber())

        val result = Molang.executeScript(
            """
            t.array = q.array(1, 2);
            q.append(t.array, 3);
            q.insert(t.array, 1, 9);
            q.delete(t.array, 0);
            t.text = replace('hello_world', '_', ' ');
            t.upper = to_upper(t.text);
            t.parts = split_string('a,b,c', ',');
            return string_length(t.upper) + q.length(t.array) + q.length(t.parts) + is_included(t.text, 'world') + to_number('7');
            """.trimIndent(),
            scope,
        )
        // 11 (HELLO WORLD) + 3 (array after insert/delete) + 3 (parts) + 1 + 7 = 25
        assertEquals(25.0, result.asNumber())
        assertEquals("HELLO WORLD", scope.temp["upper"]?.asString())
        assertEquals(3, (scope.temp["parts"] as MoArray).size())
    }

    @Test
    fun `keeps legacy flat variable aliases working for animations and snowstorm`() {
        val variables = linkedMapOf("q.anim_time" to 2.0, "variable.radius" to 0.6, "x" to 2.0)
        assertEquals(5.0, Molang.eval("q.anim_time*2+1", variables), 1e-9)
        assertEquals(0.6, Molang.eval("v.radius", variables), 1e-9)
        assertEquals(1.0, Molang.eval("q.length(x) > 0", variables), 1e-9)
        val mutable = linkedMapOf<String, Double>()
        Molang.execute("v.a = 2; v.a *= 3; variable.radius = v.a + 1;", mutable)
        assertEquals(7.0, Molang.eval("v.radius", mutable), 1e-9)
        assertEquals(7.0, mutable["variable.radius"])
    }
}
