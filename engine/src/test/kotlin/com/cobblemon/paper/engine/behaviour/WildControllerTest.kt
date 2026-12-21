package com.cobblemon.paper.engine.behaviour

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesJsonParser
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.movement.BlockPosition
import com.cobblemon.paper.engine.movement.MoveMedium
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.math.floor
import kotlin.math.sqrt
import kotlin.random.Random

class WildControllerTest {
    companion object {
        private lateinit var registry: SpeciesRegistry

        @JvmStatic
        @BeforeAll
        fun load() {
            registry = SpeciesRegistry.loadFromClasspath()
        }
    }

    private class TestWorld : WildWorld {
        private val solids = HashSet<BlockPosition>()
        private val water = HashSet<BlockPosition>()
        private val lava = HashSet<BlockPosition>()
        private val hazards = HashSet<BlockPosition>()

        var time = 6000
        var raining = false
        var thundering = false
        var peaceful = false
        var blockLight = 0
        var skyLight = 15
        var canSeeSky = true
        var players = mutableListOf<WildTarget>()
        var pokemons = mutableListOf<WildTarget>()
        var attackers = mutableListOf<WildTarget>()
        var hostiles = mutableListOf<WildTarget>()

        fun floor(fromX: Int = -25, toX: Int = 25, fromZ: Int = -25, toZ: Int = 25, y: Int = 63) {
            for (x in fromX..toX) {
                for (z in fromZ..toZ) {
                    solids.add(BlockPosition(x, y, z))
                }
            }
        }

        fun solid(x: Int, y: Int, z: Int) {
            solids.add(BlockPosition(x, y, z))
        }

        override fun isSolid(x: Int, y: Int, z: Int): Boolean = BlockPosition(x, y, z) in solids
        override fun isWater(x: Int, y: Int, z: Int): Boolean = BlockPosition(x, y, z) in water
        override fun isLava(x: Int, y: Int, z: Int): Boolean = BlockPosition(x, y, z) in lava
        override fun isHazard(x: Int, y: Int, z: Int): Boolean = BlockPosition(x, y, z) in hazards
        override fun isChunkLoaded(x: Int, z: Int): Boolean = true
        override fun minY(): Int = -64
        override fun maxY(): Int = 320
        override fun timeOfDay(): Int = time
        override fun isRaining(): Boolean = raining
        override fun isThundering(): Boolean = thundering
        override fun difficultyPeaceful(): Boolean = peaceful
        override fun blockLight(x: Int, y: Int, z: Int): Int = blockLight
        override fun skyLight(x: Int, y: Int, z: Int): Int = skyLight
        override fun canSeeSky(x: Int, y: Int, z: Int): Boolean = canSeeSky
        override fun nearbyPlayers(): List<WildTarget> = players.toList()
        override fun nearbyPokemon(): List<WildTarget> = pokemons.toList()
        override fun nearbyAttackers(): List<WildTarget> = attackers.toList()
        override fun nearbyHostiles(): List<WildTarget> = hostiles.toList()
    }

    private fun controller(
        world: TestWorld,
        pokemon: Pokemon,
        x: Double = 0.5,
        y: Double = 64.0,
        z: Double = 0.5,
        random: Random = Random(1),
        wanderProbability: Float = 0f,
    ) = WildController(
        pokemon = pokemon,
        world = world,
        x = x,
        y = y,
        z = z,
        yaw = 0f,
        random = random,
        wanderProbability = wanderProbability,
    )

    private fun testSpecies(json: String): Pokemon {
        val parsed = JsonParser.parseString(json).asJsonObject
        val species = SpeciesJsonParser.parse(Identifier.cobblemon("testwild"), parsed)
        return PokemonFactory.create(species, level = 20, random = Random(1))
    }

    private fun playerTarget(
        id: UUID,
        x: Double,
        y: Double = 64.0,
        z: Double = 0.5,
        sneaking: Boolean = false,
    ) = WildTarget(
        id = id,
        x = x,
        y = y,
        z = z,
        isPlayer = true,
        hasParty = true,
        sneaking = sneaking,
    )

    @Test
    fun `wandering Pikachu moves on the original surface without entering floor blocks`() {
        val world = TestWorld()
        world.floor()
        val pikachu = PokemonFactory.create(registry.require("pikachu"), level = 20, random = Random(1))
        val wild = controller(world, pikachu, random = Random(2), wanderProbability = 1F / 120F)
        var moved = false
        for (tick in 1L..4000L) {
            val state = wild.tick(tick)
            if (state.moving) moved = true
            val bx = floor(state.x).toInt()
            val by = floor(state.y).toInt()
            val bz = floor(state.z).toInt()
            assertFalse(world.isSolid(bx, by, bz), "wild Pokémon entered a solid block at $bx,$by,$bz")
            assertTrue(state.y >= 64.0, "wild Pokémon fell below the floor: ${state.y}")
            assertTrue(state.y <= 67.0, "land wanderer climbed unexpectedly to ${state.y}")
            assertEquals(MoveMedium.LAND, state.medium)
        }
        assertTrue(moved, "Pikachu should wander within 4000 ticks")
        assertTrue(wild.tick(4001L).y >= 64.0)
    }

    @Test
    fun `passive species flees an attacker and returns to idle after the avoid memory expires`() {
        val world = TestWorld()
        world.floor()
        val pikachu = PokemonFactory.create(registry.require("pikachu"), level = 20, random = Random(3))
        val wild = controller(world, pikachu, random = Random(4))
        val attackerId = UUID.randomUUID()
        val attacker = playerTarget(attackerId, 1.0)
        world.players.add(attacker)
        assertEquals(WildReaction.FLEE, wild.onAttacked(attacker, 0L))
        assertEquals(WildActivity.FLEE, wild.activity)
        var state = wild.tick(1L)
        for (tick in 2L..220L) {
            state = wild.tick(tick)
            val bx = floor(state.x).toInt()
            val by = floor(state.y).toInt()
            val bz = floor(state.z).toInt()
            assertFalse(world.isSolid(bx, by, bz), "fleeing Pokémon entered a solid block")
        }
        val distance = sqrt(
            (state.x - attacker.x) * (state.x - attacker.x) +
                (state.z - attacker.z) * (state.z - attacker.z),
        )
        assertTrue(distance > 4.0, "Pikachu should have fled away from the attacker, distance=$distance")
        assertTrue(distance <= 11.0, "Pikachu should stop near the original desired distance, distance=$distance")
        world.players.clear()
        val after = wild.tick(601L)
        assertEquals(WildActivity.IDLE, after.activity)
        assertNull(wild.avoidTargetId)
    }

    @Test
    fun `aggressive species retaliates attacks with cooldown and stops when the target is lost`() {
        val world = TestWorld()
        world.floor()
        val zangoose = PokemonFactory.create(registry.require("zangoose"), level = 20, random = Random(5))
        val wild = controller(world, zangoose, random = Random(6))
        val attackerId = UUID.randomUUID()
        val attacker = playerTarget(attackerId, 1.0)
        world.players.add(attacker)
        assertEquals(WildReaction.RETALIATE, wild.onAttacked(attacker, 0L))
        assertEquals(WildActivity.PURSUE, wild.activity)
        val first = wild.tick(1L)
        assertNotNull(first.attackTarget)
        assertEquals(attackerId, first.attackTarget!!.id)
        val cooling = wild.tick(2L)
        assertNull(cooling.attackTarget, "the original melee cooldown is 20 ticks")
        val second = wild.tick(21L)
        assertNotNull(second.attackTarget, "the target should be attacked again after 20 ticks")
        world.players.clear()
        val lost = wild.tick(22L)
        assertNull(lost.attackTarget)
        assertNull(wild.targetId)
        assertEquals(WildActivity.IDLE, lost.activity)
    }

    @Test
    fun `neutral species ignores attacks while a hovering species wanders in the air`() {
        val world = TestWorld()
        world.floor()
        val neutral = testSpecies(
            """{
                "name": "Neutral Test",
                "primaryType": "normal",
                "experienceGroup": "medium_fast",
                "baseStats": {"hp": 10, "attack": 10, "defence": 10, "special_attack": 10, "special_defence": 10, "speed": 10},
                "behaviour": {"combat": {"willFlee": false}}
            }""",
        )
        val neutralWild = controller(world, neutral)
        val attacker = playerTarget(UUID.randomUUID(), 1.0)
        assertEquals(WildReaction.IGNORE, neutralWild.onAttacked(attacker, 0L))
        assertEquals(WildActivity.IDLE, neutralWild.activity)

        val yanma = PokemonFactory.create(registry.require("yanma"), level = 20, random = Random(7))
        val flying = controller(world, yanma, y = 64.0, random = Random(8), wanderProbability = 1F)
        var state = flying.tick(1L)
        var moved = state.moving
        for (tick in 2L..80L) {
            state = flying.tick(tick)
            if (state.moving) moved = true
            assertTrue(state.y >= 64.0, "hovering Pokémon went into the floor at ${state.y}")
            assertEquals(MoveMedium.AIR, state.medium)
        }
        assertTrue(moved, "Yanma should fly to a hover wander target")
        assertTrue(state.y >= 64.0)
        assertTrue(state.y <= 76.0, "hover target should stay near the original hover height")
    }

    @Test
    fun `Zangoose targets a nearby Seviper from the original species ai data`() {
        val world = TestWorld()
        world.floor()
        val zangoose = PokemonFactory.create(registry.require("zangoose"), level = 20, random = Random(9))
        val wild = controller(world, zangoose, random = Random(10))
        val seviperPokemon = PokemonFactory.create(registry.require("seviper"), level = 20, random = Random(11))
        val pidgeyPokemon = PokemonFactory.create(registry.require("pidgey"), level = 20, random = Random(12))
        val seviperId = UUID.randomUUID()
        world.pokemons.add(WildTarget(
            id = UUID.randomUUID(),
            x = 2.0,
            y = 64.0,
            z = 0.5,
            pokemon = pidgeyPokemon,
            herdMaxSize = 5,
            herdFollowers = 0,
        ))
        world.pokemons.add(WildTarget(
            id = seviperId,
            x = 5.0,
            y = 64.0,
            z = 0.5,
            pokemon = seviperPokemon,
            herdMaxSize = 3,
            herdFollowers = 0,
        ))
        val state = wild.tick(0L)
        assertEquals(seviperId, wild.targetId)
        assertEquals(WildActivity.PURSUE, state.activity)
    }

    @Test
    fun `sleeping species sleeps at night when no player is near and wakes when a player approaches`() {
        val world = TestWorld()
        world.floor()
        world.time = 18000
        val sleeper = testSpecies(
            """{
                "name": "Sleeper Test",
                "primaryType": "normal",
                "experienceGroup": "medium_fast",
                "baseStats": {"hp": 10, "attack": 10, "defence": 10, "special_attack": 10, "special_defence": 10, "speed": 10},
                "behaviour": {
                    "combat": {"willFlee": false},
                    "resting": {"canSleep": true, "times": ["night"], "light": "0-15", "drowsyChance": 1.0, "rouseChance": 0.0}
                }
            }""",
        )
        val wild = controller(world, sleeper, random = Random(13))
        val asleep = wild.tick(1L)
        assertTrue(asleep.sleeping, "drowsy Pokémon at a valid night resting place should sleep")
        assertEquals(WildActivity.SLEEPING, asleep.activity)
        val stillAsleep = wild.tick(2L)
        assertTrue(stillAsleep.sleeping)
        val snoring = WildTarget(
            id = UUID.randomUUID(),
            x = 0.5,
            y = 64.0,
            z = 1.5,
            isPlayer = true,
            hasParty = true,
            sneaking = true,
        )
        world.players.add(snoring)
        val stillHidden = wild.tick(3L)
        assertTrue(stillHidden.sleeping, "a sneaking player does not wake a normal sleeping Pokémon")
        world.players.clear()
        world.players.add(snoring.copy(id = UUID.randomUUID(), sneaking = false))
        val awake = wild.tick(4L)
        assertFalse(awake.sleeping)
        assertNotEquals(WildActivity.SLEEPING, awake.activity)
    }
}
