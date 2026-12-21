package com.cobblemon.paper.engine.behaviour

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.movement.BlockPosition
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.random.Random

class WildForagingTest {
    companion object {
        private lateinit var registry: SpeciesRegistry

        @JvmStatic
        @BeforeAll
        fun load() {
            registry = SpeciesRegistry.loadFromClasspath()
        }
    }

    /** Deterministic random that always yields the minimum value. */
    private class ZeroRandom : Random() {
        override fun nextBits(bitCount: Int): Int = 0
    }

    private class ForagingWorld : WildWorld {
        val blocks = HashMap<BlockPosition, String>()
        val flowers = HashSet<BlockPosition>()
        val saccLeaves = HashMap<BlockPosition, Int>()
        val sweetBerryAge = HashMap<BlockPosition, Int>()
        val glowBerries = HashSet<BlockPosition>()
        val hiveOccupants = HashMap<BlockPosition, Int>()
        val hiveHoney = HashMap<BlockPosition, Int>()
        val drops = mutableListOf<Pair<String, Int>>()
        val sounds = mutableListOf<String>()
        val animations = mutableListOf<String>()

        var time = 6000
        var raining = false
        var thundering = false
        var peaceful = false
        var mobGriefing = true
        var overworld = true
        var players: List<WildTarget> = emptyList()

        fun place(x: Int, y: Int, z: Int, id: String) {
            blocks[BlockPosition(x, y, z)] = id
        }

        fun clear(x: Int, y: Int, z: Int) {
            blocks.remove(BlockPosition(x, y, z))
            flowers.remove(BlockPosition(x, y, z))
        }

        override fun isSolid(x: Int, y: Int, z: Int): Boolean = y == 63
        override fun isWater(x: Int, y: Int, z: Int): Boolean = false
        override fun isLava(x: Int, y: Int, z: Int): Boolean = false
        override fun isHazard(x: Int, y: Int, z: Int): Boolean = false
        override fun isChunkLoaded(x: Int, z: Int): Boolean = true
        override fun minY(): Int = -64
        override fun maxY(): Int = 320
        override fun timeOfDay(): Int = time
        override fun isRaining(): Boolean = raining
        override fun isThundering(): Boolean = thundering
        override fun difficultyPeaceful(): Boolean = peaceful
        override fun nearbyPlayers(): List<WildTarget> = players
        override fun nearbyPokemon(): List<WildTarget> = emptyList()
        override fun nearbyAttackers(): List<WildTarget> = emptyList()
        override fun nearbyHostiles(): List<WildTarget> = emptyList()
        override fun biomeMatches(x: Int, y: Int, z: Int, spec: String): Boolean =
            spec == "#minecraft:is_overworld" && overworld

        override fun blockMatches(x: Int, y: Int, z: Int, spec: String): Boolean {
            val wanted = spec.trim().lowercase().substringAfter(':')
            return blocks[BlockPosition(x, y, z)] == wanted
        }

        override fun isFlower(x: Int, y: Int, z: Int): Boolean =
            BlockPosition(x, y, z) in flowers

        override fun isSaccharineLeaves(x: Int, y: Int, z: Int): Boolean =
            blocks[BlockPosition(x, y, z)] == "saccharine_leaves"

        override fun blockAge(x: Int, y: Int, z: Int): Int {
            val pos = BlockPosition(x, y, z)
            return sweetBerryAge[pos] ?: saccLeaves[pos] ?: 0
        }

        override fun setBlockAge(x: Int, y: Int, z: Int, age: Int): Boolean {
            val pos = BlockPosition(x, y, z)
            return when {
                sweetBerryAge.containsKey(pos) || blocks[pos] == "sweet_berry_bush" -> {
                    sweetBerryAge[pos] = age
                    true
                }
                saccLeaves.containsKey(pos) || blocks[pos] == "saccharine_leaves" -> {
                    saccLeaves[pos] = age
                    true
                }
                else -> false
            }
        }

        override fun blockHasGlowBerries(x: Int, y: Int, z: Int): Boolean =
            BlockPosition(x, y, z) in glowBerries

        override fun clearGlowBerries(x: Int, y: Int, z: Int): Boolean =
            glowBerries.remove(BlockPosition(x, y, z))

        override fun setBlock(x: Int, y: Int, z: Int, spec: String): Boolean {
            blocks[BlockPosition(x, y, z)] = spec.trim().lowercase().substringAfter(':')
            return true
        }

        override fun destroyBlock(x: Int, y: Int, z: Int): Boolean {
            blocks.remove(BlockPosition(x, y, z))
            return true
        }

        override fun mobGriefing(): Boolean = mobGriefing

        override fun dropItem(x: Int, y: Int, z: Int, item: String, count: Int): Boolean {
            drops.add(item to count)
            return true
        }

        override fun playSound(
            x: Double,
            y: Double,
            z: Double,
            sound: String,
            volume: Float,
            pitch: Float,
        ): Boolean {
            sounds.add(sound)
            return true
        }

        override fun playAnimation(name: String): Boolean {
            animations.add(name)
            return true
        }

        override fun nearbyHives(x: Int, y: Int, z: Int, radius: Int): List<BlockPosition> =
            blocks.keys.filter { pos ->
                blocks[pos] in setOf("beehive", "bee_nest") &&
                    kotlin.math.abs(pos.x - x) <= radius &&
                    kotlin.math.abs(pos.z - z) <= radius
            }

        override fun hiveHasSpace(x: Int, y: Int, z: Int): Boolean =
            (hiveOccupants[BlockPosition(x, y, z)] ?: 0) < 3

        override fun hiveIsFireNearby(x: Int, y: Int, z: Int): Boolean = false

        override fun hiveAddOccupant(x: Int, y: Int, z: Int, hasNectar: Boolean): Boolean {
            val pos = BlockPosition(x, y, z)
            if (!hiveHasSpace(x, y, z)) return false
            hiveOccupants[pos] = (hiveOccupants[pos] ?: 0) + 1
            if (hasNectar) hiveHoney[pos] = (hiveHoney[pos] ?: 0) + 1
            return true
        }

        override fun hiveHoneyLevel(x: Int, y: Int, z: Int): Int =
            hiveHoney[BlockPosition(x, y, z)] ?: 0

        override fun hiveSetHoneyLevel(x: Int, y: Int, z: Int, level: Int): Boolean {
            hiveHoney[BlockPosition(x, y, z)] = level
            return true
        }
    }

    private fun controller(
        world: ForagingWorld,
        pokemon: com.cobblemon.paper.engine.pokemon.Pokemon,
        x: Double = 0.5,
        y: Double = 64.0,
        z: Double = 0.5,
    ) = WildController(
        pokemon = pokemon,
        world = world,
        x = x,
        y = y,
        z = z,
        random = ZeroRandom(),
        wanderProbability = 0f,
    )

    @Test
    fun `thrown pokeball makes wild remember thrower for thirty seconds`() {
        val world = ForagingWorld()
        val pokemon = PokemonFactory.create(registry.require("pikachu"), level = 20, random = Random(10))
        val wild = controller(world, pokemon)
        val thrower = UUID.randomUUID()
        wild.onPokeballHit(thrower, 0L)
        assertEquals(thrower, wild.angryAt)
        wild.tick(600L)
        assertEquals(thrower, wild.angryAt)
        wild.tick(601L)
        assertNull(wild.angryAt)
    }

    @Test
    fun `species features and shearing follow the original sheared flag`() {
        val mareep = registry.require("mareep")
        assertTrue(mareep.features.contains("sheared"))
        val pokemon = PokemonFactory.create(mareep, level = 20, random = Random(1))
        assertTrue(pokemon.hasFeature("sheared"))
        assertFalse(pokemon.hasFlagFeature("sheared"))
        pokemon.stringProperties["color"] = "red"

        val world = ForagingWorld()
        val wild = controller(world, pokemon)
        assertTrue(wild.readyForShearing())
        assertTrue(wild.shear())
        assertTrue(pokemon.hasFlagFeature("sheared"))
        assertTrue(pokemon.activeAspects.contains("sheared"))
        assertFalse(wild.readyForShearing())
        assertTrue(world.sounds.contains("minecraft:entity.sheep.shear"))
        assertTrue(world.drops.all { it.first == "minecraft:red_wool" })
        assertEquals(2, world.drops.size)

        wild.ate()
        assertFalse(pokemon.hasFlagFeature("sheared"))
        assertTrue(wild.readyForShearing())
    }

    @Test
    fun `species Molang walk speeds receive sheared and standing-on-sand variables`() {
        val world = ForagingWorld()
        val mareep = PokemonFactory.create(registry.require("mareep"), level = 20, random = Random(8))
        val wildMareep = controller(world, mareep)
        val normalMareep = mareep.form.moving.profile(mareep, wildMareep.speedVariables())
        assertTrue(mareep.setFlagFeature("sheared", true))
        val shearedMareep = mareep.form.moving.profile(mareep, wildMareep.speedVariables())
        assertTrue(shearedMareep.walkSpeed > normalMareep.walkSpeed)

        val sandile = PokemonFactory.create(registry.require("sandile"), level = 20, random = Random(9))
        val wildSandile = controller(world, sandile)
        val normalSandile = sandile.form.moving.profile(sandile, wildSandile.speedVariables())
        world.place(0, 63, 0, "sand")
        val sandSandile = sandile.form.moving.profile(sandile, wildSandile.speedVariables())
        assertTrue(sandSandile.walkSpeed > normalSandile.walkSpeed)
    }

    @Test
    fun `sheared grass eater destroys feet grass after the original eating timer`() {
        val world = ForagingWorld()
        val pos = BlockPosition(0, 64, 0)
        world.place(pos.x, pos.y, pos.z, "grass_block")
        val pokemon = PokemonFactory.create(registry.require("mareep"), level = 20, random = Random(2))
        assertTrue(pokemon.setFlagFeature("sheared", true))
        val wild = controller(world, pokemon)

        wild.tick(1L)
        assertTrue(world.animations.contains("eat"))
        for (tick in 2L..43L) wild.tick(tick)

        assertFalse(pokemon.hasFlagFeature("sheared"), "eating grass must clear the sheared flag")
        assertFalse(world.blocks.containsKey(pos), "the feet grass block must be destroyed")
    }

    @Test
    fun `unsheared grass eater does not eat until it is sheared`() {
        val world = ForagingWorld()
        val pos = BlockPosition(0, 64, 0)
        world.place(pos.x, pos.y, pos.z, "grass_block")
        val pokemon = PokemonFactory.create(registry.require("mareep"), level = 20, random = Random(3))
        val wild = controller(world, pokemon)
        for (tick in 1L..100L) wild.tick(tick)
        assertTrue(world.blocks.containsKey(pos))
        assertFalse(world.animations.contains("eat"))
    }

    @Test
    fun `fox walks to the sweet berry bush and harvests it after forty ticks`() {
        val world = ForagingWorld()
        val pos = BlockPosition(0, 64, 0)
        world.place(pos.x, pos.y, pos.z, "sweet_berry_bush")
        world.sweetBerryAge[pos] = 3
        val vulpix = registry.require("vulpix")
        assertTrue(vulpix.ai.fox)
        val pokemon = PokemonFactory.create(vulpix, level = 20, random = Random(4))
        val wild = controller(world, pokemon)

        for (tick in 1L..41L) wild.tick(tick)

        assertEquals(1, world.sweetBerryAge[pos])
        assertEquals(Identifier("minecraft", "sweet_berries"), pokemon.heldItem)
        assertEquals(listOf("minecraft:sweet_berries" to 1), world.drops)
        assertTrue(world.sounds.contains("minecraft:block.sweet_berry_bush.pick_berries"))
    }

    @Test
    fun `bee pollinates a flower for the original duration and stores nectar`() {
        val world = ForagingWorld()
        val flower = BlockPosition(0, 64, 0)
        world.flowers.add(flower)
        world.blocks[flower] = "poppy"
        // Sacc leaves keep pollination active while no hive is nearby.
        world.place(5, 64, 0, "saccharine_leaves")
        world.saccLeaves[BlockPosition(5, 64, 0)] = 0

        val combee = registry.require("combee")
        assertTrue(combee.features.contains("has_nectar"))
        assertTrue(combee.ai.bee)
        val pokemon = PokemonFactory.create(combee, level = 20, random = Random(5))
        assertFalse(pokemon.hasFlagFeature("has_nectar"))
        val wild = controller(world, pokemon)

        for (tick in 1L..620L) wild.tick(tick)

        assertTrue(pokemon.hasFlagFeature("has_nectar"))
        assertTrue(world.sounds.any { it == "minecraft:entity.bee.pollinate" })
    }

    @Test
    fun `bee deposits nectar in a reachable hive`() {
        val world = ForagingWorld()
        val hive = BlockPosition(1, 64, 0)
        world.place(hive.x, hive.y, hive.z, "beehive")
        val combee = registry.require("combee")
        val pokemon = PokemonFactory.create(combee, level = 20, random = Random(6))
        assertTrue(pokemon.setFlagFeature("has_nectar", true))
        val wild = controller(world, pokemon)

        wild.tick(1L)

        assertFalse(pokemon.hasFlagFeature("has_nectar"))
        assertEquals(1, world.hiveOccupants[hive] ?: 0)
        assertEquals(1, world.hiveHoney[hive] ?: 0)
    }

    @Test
    fun `bee deposits nectar into saccharine leaves and advances their age`() {
        val world = ForagingWorld()
        val leaves = BlockPosition(0, 64, 0)
        world.place(leaves.x, leaves.y, leaves.z, "saccharine_leaves")
        world.saccLeaves[leaves] = 0
        val combee = registry.require("combee")
        val pokemon = PokemonFactory.create(combee, level = 20, random = Random(7))
        assertTrue(pokemon.setFlagFeature("has_nectar", true))
        val wild = controller(world, pokemon)

        for (tick in 1L..320L) wild.tick(tick)

        assertFalse(pokemon.hasFlagFeature("has_nectar"))
        assertEquals(1, world.saccLeaves[leaves])
        assertNotNull(world.sounds.firstOrNull { it == "minecraft:block.beehive.drip" })
    }
}
