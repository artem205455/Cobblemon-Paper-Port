package com.cobblemon.paper.engine.loot

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class DropTableTest {
    @Test
    fun `original species drops parse`() {
        val species = SpeciesRegistry.loadFromClasspath()
        val pikachu = species.require("pikachu")
        val drops = pikachu.standardForm.drops
        assertEquals(3, drops.amount)
        val items = drops.entries.map { it.item.path }.toSet()
        assertTrue(items.containsAll(setOf("light_ball", "thunder_stone", "oran_berry")))
        val lightBall = drops.entries.first { it.item.path == "light_ball" }
        assertEquals(5.0, lightBall.percentage, 0.0001)
        assertEquals(1..1, lightBall.quantity)
    }

    @Test
    fun `drop table rolls obey percentages and quantities`() {
        val table = DropTable(
            amount = 2,
            entries = listOf(
                DropEntry(Identifier.cobblemon("always"), 100.0, 1..2),
                DropEntry(Identifier.cobblemon("never"), 0.0, 1..1),
                DropEntry(Identifier.cobblemon("half"), 50.0, 1..1),
            ),
        )
        val always = mutableListOf<Int>()
        var never = 0
        var half = 0
        repeat(100) { seed ->
            for ((item, quantity) in table.roll(Random(seed))) {
                when (item.path) {
                    "always" -> always.add(quantity)
                    "never" -> never += quantity
                    "half" -> half += quantity
                }
            }
        }
        assertEquals(200, always.size)
        assertTrue(always.all { it in 1..2 })
        assertEquals(0, never)
        assertTrue(half in 50..150, "Expected about 100 half drops, got $half")
        assertTrue(DropTable.EMPTY.roll(Random(1)).isEmpty())
    }
}
