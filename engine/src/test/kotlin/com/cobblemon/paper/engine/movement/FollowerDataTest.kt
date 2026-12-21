package com.cobblemon.paper.engine.movement

import com.cobblemon.paper.engine.data.SpeciesRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FollowerDataTest {
    @Test
    fun `original species movement data parses walk swim and fly behaviours`() {
        val registry = SpeciesRegistry.loadFromClasspath()
        val pikachu = registry.require("pikachu")
        assertEquals("0.15", pikachu.moving.walk.walkSpeed)
        assertTrue(pikachu.moving.walk.canWalk)
        assertTrue(pikachu.moving.swim.canWalkOnWater)
        assertTrue(pikachu.moving.swim.avoidsWater)
        assertFalse(pikachu.moving.fly.canFly)
        val yellow = pikachu.moving.profile(
            com.cobblemon.paper.engine.pokemon.PokemonFactory.create(pikachu, level = 25),
        )
        assertEquals(0.105, yellow.walkSpeed, 0.002)
        assertTrue(yellow.canWalk)
        assertTrue(yellow.canWalkOnWater)
        assertTrue(yellow.avoidsWater)

        val yanma = registry.require("yanma")
        assertFalse(yanma.moving.walk.canWalk)
        assertTrue(yanma.moving.fly.canFly)
        assertTrue(yanma.moving.swim.avoidsWater)
        assertTrue(yanma.moving.canMove)

        val noctowl = registry.require("noctowl")
        assertEquals("0.3", noctowl.moving.walk.walkSpeed)
        assertTrue(noctowl.moving.fly.canFly)
        assertTrue(noctowl.moving.swim.avoidsWater)

        val haxorus = registry.require("haxorus")
        assertEquals("0.23", haxorus.moving.walk.walkSpeed)
        assertEquals(0.161, haxorus.moving.speedFor(MoveMedium.LAND, 1F), 0.002)
    }
}
