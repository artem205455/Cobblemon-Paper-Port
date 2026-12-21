package com.cobblemon.paper.engine.movement

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.sqrt

class FollowerNavigationTest {
    private class TestTerrain : FollowerTerrain {
        private val solids = HashSet<BlockPosition>()
        private val water = HashSet<BlockPosition>()
        private val lava = HashSet<BlockPosition>()
        private val hazards = HashSet<BlockPosition>()

        fun solid(x: Int, y: Int, z: Int): TestTerrain {
            solids.add(BlockPosition(x, y, z))
            return this
        }

        fun water(x: Int, y: Int, z: Int): TestTerrain {
            water.add(BlockPosition(x, y, z))
            return this
        }

        fun lava(x: Int, y: Int, z: Int): TestTerrain {
            lava.add(BlockPosition(x, y, z))
            return this
        }

        fun hazard(x: Int, y: Int, z: Int): TestTerrain {
            hazards.add(BlockPosition(x, y, z))
            return this
        }

        override fun isSolid(x: Int, y: Int, z: Int): Boolean = BlockPosition(x, y, z) in solids
        override fun isWater(x: Int, y: Int, z: Int): Boolean = BlockPosition(x, y, z) in water
        override fun isLava(x: Int, y: Int, z: Int): Boolean = BlockPosition(x, y, z) in lava
        override fun isHazard(x: Int, y: Int, z: Int): Boolean = BlockPosition(x, y, z) in hazards
    }

    private fun floor(
        terrain: TestTerrain,
        fromX: Int,
        toX: Int,
        fromZ: Int,
        toZ: Int,
        y: Int = 63,
    ) {
        for (x in fromX..toX) {
            for (z in fromZ..toZ) {
                terrain.solid(x, y, z)
            }
        }
    }

    @Test
    fun `follower paths around a wall and stops near the owner`() {
        val terrain = TestTerrain()
        floor(terrain, -8, 12, -8, 8)
        for (y in 64..66) {
            for (z in -3..3) {
                terrain.solid(1, y, z)
            }
        }
        val controller = FollowerController(
            profile = MoveProfile(),
            terrain = terrain,
            x = 0.5,
            y = 64.0,
            z = 0.5,
        )
        var state = controller.tick(6.5, 64.0, 0.5, ownerOnGround = true, nowTick = 0L)
        var wentAroundWall = false
        for (tick in 1L..300L) {
            state = controller.tick(6.5, 64.0, 0.5, ownerOnGround = true, nowTick = tick)
            if (kotlin.math.abs(state.z - 0.5) > 3.0) wentAroundWall = true
            val bx = kotlin.math.floor(state.x).toInt()
            val by = kotlin.math.floor(state.y).toInt()
            val bz = kotlin.math.floor(state.z).toInt()
            assertFalse(terrain.isSolid(bx, by, bz), "follower entered a wall at $bx,$by,$bz")
        }
        val distance = sqrt(
            (state.x - 6.5) * (state.x - 6.5) +
                (state.y - 64.0) * (state.y - 64.0) +
                (state.z - 0.5) * (state.z - 0.5),
        )
        assertTrue(distance <= 3.0, "follower should stop within the completion range, distance=$distance")
        assertTrue(wentAroundWall, "follower should go around the wall")
    }

    @Test
    fun `pathfinder steps up one block but not a two block wall`() {
        val terrain = TestTerrain()
        floor(terrain, -4, 5, -3, 3)
        terrain.solid(2, 64, 0)
        val profile = MoveProfile()
        val pathfinder = FollowerPathfinder(terrain, profile)
        val oneStep = pathfinder.findPath(BlockPosition(0, 64, 0), BlockPosition(2, 65, 0))
        assertNotNull(oneStep, "a one-block ledge must be stepped/jumped onto")
        assertTrue(oneStep!!.any { it.y == 65 }, "path must climb onto the ledge")

        val walled = TestTerrain()
        floor(walled, -4, 5, -3, 3)
        for (y in 64..65) {
            for (z in -3..3) {
                walled.solid(2, y, z)
            }
        }
        val twoBlock = FollowerPathfinder(walled, profile)
            .findPath(BlockPosition(0, 64, 0), BlockPosition(2, 66, 0))
        assertNull(twoBlock, "a non-flying follower cannot climb a two-block wall")
    }

    @Test
    fun `land species with avoidsWater routes around water while a swimmer crosses it`() {
        // A water strip at x = 1 with a dry detour around z = 3.
        val strip = TestTerrain()
        for (x in -4..5) {
            for (z in -4..4) {
                if (x == 1 && z in -2..2) continue
                strip.solid(x, 63, z)
            }
        }
        for (z in -2..2) {
            strip.water(1, 63, z)
        }
        val avoiding = MoveProfile(avoidsWater = true)
        val around = FollowerPathfinder(strip, avoiding)
            .findPath(BlockPosition(0, 64, 0), BlockPosition(2, 64, 0))
        assertNotNull(around)
        val aroundPath = around!!
        assertTrue(aroundPath.none { it.medium == MoveMedium.WATER }, "avoidsWater should avoid the water strip")
        assertTrue(aroundPath.any { it.z >= 3 || it.z <= -3 }, "path should use the dry detour")

        val swimmer = MoveProfile(avoidsWater = false, canSwimInWater = true)
        val across = FollowerPathfinder(strip, swimmer)
            .findPath(BlockPosition(0, 64, 0), BlockPosition(2, 64, 0))
        assertNotNull(across)
        assertTrue(across!!.any { it.medium == MoveMedium.WATER }, "swimmer should cross the water strip")

        val walkerOnly = MoveProfile(canWalk = true, canSwimInWater = false, avoidsWater = false)
        val blocked = FollowerPathfinder(strip, walkerOnly)
            .findPath(BlockPosition(0, 64, 0), BlockPosition(2, 64, 0))
        assertNotNull(blocked, "a walker can still use the dry detour")
        assertTrue(blocked!!.none { it.medium == MoveMedium.WATER })
    }

    @Test
    fun `flying follower reaches an airborne owner`() {
        val terrain = TestTerrain()
        floor(terrain, -4, 4, -4, 4)
        val controller = FollowerController(
            profile = MoveProfile(canFly = true),
            terrain = terrain,
            x = 0.5,
            y = 64.0,
            z = 0.5,
        )
        var state = controller.tick(0.5, 70.0, 0.5, ownerOnGround = false, nowTick = 0L)
        for (tick in 1L..160L) {
            state = controller.tick(0.5, 70.0, 0.5, ownerOnGround = false, nowTick = tick)
        }
        val distance = sqrt(
            (state.x - 0.5) * (state.x - 0.5) +
                (state.y - 70.0) * (state.y - 70.0) +
                (state.z - 0.5) * (state.z - 0.5),
        )
        assertTrue(state.y > 66.0, "flying follower should leave the ground, y=${state.y}")
        assertTrue(distance <= 3.2, "flying follower should stop near the owner, distance=$distance")
        assertEquals(MoveMedium.AIR, state.medium)
    }

    @Test
    fun `follower waits within follow distance and teleports when far away`() {
        val terrain = TestTerrain()
        floor(terrain, -60, 60, -10, 10)
        val controller = FollowerController(
            profile = MoveProfile(),
            terrain = terrain,
            x = 0.5,
            y = 64.0,
            z = 0.5,
        )
        repeat(40) { tick ->
            val state = controller.tick(4.5, 64.0, 0.5, ownerOnGround = true, nowTick = tick.toLong())
            assertFalse(state.moving, "follower must stay still inside the 5 block hysteresis")
            assertEquals(0.5, state.x, 0.0001)
        }
        val teleported = controller.tick(40.5, 64.0, 0.5, ownerOnGround = true, nowTick = 50L)
        assertTrue(teleported.teleported, "follower 40 blocks away must teleport near the owner")
        val distance = sqrt(
            (teleported.x - 40.5) * (teleported.x - 40.5) +
                (teleported.z - 0.5) * (teleported.z - 0.5),
        )
        assertTrue(distance <= 3.5, "teleport destination must be near the owner, distance=$distance")
        val after = controller.tick(40.5, 64.0, 0.5, ownerOnGround = true, nowTick = 51L)
        assertFalse(after.teleported, "teleport must have a cooldown")
    }

    @Test
    fun `move behaviour uses original species speed formula and expressions`() {
        val defaults = MoveBehaviour()
        assertEquals(0.245, defaults.speedFor(MoveMedium.LAND, 1F), 0.002)
        val pikachu = MoveBehaviour(walk = WalkBehaviour(walkSpeed = "0.15"))
        assertEquals(0.105, pikachu.speedFor(MoveMedium.LAND, 1F), 0.002)

        val conditional = MoveBehaviour(
            walk = WalkBehaviour(walkSpeed = "q.is_standing_on_blocks(2, 'minecraft:sand') ? 0.3 : 0.15"),
        )
        assertEquals(
            0.21,
            conditional.speedFor(MoveMedium.LAND, 1F, mapOf("q.is_standing_on_blocks" to 1.0)),
            0.002,
        )
        assertEquals(
            0.105,
            conditional.speedFor(MoveMedium.LAND, 1F, mapOf("q.is_standing_on_blocks" to 0.0)),
            0.002,
        )
        assertEquals(
            0.21,
            MoveBehaviour(swim = SwimBehaviour(swimSpeed = "0.3"))
                .speedFor(MoveMedium.WATER, 1F),
            0.002,
        )
        // Default SwimBehaviour has canSwimInWater = true, so the original
        // can_move expression is still true for a non-walking species.
        assertTrue(MoveBehaviour(walk = WalkBehaviour(canWalk = false)).canMove)
        assertFalse(
            MoveBehaviour(
                walk = WalkBehaviour(canWalk = false),
                swim = SwimBehaviour(canSwimInWater = false, canSwimInLava = false),
                fly = FlyBehaviour(canFly = false),
            ).canMove,
        )
        assertTrue(
            MoveBehaviour(
                walk = WalkBehaviour(canWalk = false),
                fly = FlyBehaviour(canFly = true),
            ).canMove,
        )
    }

    @Test
    fun `release spot is placed in front of the player and safe spots avoid solid blocks`() {
        val terrain = TestTerrain()
        floor(terrain, -8, 8, -8, 8)
        terrain.solid(0, 64, 0)
        terrain.solid(0, 65, 0)
        val profile = MoveProfile()
        val release = FollowerPlacement.findReleaseSpot(
            profile,
            terrain,
            centerX = 0.5,
            centerY = 64.0,
            centerZ = 0.5,
            yawDegrees = 0F,
            distance = 3.0,
            ownerOnGround = true,
        )
        assertNotNull(release)
        val releaseSpot = release!!
        assertEquals(64, releaseSpot.y)
        assertEquals(MoveMedium.LAND, releaseSpot.medium)
        assertFalse(terrain.isSolid(releaseSpot.x, 64, releaseSpot.z))
        assertTrue(releaseSpot.z >= 2, "release should prefer a spot in front of the player")

        val safe = FollowerPlacement.findSafeSpot(
            profile,
            terrain,
            centerX = 0.5,
            centerY = 64.0,
            centerZ = 0.5,
            radius = 3,
            includeCenter = true,
        )
        assertNotNull(safe)
        val safeSpot = safe!!
        assertFalse(terrain.isSolid(safeSpot.x, safeSpot.y, safeSpot.z))
    }
}
