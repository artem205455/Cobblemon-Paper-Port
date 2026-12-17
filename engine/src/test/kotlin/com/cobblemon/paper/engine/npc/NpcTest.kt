package com.cobblemon.paper.engine.npc

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.stats.Natures
import com.cobblemon.paper.engine.stats.Stats
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.random.Random

class NpcTest {
    companion object {
        private lateinit var species: SpeciesRegistry
        private lateinit var npcs: NpcRegistry

        @JvmStatic
        @BeforeAll
        fun load() {
            species = SpeciesRegistry.loadFromClasspath()
            npcs = NpcRegistry.loadFromClasspath()
        }
    }

    @Test
    fun `standard npc party parses original pokemon properties`() {
        assertEquals(4, npcs.size)
        assertEquals(1, npcs.presetSize)
        val standard = npcs.get("standard")
        assertNotNull(standard, "standard NPC must load")
        assertEquals(5, standard!!.skill)
        assertTrue(standard.canChallenge)
        assertTrue(standard.names.contains("Red"))
        assertEquals(4, standard.names.size)

        val party = standard.buildParty(species, Random(1))
        assertEquals(6, party.size)
        val spiritomb = party.first()
        assertEquals("spiritomb", spiritomb.species.id.path)
        assertEquals(100, spiritomb.level)
        assertEquals("pressure", spiritomb.abilityShowdownId)
        assertEquals(Natures.JOLLY, spiritomb.nature)
        assertEquals(Identifier.cobblemon("sitrus_berry"), spiritomb.heldItem)
        assertEquals(Identifier.cobblemon("master_ball"), spiritomb.caughtBall)
        assertEquals(
            listOf("darkpulse", "shadowball", "willowisp", "suckerpunch"),
            spiritomb.moves.map { it.move.path },
        )
        assertTrue(Stats.PERMANENT.all { (spiritomb.ivs[it] ?: 0) == 31 })
        assertEquals(252, spiritomb.evs[Stats.HP])
        assertEquals(252, spiritomb.evs[Stats.SPECIAL_ATTACK])
        assertEquals(6, spiritomb.evs[Stats.SPEED])
        assertTrue(party.all { it.currentHealth == it.maxHealth })
        assertTrue(party.all { it.level == 100 })

        val porygonz = party[1]
        assertEquals("porygonz", porygonz.species.id.path)
        assertEquals("adaptability", porygonz.abilityShowdownId)
        assertEquals(Natures.TIMID, porygonz.nature)
        assertEquals(Identifier.cobblemon("life_orb"), porygonz.heldItem)
        assertEquals(Identifier.cobblemon("great_ball"), porygonz.caughtBall)
    }

    @Test
    fun `npc pool preset respects party size levels and pool entries`() {
        val preset = npcs.preset("battler_test")
        assertNotNull(preset, "battler_test preset must load")
        val pool = preset!!.party as TrainerParty.Pool
        assertEquals(4, pool.minPokemon)
        assertEquals(6, pool.maxPokemon)
        assertTrue(pool.isStatic)
        assertEquals(9, pool.entries.size)
        val allowed = pool.entries.map { it.pokemon }.toSet()
        for (seed in 1..20) {
            val party = preset.buildParty(species, Random(seed))
            assertTrue(party.size in 4..6, "Party size ${party.size} outside 4..6")
            assertTrue(party.all { it.species.id.path in allowed })
            assertTrue(party.all { it.level in 1..15 }, "Level outside the original pool range")
        }
        val kitchenSink = npcs.get("kitchen_sink")
        assertNotNull(kitchenSink)
        assertTrue(kitchenSink!!.buildParty(species, Random(1)).isEmpty())
    }
}
