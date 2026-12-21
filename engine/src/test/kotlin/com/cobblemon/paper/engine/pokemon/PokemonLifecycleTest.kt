package com.cobblemon.paper.engine.pokemon

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.experience.ExperienceGroup
import com.cobblemon.paper.engine.stats.Stats
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PokemonLifecycleTest {
    private fun species(
        id: String = "testmon",
        weight: Float = 15F,
        speed: Int = 60,
    ): Species = Species(
        id = Identifier.cobblemon(id),
        name = id,
        nationalPokedexNumber = 1,
        implemented = true,
        primaryType = Identifier.cobblemon("normal"),
        secondaryType = null,
        maleRatio = 0.5F,
        baseStats = Stats.PERMANENT.associateWith { 80 }.toMutableMap().apply {
            this[Stats.SPEED] = speed
        },
        evYield = emptyMap(),
        baseExperienceYield = 64,
        experienceGroup = ExperienceGroup.MEDIUM_FAST,
        catchRate = 45,
        eggCycles = 20,
        baseFriendship = 70,
        baseScale = 1F,
        height = 1F,
        weight = weight,
        hitbox = Hitbox(),
        abilities = emptyList(),
        moves = Learnset(),
        eggGroups = emptySet(),
        labels = emptySet(),
        pokedex = emptyList(),
        aspects = emptySet(),
    )

    private fun pokemon(
        weight: Float = 15F,
        speed: Int = 60,
        moves: MutableList<MoveSlot> = mutableListOf(),
    ): Pokemon {
        val created = Pokemon(
            species = species(weight = weight, speed = speed),
            level = 20,
            moves = moves,
        )
        created.heal()
        return created
    }

    @Test
    fun `fullness follows the original grass knot weight table`() {
        val pokemon = pokemon()
        assertEquals(0, pokemon.getGrassKnotPower(0.05))
        assertEquals(20, pokemon.getGrassKnotPower(0.1))
        assertEquals(20, pokemon.getGrassKnotPower(21.8))
        assertEquals(40, pokemon.getGrassKnotPower(21.9))
        assertEquals(40, pokemon.getGrassKnotPower(54.9))
        assertEquals(60, pokemon.getGrassKnotPower(55.0))
        assertEquals(60, pokemon.getGrassKnotPower(110.1))
        assertEquals(80, pokemon.getGrassKnotPower(110.2))
        assertEquals(80, pokemon.getGrassKnotPower(220.3))
        assertEquals(100, pokemon.getGrassKnotPower(220.4))
        assertEquals(100, pokemon.getGrassKnotPower(440.8))
        assertEquals(120, pokemon.getGrassKnotPower(440.9))
        val expectedMax = (pokemon.getGrassKnotPower(pokemon.species.weight.toDouble()) / 10 / 2) + 1
        assertEquals(expectedMax, pokemon.getMaxFullness())
        assertEquals(2, pokemon.getMaxFullness())
    }

    @Test
    fun `feeding fills clamps resets metabolism at first point and stops when full`() {
        val pokemon = pokemon(weight = 15F)
        pokemon.metabolismCycle = 500
        pokemon.feedPokemon(1, playSound = false)
        assertEquals(1, pokemon.currentFullness)
        assertEquals(0, pokemon.metabolismCycle, "the first fullness point resets metabolism")
        assertFalse(pokemon.isFull())
        pokemon.feedPokemon(10, playSound = false)
        assertEquals(2, pokemon.currentFullness)
        assertTrue(pokemon.isFull())
        pokemon.loseFullness(1)
        assertEquals(1, pokemon.currentFullness)
        pokemon.feedPokemon(1, playSound = false)
        assertEquals(2, pokemon.currentFullness)
        pokemon.loseFullness(99)
        assertEquals(0, pokemon.currentFullness)
        pokemon.feedPokemon(-5, playSound = false)
        assertEquals(0, pokemon.currentFullness)
    }

    @Test
    fun `metabolism rate follows original speed and base stat total formula`() {
        val pokemon = pokemon(speed = 60)
        val speed = pokemon.species.baseStats.getValue(Stats.SPEED)
        val total = pokemon.species.baseStats.values.sum()
        val expectedSeconds = ((20.0 - ((speed.toDouble() / total.toDouble()) * 20.0) * 4.0) * 60.0).toInt()
        assertEquals(expectedSeconds * 20, pokemon.getMetabolismRate())
        assertTrue(pokemon.getMetabolismRate() > 0)

        val rate = pokemon.getMetabolismRate()
        pokemon.currentFullness = 2
        pokemon.metabolismCycle = rate - 2
        pokemon.tickMetabolism(1)
        assertEquals(2, pokemon.currentFullness)
        assertEquals(rate - 1, pokemon.metabolismCycle)
        pokemon.tickMetabolism(1)
        assertEquals(1, pokemon.currentFullness, "reaching the rate loses exactly one fullness")
        assertEquals(0, pokemon.metabolismCycle)
        pokemon.metabolismCycle = 0
        pokemon.tickMetabolism(0)
        assertEquals(1, pokemon.metabolismCycle, "zero elapsed ticks still advances by one")
    }

    @Test
    fun `interaction cooldowns count down expire and can be reset`() {
        val pokemon = pokemon()
        pokemon.interactionCooldowns["cobblemon:feed"] = 100
        pokemon.interactionCooldowns["minecraft:shear"] = 40
        assertTrue(pokemon.isOnInteractionCooldown("cobblemon:feed"))
        assertTrue(pokemon.isOnInteractionCooldown(Identifier.cobblemon("feed")))
        assertFalse(pokemon.isOnInteractionCooldown("cobblemon:other"))

        pokemon.tickInteractionCooldown(30)
        assertEquals(70, pokemon.interactionCooldowns["cobblemon:feed"])
        assertEquals(10, pokemon.interactionCooldowns["minecraft:shear"])
        pokemon.tickInteractionCooldown(10)
        assertFalse("minecraft:shear" in pokemon.interactionCooldowns)
        assertTrue(pokemon.isOnInteractionCooldown("cobblemon:feed"))

        pokemon.resetInteractionCooldown(Identifier.cobblemon("feed"))
        assertFalse(pokemon.isOnInteractionCooldown("cobblemon:feed"))
        pokemon.interactionCooldowns["cobblemon:feed"] = 5
        pokemon.tickInteractionCooldown(0)
        assertEquals(4, pokemon.interactionCooldowns["cobblemon:feed"])
    }

    @Test
    fun `fainting sets recovery timer resets recoil and damage progress`() {
        val moves = mutableListOf(
            MoveSlot(Identifier.cobblemon("thunderbolt"), 10, 15),
            MoveSlot(Identifier.cobblemon("quick_attack"), 30, 30),
        )
        val pokemon = pokemon(moves = moves)
        pokemon.addEvolutionProgress("recoil", 10)
        pokemon.addEvolutionProgress("damage_taken", 20)
        pokemon.addEvolutionProgress("use_move:thunderbolt", 3)
        val friendshipBefore = pokemon.friendship

        pokemon.status = "PARALYZED"
        pokemon.currentHealth = 0
        assertTrue(pokemon.isFainted)
        assertNull(pokemon.status, "fainting clears the status condition")
        assertEquals(friendshipBefore - 1, pokemon.friendship)
        assertEquals(Pokemon.DEFAULT_FAINT_TIMER, pokemon.faintedTimer)
        assertEquals(0, pokemon.evolutionProgress("recoil"))
        assertEquals(0, pokemon.evolutionProgress("damage_taken"))
        assertEquals(3, pokemon.evolutionProgress("use_move:thunderbolt"))
        assertFalse(pokemon.canBeHealed() && pokemon.isFullHealth())
    }

    @Test
    fun `sleep heals half health cures status restores half pp and resets timers`() {
        val moves = mutableListOf(
            MoveSlot(Identifier.cobblemon("thunderbolt"), 0, 15),
            MoveSlot(Identifier.cobblemon("quick_attack"), 20, 30),
        )
        val pokemon = pokemon(moves = moves)
        val max = pokemon.maxHealth
        pokemon.currentHealth = 1
        pokemon.status = "BURN"
        pokemon.faintedTimer = 12
        pokemon.healTimer = 34
        pokemon.moves[0].pp = 0
        pokemon.moves[1].pp = 20
        pokemon.didSleep()
        assertEquals(minOf(max, 1 + max / 2), pokemon.currentHealth)
        assertNull(pokemon.status)
        assertEquals(-1, pokemon.faintedTimer)
        assertEquals(-1, pokemon.healTimer)
        assertEquals(7, pokemon.moves[0].pp, "partial heal restores half of max PP")
        assertEquals(30, pokemon.moves[1].pp, "partial PP restore never exceeds max PP")
    }

    @Test
    fun `full heal restores health pp status and clears recovery timers`() {
        val moves = mutableListOf(
            MoveSlot(Identifier.cobblemon("thunderbolt"), 0, 15),
        )
        val pokemon = pokemon(moves = moves)
        pokemon.currentHealth = 1
        pokemon.status = "POISON"
        pokemon.faintedTimer = 10
        pokemon.healTimer = 20
        assertTrue(pokemon.canBeHealed())
        pokemon.heal()
        assertEquals(pokemon.maxHealth, pokemon.currentHealth)
        assertEquals(15, pokemon.moves[0].pp)
        assertNull(pokemon.status)
        assertEquals(-1, pokemon.faintedTimer)
        assertEquals(-1, pokemon.healTimer)
        assertTrue(pokemon.isFullHealth())
        assertFalse(pokemon.canBeHealed())
    }

    @Test
    fun `empty hands can always pick up and swapHeldItem tracks droppable state`() {
        val pokemon = pokemon()
        assertNull(pokemon.heldItem)
        assertTrue(pokemon.canDropHeldItem)

        val stone = Identifier.parse("minecraft:stone")
        val apple = Identifier.parse("minecraft:apple")
        assertNull(pokemon.swapHeldItem(stone, aiCanDrop = false))
        assertEquals(stone, pokemon.heldItem)
        assertFalse(pokemon.canDropHeldItem)

        assertEquals(stone, pokemon.swapHeldItem(apple, aiCanDrop = true))
        assertEquals(apple, pokemon.heldItem)
        assertTrue(pokemon.canDropHeldItem)

        assertEquals(apple, pokemon.swapHeldItem(null))
        assertNull(pokemon.heldItem)
        assertTrue(pokemon.canDropHeldItem)
    }
}
