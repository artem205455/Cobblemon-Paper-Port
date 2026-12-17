package com.cobblemon.paper.plugin.gameplay

import com.cobblemon.paper.engine.abilities.AbilityRegistry
import com.cobblemon.paper.engine.battle.Battle
import com.cobblemon.paper.engine.capture.CaptureContext
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.evolution.EvolutionService
import com.cobblemon.paper.engine.evolution.EvolutionTime
import com.cobblemon.paper.engine.items.ItemRegistry
import com.cobblemon.paper.engine.items.PokeBallRegistry
import com.cobblemon.paper.engine.moves.MoveRegistry
import com.cobblemon.paper.engine.pokedex.PokedexRegistry
import com.cobblemon.paper.engine.pokedex.PokedexService
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.spawning.SpawnRegistry
import com.cobblemon.paper.engine.spawning.SpawnSelector
import com.cobblemon.paper.engine.storage.PlayerStores
import com.cobblemon.paper.engine.storage.StoreType
import com.cobblemon.paper.plugin.session.Placement
import com.cobblemon.paper.plugin.session.PlayerSession
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.random.Random

class GameplayServiceTest {
    companion object {
        private lateinit var data: RuntimeData
        private lateinit var game: GameplayService

        @JvmStatic
        @BeforeAll
        fun load() {
            val species = SpeciesRegistry.loadFromClasspath()
            val moves = MoveRegistry.loadFromSpecies(species)
            val abilities = AbilityRegistry.fromSpecies(species)
            val items = ItemRegistry.fromSpecies(species)
            val pokedex = PokedexRegistry.loadFromClasspath()
            val spawns = SpawnRegistry.loadFromClasspath()
            data = RuntimeData(
                species = species,
                moves = moves,
                abilities = abilities,
                items = items,
                evolutions = EvolutionService(species),
                pokedex = pokedex,
                pokedexService = PokedexService(pokedex),
                spawns = spawns,
                spawnSelector = SpawnSelector(spawns),
                pokeBalls = PokeBallRegistry.builtin(),
            )
            game = GameplayService(data)
        }
    }

    private fun freshSession(): PlayerSession {
        val session = PlayerSession(UUID.randomUUID(), "Tester")
        session.stores = PlayerStores.fresh(session.uuid)
        return session
    }

    @Test
    fun `heal restores health pp and status and marks the session dirty`() {
        val session = freshSession()
        val pikachu = PokemonFactory.create(data.species.require("pikachu"), level = 20)
        assertNotNull(session.place(pikachu))
        pikachu.currentHealth = 1
        pikachu.status = "burn"
        pikachu.statusTimer = 3
        pikachu.moves.firstOrNull()?.pp = 0
        session.dirty = false

        val healed = game.heal(session, StoreType.PARTY, 0)

        assertNotNull(healed)
        assertEquals(pikachu.maxHealth, pikachu.currentHealth)
        assertNull(pikachu.status)
        assertEquals(0, pikachu.statusTimer)
        assertTrue(pikachu.moves.all { it.pp == it.maxPp && it.maxPp > 0 })
        assertTrue(session.dirty)
    }

    @Test
    fun `daytime friendship evolution changes species and keeps the session dirty`() {
        val session = freshSession()
        val eevee = PokemonFactory.create(data.species.require("eevee"), level = 20)
        eevee.friendship = 200
        eevee.moves.clear()
        assertTrue(eevee.learnMove(Identifier.cobblemon("swift"), 20))
        assertNotNull(session.place(eevee))
        session.dirty = false

        val result = game.evolveWithContext(
            session = session,
            type = StoreType.PARTY,
            slot = 0,
            time = EvolutionTime.DAY,
        )

        assertNotNull(result)
        assertEquals(Identifier.cobblemon("espeon"), eevee.species.id)
        assertTrue(eevee.moves.any { it.move == Identifier.cobblemon("confusion") })
        assertTrue(session.dirty)
    }

    @Test
    fun `master ball capture stores the pokemon and marks pokedex seen and caught`() {
        val session = freshSession()
        val pikachuSpecies = data.species.require("pikachu")
        val ball = data.pokeBalls.require("master_ball")

        val outcome = game.capture(
            session = session,
            species = pikachuSpecies,
            level = 10,
            ball = ball,
            context = CaptureContext(),
            random = Random(1),
        )

        assertNotNull(outcome)
        assertTrue(outcome!!.capture.isSuccessfulCapture)
        assertEquals(Placement(StoreType.PARTY, 0), outcome.placement)
        assertEquals(1, session.stores?.party?.slots?.size)
        assertEquals(Identifier.cobblemon("master_ball"), outcome.pokemon.caughtBall)
        assertTrue(session.pokedex!!.isSeen(pikachuSpecies.id))
        assertTrue(session.pokedex!!.isCaught(pikachuSpecies.id))
        assertTrue(session.dirty)
    }

    @Test
    fun `auto battle ends with a winner and mutates the party pokemon`() {
        val session = freshSession()
        val pikachu = PokemonFactory.create(data.species.require("pikachu"), level = 50)
        pikachu.moves.clear()
        assertTrue(pikachu.learnMove(Identifier.cobblemon("thunderbolt"), 15))
        assertNotNull(session.place(pikachu))

        val battle: Battle = game.startWildBattle(
            session = session,
            partySlot = 0,
            wildSpecies = data.species.require("magikarp"),
            wildLevel = 2,
            random = Random(1),
        ) ?: error("battle did not start")

        var turns = 0
        while (!battle.ended && turns < 30) {
            game.autoBattleTurn(battle, Random(1 + turns))
            turns++
        }

        assertTrue(battle.ended)
        assertEquals(0, battle.winner)
        assertTrue(turns in 1..30)
        assertTrue(pikachu.experience >= data.species.require("pikachu").experienceGroup.getExperience(50))
    }
}
