package com.cobblemon.paper.engine.behaviour

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SaccharineLeafRulesTest {
    @Test
    fun `ambient honey drip and destroy amounts follow the original age rates`() {
        assertEquals(0.0, SaccharineLeafRules.dripChancePerTick(0), 1e-9)
        assertEquals(0.025, SaccharineLeafRules.dripChancePerTick(1), 1e-9)
        assertEquals(0.05, SaccharineLeafRules.dripChancePerTick(2), 1e-9)
        assertEquals(0, SaccharineLeafRules.destroyParticleAmount(0))
        assertEquals(10, SaccharineLeafRules.destroyParticleAmount(1))
        assertEquals(30, SaccharineLeafRules.destroyParticleAmount(2))
    }

    @Test
    fun `waterlogging resets honey and reports destroy particles`() {
        val honey = SaccharineLeafRules.waterlogged(2)
        assertTrue(honey.first)
        assertEquals(0, honey.second)
        val empty = SaccharineLeafRules.waterlogged(0)
        assertFalse(empty.first)
        assertEquals(0, empty.second)
    }

    @Test
    fun `random tick transfers one honey level to the first leaf block below`() {
        val transfer = SaccharineLeafRules.findTransfer(2, listOf(null, null, 1))
        assertNotNull(transfer)
        assertEquals(1, transfer!!.newAge)
        assertEquals(2, transfer.belowAge)
        assertEquals(0, transfer.belowLeafIndex)
        assertNull(SaccharineLeafRules.findTransfer(0, listOf(0)))
        assertNull(SaccharineLeafRules.findTransfer(2, listOf(2)), "full leaves stop the scan")
        assertNull(SaccharineLeafRules.findTransfer(2, listOf(null, -1)), "non-leaf block stops the scan")
        assertNull(SaccharineLeafRules.findTransfer(1, listOf(null, null, null, null, null, null, null, null, null, null)))
        val secondLeaf = SaccharineLeafRules.findTransfer(1, listOf(null, 0, 1))
        assertNotNull(secondLeaf)
        assertEquals(0, secondLeaf!!.newAge)
        assertEquals(1, secondLeaf.belowAge)
        assertEquals(0, secondLeaf.belowLeafIndex)
    }
}
