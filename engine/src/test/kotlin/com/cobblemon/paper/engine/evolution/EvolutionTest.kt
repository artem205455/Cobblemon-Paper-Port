package com.cobblemon.paper.engine.evolution

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.stats.Natures
import com.cobblemon.paper.engine.stats.Stats
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.random.Random

class EvolutionTest {
    companion object {
        private lateinit var registry: SpeciesRegistry

        @JvmStatic
        @BeforeAll
        fun loadSpecies() {
            registry = SpeciesRegistry.loadFromClasspath()
        }
    }

    private fun pokemon(species: String, level: Int): Pokemon =
        PokemonFactory.create(registry.require(species), level = level, random = Random(1))

    @Test
    fun `sneasel evolves with razor claw at night`() {
        val sneasel = pokemon("sneasel", 50)
        sneasel.heldItem = Identifier.cobblemon("razor_claw")
        val evolution = sneasel.species.evolutions.firstOrNull { it.id == "sneasel_weavile" }
        assertNotNull(evolution, "Sneasel must have its Weavile evolution")
        assertEquals("level_up", evolution!!.variant)
        assertEquals("weavile", evolution.result.species.path)
        assertTrue(evolution.consumeHeldItem)
        assertEquals(
            setOf("held_item", "time_range"),
            evolution.requirements.map { it.describe().substringBefore(' ') }.map { if (it == "held") "held_item" else if (it == "time") "time_range" else it }.toSet(),
        )

        val candidates = EvolutionService.levelUpCandidates(
            sneasel,
            registry,
            EvolutionContext(timeOfDay = 6000),
        )
        assertTrue(candidates.isEmpty(), "Sneasel must not evolve during the day")

        val night = EvolutionService.levelUpCandidates(
            sneasel,
            registry,
            EvolutionContext(timeOfDay = 18000),
        )
        val candidate = night.firstOrNull { it.evolution.id == "sneasel_weavile" }
        assertNotNull(candidate)
        val applied = EvolutionService.apply(sneasel, candidate!!)
        assertNotNull(applied)
        assertEquals("weavile", sneasel.species.id.path)
        assertNull(sneasel.heldItem, "Razor Claw is consumed by the evolution")
    }

    @Test
    fun `everstone blocks evolution`() {
        val bulbasaur = pokemon("bulbasaur", 16)
        val candidates = EvolutionService.levelUpCandidates(bulbasaur, registry, EvolutionContext())
        val candidate = candidates.firstOrNull { it.evolution.result.species.path == "ivysaur" }
        assertNotNull(candidate, "Bulbasaur must be ready to evolve at level 16")
        bulbasaur.heldItem = Identifier.cobblemon("everstone")
        assertTrue(EvolutionService.apply(bulbasaur, candidate!!) == null)
        assertEquals("bulbasaur", bulbasaur.species.id.path)
        assertTrue(evolutionBlockedByEverstone())
        bulbasaur.heldItem = null
        assertNotNull(EvolutionService.apply(bulbasaur, candidate))
        assertEquals("ivysaur", bulbasaur.species.id.path)
    }

    private fun evolutionBlockedByEverstone(): Boolean =
        com.cobblemon.paper.engine.item.HeldItemEffects.preventsEvolution(Identifier.cobblemon("everstone"))

    @Test
    fun `tyrogue picks the right hitmon based on stats`() {
        val tyrogue = registry.require("tyrogue")
        val hitmonlee = pokemon("tyrogue", 20).apply {
            nature = Natures.HARDY
            ivs[Stats.ATTACK] = 31
            ivs[Stats.DEFENCE] = 0
        }
        val hitmonchan = pokemon("tyrogue", 20).apply {
            nature = Natures.HARDY
            ivs[Stats.ATTACK] = 0
            ivs[Stats.DEFENCE] = 31
        }
        val hitmontop = pokemon("tyrogue", 20).apply {
            nature = Natures.HARDY
            ivs[Stats.ATTACK] = 31
            ivs[Stats.DEFENCE] = 31
        }
        assertEquals(
            "hitmonlee",
            EvolutionService.candidates(hitmonlee, registry, EvolutionContext()).single().species.id.path,
        )
        assertEquals(
            "hitmonchan",
            EvolutionService.candidates(hitmonchan, registry, EvolutionContext()).single().species.id.path,
        )
        assertEquals(
            "hitmontop",
            EvolutionService.candidates(hitmontop, registry, EvolutionContext()).single().species.id.path,
        )
        assertTrue(tyrogue.evolutions.any { it.requirements.any { r -> r is Requirement.StatCompare } })
        assertTrue(tyrogue.evolutions.any { it.requirements.any { r -> r is Requirement.StatEqual } })
    }

    @Test
    fun `ursaring requires peat block on a full moon night`() {
        val ursaring = pokemon("ursaring", 50)
        val peatBlock = Identifier.cobblemon("peat_block")
        val night = EvolutionContext(
            usedItem = peatBlock,
            timeOfDay = 18000,
            moonPhase = "FULL_MOON",
        )
        val candidate = EvolutionService.itemCandidates(ursaring, registry, night)
            .firstOrNull { it.evolution.id == "ursaring_ursaluna" }
        assertNotNull(candidate)
        assertEquals("ursaluna", candidate!!.species.id.path)

        assertTrue(
            EvolutionService.itemCandidates(
                ursaring,
                registry,
                night.copy(usedItem = Identifier.cobblemon("thunder_stone")),
            ).none { it.evolution.id == "ursaring_ursaluna" },
            "A different item must not trigger the Peat Block evolution",
        )
        assertTrue(
            EvolutionService.itemCandidates(ursaring, registry, night.copy(timeOfDay = 6000))
                .none { it.evolution.id == "ursaring_ursaluna" },
        )
        assertTrue(
            EvolutionService.itemCandidates(ursaring, registry, night.copy(moonPhase = "NEW_MOON"))
                .none { it.evolution.id == "ursaring_ursaluna" },
        )
    }

    @Test
    fun `trade evolution requires the held item and consumes it`() {
        val porygon2 = pokemon("porygon2", 50)
        porygon2.heldItem = Identifier.cobblemon("dubious_disc")
        val context = EvolutionContext(
            tradedPokemon = PartyMemberSnapshot(Identifier.cobblemon("porygon")),
        )
        val candidate = EvolutionService.tradeCandidates(porygon2, registry, context)
            .firstOrNull { it.evolution.id == "porygon2_porygonz" }
        assertNotNull(candidate)
        assertEquals("porygonz", candidate!!.species.id.path)
        assertTrue(
            EvolutionService.tradeCandidates(
                porygon2,
                registry,
                EvolutionContext(tradedPokemon = null),
            ).isEmpty(),
            "Trade evolutions require a traded Pokémon",
        )

        porygon2.heldItem = null
        assertTrue(
            EvolutionService.tradeCandidates(porygon2, registry, context)
                .none { it.evolution.id == "porygon2_porygonz" },
            "Porygon2 needs the Dubious Disc",
        )
        porygon2.heldItem = Identifier.cobblemon("dubious_disc")
        val applied = EvolutionService.apply(porygon2, candidate)
        assertNotNull(applied)
        assertEquals("porygonz", porygon2.species.id.path)
        assertNull(porygon2.heldItem)
    }

    @Test
    fun `wurmple cocoon species selects silcoon or cascoon`() {
        val silcoon = pokemon("wurmple", 7).apply {
            stringProperties["cocoon_species"] = "silcoon"
        }
        val cascoon = pokemon("wurmple", 7).apply {
            stringProperties["cocoon_species"] = "cascoon"
        }
        assertEquals(
            "silcoon",
            EvolutionService.levelUpCandidates(silcoon, registry, EvolutionContext()).single().species.id.path,
        )
        assertEquals(
            "cascoon",
            EvolutionService.levelUpCandidates(cascoon, registry, EvolutionContext()).single().species.id.path,
        )
    }

    @Test
    fun `all original species evolutions parse with supported requirements`() {
        var count = 0
        val unknownRequirements = mutableSetOf<String>()
        val missingSpecies = mutableSetOf<String>()
        for (species in registry.all()) {
            for (form in species.forms) {
                for (evolution in form.evolutions) {
                    count++
                    assertTrue(evolution.id.isNotBlank(), "${species.id.form(evolution)} has a blank evolution id")
                    assertTrue(evolution.variant.isNotBlank(), "${evolution.id} has a blank variant")
                    if (registry.get(evolution.result.species) == null) {
                        missingSpecies.add("${evolution.id} -> ${evolution.result.species}")
                    }
                    for (requirement in evolution.requirements) {
                        if (requirement is Requirement.Unknown) {
                            unknownRequirements.add(requirement.variant)
                        }
                    }
                }
            }
        }
        assertTrue(count >= 100, "Expected at least 100 original evolutions, found $count")
        assertTrue(
            missingSpecies.isEmpty(),
            "Evolution results reference unknown species: ${missingSpecies.take(10)}",
        )
        assertTrue(
            unknownRequirements.isEmpty(),
            "Unsupported evolution requirement variants: $unknownRequirements",
        )
    }
}

private fun Identifier.form(evolution: Evolution) = "${this.path}:${evolution.variant}"

@Suppress("unused")
private fun String.blank() = isBlank()
