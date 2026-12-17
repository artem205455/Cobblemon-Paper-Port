package com.cobblemon.paper.engine.evolution

import com.cobblemon.paper.engine.TestFixtures
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.moves.MoveRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EvolutionTest {
    private val speciesRegistry = SpeciesRegistry.loadFromClasspath()
    private val moveRegistry = MoveRegistry.builtin()
    private val service = EvolutionService(speciesRegistry)

    @Test
    fun `eevee evolves into espeon with friendship during the day`() {
        val eevee = speciesRegistry.require("eevee")
        val espeonEvolution = eevee.evolutions.first { it.id == "eevee_espeon" }
        val pokemon = TestFixtures.pokemon(eevee, level = 10, moves = listOf("swift"), friendship = 200)

        val night = service.eligible(pokemon, EvolutionContext(time = EvolutionTime.NIGHT))
        assertFalse(night.any { it.id == "eevee_espeon" })
        val day = service.eligible(pokemon, EvolutionContext(time = EvolutionTime.DAY))
        assertTrue(day.any { it.id == "eevee_espeon" })
        assertFalse(day.any { it.id == "eevee_sylveon" })

        val result = service.evolve(pokemon, espeonEvolution, moveRegistry, EvolutionContext(time = EvolutionTime.DAY))
        assertNotNull(result)
        assertEquals(Identifier.cobblemon("espeon"), pokemon.species.id)
        assertTrue(result!!.learnedMoves.contains(Identifier.cobblemon("confusion")))
        assertTrue(pokemon.moves.any { it.move == Identifier.cobblemon("confusion") })
        assertEquals(Identifier.cobblemon("synchronize"), pokemon.ability)
    }

    @Test
    fun `item interaction requires the context item and consumes the held item`() {
        val evolution = Evolution(
            id = "custom_raichu",
            variant = "item_interact",
            result = "raichu",
            resultSpecies = Identifier.cobblemon("raichu"),
            consumeHeldItem = true,
            learnableMoves = listOf(Identifier.cobblemon("thunderpunch")),
            requiredContext = Identifier.cobblemon("thunder_stone"),
        )
        val custom = TestFixtures.species("custommon", evolutions = listOf(evolution))
        val pokemon = TestFixtures.pokemon(
            custom,
            level = 30,
            heldItem = "light_ball",
            moves = listOf("thunderbolt"),
        )

        assertTrue(service.eligible(pokemon, EvolutionContext(usedItem = Identifier.cobblemon("fire_stone"))).isEmpty())
        val eligible = service.eligible(pokemon, EvolutionContext(usedItem = Identifier.cobblemon("thunder_stone")))
        assertEquals(1, eligible.size)

        val result = service.evolve(
            pokemon,
            eligible.first(),
            moveRegistry,
            EvolutionContext(usedItem = Identifier.cobblemon("thunder_stone")),
        )
        assertNotNull(result)
        assertEquals(Identifier.cobblemon("raichu"), pokemon.species.id)
        assertNull(pokemon.heldItem)
        assertTrue(result!!.learnedMoves.contains(Identifier.cobblemon("thunderpunch")))
        assertTrue(pokemon.moves.any { it.move == Identifier.cobblemon("thunderpunch") })
    }

    @Test
    fun `regional evolution resolves the result form aspects`() {
        val pikachu = speciesRegistry.require("pikachu")
        val evolution = pikachu.evolutions.first { it.id == "pikachu_raichualola" }
        val pokemon = TestFixtures.pokemon(pikachu, level = 30, moves = listOf("thunderbolt"))
        val context = EvolutionContext(
            usedItem = Identifier.cobblemon("thunder_stone"),
            biomeTags = setOf("cobblemon:evolution/regional/pikachu_alolabiome"),
        )

        val withoutBiome = service.eligible(
            pokemon,
            EvolutionContext(usedItem = Identifier.cobblemon("thunder_stone")),
        )
        assertFalse(withoutBiome.any { it.id == "pikachu_raichualola" })
        assertTrue(service.eligible(pokemon, context).any { it.id == "pikachu_raichualola" })

        val result = service.evolve(pokemon, evolution, moveRegistry, context)
        assertNotNull(result)
        assertEquals(Identifier.cobblemon("raichu"), pokemon.species.id)
        assertTrue(pokemon.form.aspects.contains("alolan"), "form was ${pokemon.form.name} ${pokemon.form.aspects}")
    }

    @Test
    fun `time, move type and negated biome requirements are evaluated`() {
        val evolution = Evolution(
            id = "custom_time",
            variant = "level_up",
            result = "raichu",
            resultSpecies = Identifier.cobblemon("raichu"),
            requirements = listOf(
                EvolutionRequirement.TimeRange("night"),
                EvolutionRequirement.HasMoveType(Identifier.cobblemon("fairy")),
                EvolutionRequirement.Negate(EvolutionRequirement.Biome("#cobblemon:is_forest")),
            ),
        )
        val custom = TestFixtures.species("timemon", evolutions = listOf(evolution))
        val pokemon = TestFixtures.pokemon(custom, level = 30)

        assertFalse(
            evolution.test(
                pokemon,
                EvolutionContext(time = EvolutionTime.DAY, knownMoveTypes = setOf(Identifier.cobblemon("fairy"))),
            ),
        )
        assertTrue(
            evolution.test(
                pokemon,
                EvolutionContext(time = EvolutionTime.NIGHT, knownMoveTypes = setOf(Identifier.cobblemon("fairy"))),
            ),
        )
        assertFalse(
            evolution.test(
                pokemon,
                EvolutionContext(
                    time = EvolutionTime.NIGHT,
                    knownMoveTypes = setOf(Identifier.cobblemon("fairy")),
                    biomeTags = setOf("cobblemon:is_forest"),
                ),
            ),
        )
    }

    @Test
    fun `original species evolution, pre-evolution and drop data are parsed`() {
        val pikachu = speciesRegistry.require("pikachu")
        assertEquals(2, pikachu.evolutions.size)
        val raichu = pikachu.evolutions.first { it.id == "pikachu_raichu" }
        assertEquals(Identifier.cobblemon("raichu"), raichu.resultSpecies)
        assertEquals(Identifier.cobblemon("thunder_stone"), raichu.requiredContext)
        assertTrue(raichu.learnableMoves.contains(Identifier.cobblemon("thunderpunch")))
        assertTrue(pikachu.evolutions.any { it.id == "pikachu_raichualola" && it.resultAspects.contains("alolan") })

        val eevee = speciesRegistry.require("eevee")
        assertEquals(8, eevee.evolutions.size)
        val espeon = eevee.evolutions.first { it.id == "eevee_espeon" }
        assertTrue(espeon.requirements.contains(EvolutionRequirement.Friendship(160)))
        assertTrue(espeon.requirements.any { (it as? EvolutionRequirement.TimeRange)?.range == "day" })

        val charizard = speciesRegistry.require("charizard")
        assertEquals("charmeleon", charizard.preEvolution)
        assertTrue(charizard.drops.entries.isNotEmpty())
        assertTrue(pikachu.drops.entries.any { it.item == Identifier.cobblemon("light_ball") })
        val gmax = pikachu.forms.first { it.name == "Gmax" }
        assertTrue(gmax.battleOnly)
        assertTrue(gmax.dynamaxBlocked)
        assertTrue(pikachu.forms.any { it.name == "Partner" && !it.battleOnly })
    }
}
