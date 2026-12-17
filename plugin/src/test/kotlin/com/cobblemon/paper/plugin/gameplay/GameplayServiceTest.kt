package com.cobblemon.paper.plugin.gameplay

import com.cobblemon.paper.engine.battles.BattleMoveSetPreparer
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.pokedex.PokedexKey
import com.cobblemon.paper.engine.pokedex.PokedexRegistry
import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.spawning.SpawnRegistry
import com.cobblemon.paper.engine.storage.PlayerStores
import com.cobblemon.paper.engine.storage.StoreType
import com.cobblemon.paper.engine.tags.TagRegistry
import com.cobblemon.paper.plugin.session.Placement
import com.cobblemon.paper.plugin.session.PlayerSession
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
            val pokedex = PokedexRegistry.loadFromClasspath()
            val spawns = SpawnRegistry.loadFromClasspath()
            val tags = TagRegistry.loadFromClasspath()
            data = RuntimeData(
                species = species,
                pokedex = pokedex,
                spawns = spawns,
                tags = tags,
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
        val pikachu = PokemonFactory.create(data.species.require("pikachu"), level = 20, random = Random(1))
        BattleMoveSetPreparer.ensureMoves(pikachu)
        assertNotNull(session.place(pikachu))
        pikachu.currentHealth = 1
        pikachu.status = "brn"
        pikachu.moves.firstOrNull()?.pp = 0
        session.dirty = false

        val healed = game.heal(session, StoreType.PARTY, 0)

        assertNotNull(healed)
        assertEquals(pikachu.maxHealth, pikachu.currentHealth)
        assertNull(pikachu.status)
        assertTrue(pikachu.moves.all { it.pp == it.maxPp && it.maxPp > 0 })
        assertTrue(session.dirty)
    }

    @Test
    fun `daytime friendship evolution changes species and keeps the session dirty`() {
        val session = freshSession()
        val eevee = PokemonFactory.create(data.species.require("eevee"), level = 20, random = Random(2))
        eevee.friendship = 200
        BattleMoveSetPreparer.ensureMoves(eevee)
        assertNotNull(session.place(eevee))
        session.dirty = false

        val context = game.evolutionContext(session, eevee, timeOfDay = 6000)
        val applied = game.evolve(session, StoreType.PARTY, 0, context)

        assertNotNull(applied)
        assertEquals("espeon", applied!!.candidate.species.id.path)
        assertEquals("espeon", eevee.species.id.path)
        assertTrue(session.dirty)
    }

    @Test
    fun `master ball capture stores the pokemon and marks pokedex seen and caught`() {
        val session = freshSession()
        val pikachuSpecies = data.species.require("pikachu")
        val ball = PokeBallCatalog.require("master_ball")

        val outcome = game.capture(
            session = session,
            species = pikachuSpecies,
            level = 10,
            ball = ball,
            settings = CaptureSettings(),
            random = Random(1),
        )

        assertNotNull(outcome)
        assertTrue(outcome!!.capture.success)
        assertEquals(Placement(StoreType.PARTY, 0), outcome.placement)
        assertEquals(1, session.stores?.party?.slots?.size)
        assertEquals(ball.id, outcome.pokemon.caughtBall)
        val key = PokedexKey.of(outcome.pokemon)
        assertTrue(session.pokedex.isSeen(key))
        assertTrue(session.pokedex.isCaught(key))
        assertTrue(session.dirty)
    }

    @Test
    fun `breeding compatible party pokemon creates an egg`() {
        val session = freshSession()
        val ditto = PokemonFactory.create(data.species.require("ditto"), level = 30, random = Random(4))
        ditto.gender = Gender.GENDERLESS
        val pikachu = PokemonFactory.create(data.species.require("pikachu"), level = 30, random = Random(5))
        pikachu.gender = Gender.MALE
        assertNotNull(session.place(ditto))
        assertNotNull(session.place(pikachu))

        val egg = game.breed(session, 0, 1, Random(1))
        assertNotNull(egg, "Ditto and Pikachu must produce an egg")
        assertEquals("pichu", egg!!.pokemon.species.id.path)
        assertEquals(1, egg.pokemon.level)
        assertNull(game.breed(session, 0, 0, Random(1)), "A Pokémon cannot breed with itself")

        val mother = PokemonFactory.create(data.species.require("eevee"), level = 30, random = Random(6))
        mother.gender = Gender.FEMALE
        val father = PokemonFactory.create(data.species.require("pikachu"), level = 30, random = Random(7))
        father.gender = Gender.MALE
        assertNotNull(session.place(mother))
        assertNotNull(session.place(father))
        val eeveeEgg = game.breed(session, 2, 3, Random(1))
        assertNotNull(eeveeEgg)
        assertEquals("eevee", eeveeEgg!!.pokemon.species.id.path)
    }

    @Test
    fun `recording seen updates pokedex and marks session dirty`() {
        val session = freshSession()
        val pokemon = PokemonFactory.create(data.species.require("bulbasaur"), level = 10, random = Random(3))
        val key = PokedexKey.of(pokemon)
        assertFalse(session.pokedex.isSeen(key))
        session.dirty = false

        assertTrue(game.recordSeen(session, pokemon))
        assertTrue(session.pokedex.isSeen(key))
        assertFalse(session.pokedex.isCaught(key))
        assertFalse(game.recordSeen(session, pokemon))
        assertTrue(session.dirty)
    }
}
