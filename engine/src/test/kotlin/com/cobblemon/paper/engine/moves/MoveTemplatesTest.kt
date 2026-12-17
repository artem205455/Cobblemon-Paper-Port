package com.cobblemon.paper.engine.moves

import com.cobblemon.paper.engine.abilities.Abilities
import com.cobblemon.paper.engine.abilities.AbilityPool
import com.cobblemon.paper.engine.abilities.AbilityTemplate
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.item.HeldItemProvider
import com.cobblemon.paper.engine.item.HeldItemTemplate
import com.cobblemon.paper.engine.pokemon.Learnset
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class MoveTemplatesTest {
    private fun json(text: String) = JsonParser.parseString(text).asJsonObject

    @Test
    fun `parse move template from showdown json`() {
        val move = MoveTemplate.fromShowdownJson(
            json(
                """
                {"id":"thundershock","name":"Thunder Shock","num":84,"type":"Electric",
                 "category":"Special","basePower":40,"accuracy":100,"pp":30,"priority":1,
                 "critRatio":1.5,"target":"normal","secondaries":[{"chance":10},{"chance":5}]}
                """.trimIndent()
            )
        )
        assertNotNull(move)
        move!!
        assertEquals("thundershock", move.name)
        assertEquals("Thunder Shock", move.displayName)
        assertEquals(84, move.num)
        assertEquals(Identifier.cobblemon("electric"), move.elementalType)
        assertEquals(DamageCategory.SPECIAL, move.damageCategory)
        assertEquals(40.0, move.power)
        assertEquals(100.0, move.accuracy)
        assertEquals(30, move.pp)
        assertEquals(1, move.priority)
        assertEquals(1.5, move.critRatio)
        assertEquals(MoveTarget.normal, move.target)
        assertEquals(listOf(10.0, 5.0), move.effectChances)
        assertNull(MoveTemplate.fromShowdownJson(json("""{"name":"broken"}""")))
    }

    @Test
    fun `ability pool handles standard and hidden abilities`() {
        val pool = AbilityPool(listOf("static", "h:lightningrod"))
        assertEquals(listOf("static"), pool.standard.map { it.showdownId })
        assertEquals(listOf("lightningrod"), pool.hidden.map { it.showdownId })
        assertTrue(pool.contains("Static"))
        assertTrue(pool.isHidden("lightningrod"))
        assertEquals("static", pool.getRandom(Random(1), includeHidden = false)?.showdownId)
        assertTrue(
            pool.getRandom(Random(1), includeHidden = true)?.showdownId in setOf("static", "lightningrod"),
        )
        assertEquals(
            "drought",
            AbilityPool(listOf("h:drought")).getRandom(Random(1), includeHidden = true)?.showdownId,
        )
        assertNull(AbilityPool.EMPTY.getRandom(Random(1)))

        val parsed = AbilityTemplate.fromShowdownJson(json("""{"id":"static","name":"Static"}"""))
        assertEquals("static", parsed?.showdownId)
        Abilities.replaceAll(listOf(AbilityTemplate("static")))
        assertEquals("static", Abilities.getOrException("Static").showdownId)
        assertEquals("dummy", Abilities.getOrDummy("missing").showdownId)
        Abilities.clear()
    }

    @Test
    fun `held items parse and map to showdown ids`() {
        val item = HeldItemTemplate.fromShowdownJson(
            json("""{"id":"leftovers","name":"Leftovers","num":234}""")
        )
        assertNotNull(item)
        item!!
        assertEquals("leftovers", item.showdownId)
        assertEquals("Leftovers", item.name)
        assertEquals(Identifier.cobblemon("leftovers"), item.id)
        assertEquals(
            "razorclaw",
            HeldItemProvider.showdownId(Identifier.cobblemon("razor_claw")),
        )
        assertEquals(
            Identifier.cobblemon("razorclaw"),
            HeldItemProvider.cobblemonIdentifier("Razor Claw"),
        )
        assertNull(HeldItemProvider.showdownId(null))
        assertNull(HeldItemTemplate.fromShowdownJson(json("""{"name":"no id"}""")))
    }

    @Test
    fun `moveset builder picks latest four level up moves`() {
        fun template(name: String, pp: Int) = MoveTemplate(
            name = name,
            num = 1,
            elementalType = Identifier.cobblemon("normal"),
            damageCategory = DamageCategory.PHYSICAL,
            power = 40.0,
            target = MoveTarget.normal,
            accuracy = 100.0,
            pp = pp,
            priority = 0,
        )
        val registry = mapOf(
            "tackle" to template("tackle", 35),
            "thundershock" to template("thundershock", 30),
            "quickattack" to template("quickattack", 30),
            "spark" to template("spark", 20),
            "agility" to template("agility", 30),
        )
        val learnset = Learnset(
            listOf(
                "1:tackle",
                "5:thundershock",
                "10:quickattack",
                "15:spark",
                "20:agility",
                "25:unknown_move",
            )
        )
        val atSixteen = MoveSetBuilder.build(learnset, 16) { registry[it] }
        assertEquals(
            listOf("tackle", "thundershock", "quickattack", "spark"),
            atSixteen.map { it.move.path },
        )
        assertEquals(35, atSixteen.first().pp)
        assertEquals(35, atSixteen.first().maxPp)
        val atTwentyFive = MoveSetBuilder.build(learnset, 25) { registry[it] }
        assertEquals(
            listOf("thundershock", "quickattack", "spark", "agility"),
            atTwentyFive.map { it.move.path },
        )
        assertTrue(MoveSetBuilder.build(Learnset(), 50) { registry[it] }.isEmpty())
    }
}
