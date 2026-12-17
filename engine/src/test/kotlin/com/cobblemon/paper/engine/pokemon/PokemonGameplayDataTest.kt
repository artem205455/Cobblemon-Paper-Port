package com.cobblemon.paper.engine.pokemon

import com.cobblemon.paper.engine.TestFixtures
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.PokemonJsonCodec
import com.cobblemon.paper.engine.data.SpeciesRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PokemonGameplayDataTest {
    private val speciesRegistry = SpeciesRegistry.loadFromClasspath()
    private val codec = PokemonJsonCodec(speciesRegistry)

    @Test
    fun `new gameplay fields round trip through the canonical codec`() {
        val pikachu = TestFixtures.pokemon(
            speciesRegistry.require("pikachu"),
            level = 25,
            moves = listOf("thunderbolt", "quickattack"),
        )
        pikachu.ability = Identifier.cobblemon("lightningrod")
        pikachu.teraType = Identifier.cobblemon("electric")
        pikachu.dmaxLevel = 3
        pikachu.gmaxFactor = true
        pikachu.tradeable = false
        pikachu.marks += "alpha_mark"
        pikachu.aspects += "partner-cap"
        pikachu.cosmeticItem = Identifier.cobblemon("silk_scarf")
        pikachu.heldItemVisible = false
        pikachu.statusTimer = 2

        val encoded = codec.encode(pikachu)
        val decoded = codec.decode(encoded)

        assertEquals(pikachu.ability, decoded.ability)
        assertEquals(pikachu.teraType, decoded.teraType)
        assertEquals(pikachu.dmaxLevel, decoded.dmaxLevel)
        assertEquals(pikachu.gmaxFactor, decoded.gmaxFactor)
        assertEquals(pikachu.tradeable, decoded.tradeable)
        assertEquals(pikachu.marks, decoded.marks)
        assertEquals(pikachu.aspects, decoded.aspects)
        assertEquals(pikachu.cosmeticItem, decoded.cosmeticItem)
        assertEquals(pikachu.heldItemVisible, decoded.heldItemVisible)
        assertEquals(pikachu.statusTimer, decoded.statusTimer)
        assertEquals(encoded, codec.encode(decoded))
    }

    @Test
    fun `learn move enforces four moves and forgetting frees a slot`() {
        val pokemon = TestFixtures.pokemon(
            speciesRegistry.require("pikachu"),
            level = 30,
            moves = listOf("thunderbolt", "quickattack"),
        )
        assertTrue(pokemon.learnMove(Identifier.cobblemon("irontail"), 15))
        assertTrue(pokemon.learnMove(Identifier.cobblemon("thunder"), 10))
        assertFalse(pokemon.learnMove(Identifier.cobblemon("surf"), 15))
        assertFalse(pokemon.learnMove(Identifier.cobblemon("thunderbolt"), 15))
        assertTrue(pokemon.forgetMove(Identifier.cobblemon("quickattack")))
        assertTrue(pokemon.learnMove(Identifier.cobblemon("surf"), 15))
        assertEquals(4, pokemon.moves.size)
        assertTrue(pokemon.hasMove(Identifier.cobblemon("surf")))

        pokemon.moves.forEach { it.pp = 0 }
        pokemon.restorePp()
        assertTrue(pokemon.moves.all { it.pp == it.maxPp && it.pp > 0 })
    }

    @Test
    fun `factory creates ability and level appropriate moves`() {
        val pikachuSpecies = speciesRegistry.require("pikachu")
        val pokemon = PokemonFactory.create(pikachuSpecies, level = 50)

        assertEquals(Identifier.cobblemon("static"), pokemon.ability)
        assertEquals(4, pokemon.moves.size)
        assertTrue(pokemon.moves.any { it.move == Identifier.cobblemon("thunderbolt") })
        assertNotNull(pokemon.moves.firstOrNull { it.maxPp > 0 })

        val evolved = TestFixtures.pokemon(pikachuSpecies, level = 30, moves = listOf("thunderbolt"))
        val raichu = speciesRegistry.require("raichu")
        val oldMaxHealth = evolved.maxHealth
        val oldHealth = evolved.currentHealth
        evolved.evolveTo(raichu, raichu.standardForm)
        assertEquals(raichu.id, evolved.species.id)
        assertTrue(evolved.maxHealth >= 1)
        assertTrue(evolved.currentHealth in 0..evolved.maxHealth)
        assertEquals(Identifier.cobblemon("static"), evolved.ability)
        assertTrue(oldMaxHealth >= 1 && oldHealth >= 0)
    }
}
