package com.cobblemon.paper.engine.stats

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class StatsTest {
    @Test
    fun `every stat resolves from its showdown id and identifier`() {
        Stats.ALL.forEach { stat ->
            assertEquals(stat, Stats.fromKey(stat.showdownId), "showdown id ${stat.showdownId}")
            assertEquals(stat, Stats.fromIdentifier(stat.identifier), "identifier ${stat.identifier}")
            assertEquals(stat, Stats.fromKey(stat.identifier.toString()), "namespaced ${stat.identifier}")
        }
        Stats.PERMANENT.forEach { stat ->
            assertEquals(stat, Stats.fromKey(stat.identifier.path), "identifier path ${stat.identifier.path}")
        }
    }

    @Test
    fun `legacy and alternative spellings are accepted`() {
        assertEquals(Stats.DEFENCE, Stats.fromKey("defence"))
        assertEquals(Stats.DEFENCE, Stats.fromKey("defense"))
        assertEquals(Stats.DEFENCE, Stats.fromKey("def"))
        assertEquals(Stats.SPECIAL_DEFENCE, Stats.fromKey("special_defence"))
        assertEquals(Stats.SPECIAL_DEFENCE, Stats.fromKey("special_defense"))
        assertEquals(Stats.SPECIAL_DEFENCE, Stats.fromKey("spd"))
        assertEquals(Stats.HP, Stats.fromKey("  HP  "))
        assertNull(Stats.fromKey("not_a_stat"))
    }

    @Test
    fun `copies preserve values and hyper training`() {
        val ivs = IVs().apply {
            this[Stats.HP] = 31
            this[Stats.ATTACK] = 7
            setHyperTrainedIV(Stats.ATTACK, 31)
        }
        val ivCopy = ivs.copy()
        assertEquals(ivs.asMap(), ivCopy.asMap())
        assertEquals(ivs.hyperTrainedIVs, ivCopy.hyperTrainedIVs)

        val evs = EVs().apply {
            add(Stats.HP, 252)
            add(Stats.SPEED, 4)
        }
        val evCopy = evs.copy()
        assertEquals(evs.asMap(), evCopy.asMap())
        assertEquals(evs.total(), evCopy.total())
    }
}
