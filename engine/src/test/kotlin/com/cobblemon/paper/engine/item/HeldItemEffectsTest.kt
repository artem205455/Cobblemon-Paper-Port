package com.cobblemon.paper.engine.item

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.stats.Stat
import com.cobblemon.paper.engine.stats.Stats
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class HeldItemEffectsTest {
    private val baseYield: Map<Stat, Int> = mapOf(
        Stats.HP to 1,
        Stats.SPEED to 2,
    )

    @Test
    fun `power items add eight evs to their stat`() {
        val boosted = HeldItemEffects.boostedEvYield(
            baseYield,
            Identifier.cobblemon("power_anklet"),
        )
        assertEquals(1, boosted[Stats.HP])
        assertEquals(10, boosted[Stats.SPEED])
        assertEquals(
            9,
            HeldItemEffects.boostedEvYield(baseYield, Identifier.cobblemon("power_weight"))[Stats.HP],
        )
        assertEquals(
            baseYield,
            HeldItemEffects.boostedEvYield(baseYield, Identifier.cobblemon("leftovers")),
        )
        assertTrue(HeldItemEffects.boostedEvYield(emptyMap(), Identifier.cobblemon("power_bracer")).isEmpty())
    }

    @Test
    fun `macho brace doubles the ev yield`() {
        val boosted = HeldItemEffects.boostedEvYield(
            baseYield,
            Identifier.cobblemon("macho_brace"),
        )
        assertEquals(2, boosted[Stats.HP])
        assertEquals(4, boosted[Stats.SPEED])
        assertEquals(baseYield, HeldItemEffects.boostedEvYield(baseYield, null))
    }

    @Test
    fun `soothe bell boosts friendship gains and everstone blocks evolution`() {
        val species = SpeciesRegistry.loadFromClasspath()
        val pokemon = PokemonFactory.create(
            species.require("pikachu"),
            level = 10,
            random = Random(1),
        )
        pokemon.friendship = 100
        pokemon.increaseFriendship(10)
        assertEquals(110, pokemon.friendship)

        pokemon.heldItem = Identifier.cobblemon("soothe_bell")
        pokemon.increaseFriendship(10)
        assertEquals(125, pokemon.friendship)
        assertEquals(1.5, HeldItemEffects.friendshipGainMultiplier(pokemon.heldItem), 0.0001)

        assertTrue(HeldItemEffects.preventsEvolution(Identifier.cobblemon("everstone")))
        assertFalse(HeldItemEffects.preventsEvolution(pokemon.heldItem))
    }
}
