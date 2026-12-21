package com.cobblemon.paper.engine.behaviour

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.visual.Molang
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.random.Random

class OwnedBehaviourTest {
    companion object {
        private lateinit var registry: SpeciesRegistry

        @JvmStatic
        @BeforeAll
        fun load() {
            registry = SpeciesRegistry.loadFromClasspath()
        }
    }

    @Test
    fun `pasture roam box uses the original 32 block box and block centers`() {
        val box = RoamBox.around(10, 64, -5)
        assertEquals(10.5 - 32, box.minX, 1e-9)
        assertEquals(64.0 - 32, box.minY, 1e-9)
        assertEquals(10.5 + 32, box.maxX, 1e-9)
        assertEquals(64.0 + 32, box.maxY, 1e-9)
        assertTrue(box.canRoamTo(10, 64, -5))
        assertTrue(box.canRoamTo(41, 90, -5))
        assertFalse(box.canRoamTo(43, 64, -5))
        assertFalse(box.contains(10.5, 64.0, -5.0 - 33.0))
    }

    @Test
    fun `defend owner sensor ignores players and picks nearest visible attacker`() {
        val candidates = listOf(
            OwnedAttacker("player", 1.0, 64.0, 1.0, true, true, true, true, true, true, 1.0),
            OwnedAttacker("far", 5.0, 64.0, 5.0, false, true, true, false, true, false, 25.0),
            OwnedAttacker("near", 2.0, 64.0, 2.0, false, true, true, true, false, false, 4.0),
            OwnedAttacker("hidden", 0.5, 64.0, 0.5, false, true, false, true, true, true, 0.25),
            OwnedAttacker("dead", 0.2, 64.0, 0.2, false, false, true, true, true, true, 0.04),
        )
        val nearest = OwnedTaskRules.nearestOwnerAttacker(candidates)
        assertNotNull(nearest)
        assertEquals("near", nearest?.id)
        assertTrue(OwnedTaskRules.shouldAdoptAttackTarget(hasAttackTarget = false, hasAttacker = true))
        assertFalse(OwnedTaskRules.shouldAdoptAttackTarget(hasAttackTarget = true, hasAttacker = true))
    }

    @Test
    fun `owned behaviours require non-wild party or pasture conditions`() {
        assertTrue(OwnedTaskRules.appliesOwnedFollow(isWild = false))
        assertFalse(OwnedTaskRules.appliesOwnedFollow(isWild = true))
        assertTrue(OwnedTaskRules.appliesSleepOnBed(isWild = false, willSleepOnBed = true))
        assertFalse(OwnedTaskRules.appliesSleepOnBed(isWild = true, willSleepOnBed = true))
        assertTrue(OwnedTaskRules.appliesPastureConflict(false, isPastured = true, conflictEnabled = true))
        assertFalse(OwnedTaskRules.appliesPastureConflict(false, isPastured = true, conflictEnabled = false))
        assertTrue(OwnedTaskRules.appliesDefendOwner(false, isInParty = true, willDefendOwner = true))
        assertFalse(OwnedTaskRules.appliesDefendOwner(false, isInParty = false, willDefendOwner = true))
    }

    @Test
    fun `peaceful difficulty switches out of fight and bed sleeping follows owner`() {
        assertTrue(OwnedTaskRules.shouldSwitchToFight(hasAttackTarget = true, peaceful = false))
        assertFalse(OwnedTaskRules.shouldSwitchToFight(hasAttackTarget = true, peaceful = true))
        assertFalse(OwnedTaskRules.shouldSwitchToFight(hasAttackTarget = false, peaceful = false))
        assertTrue(OwnedTaskRules.shouldSwitchFromFight(hasAttackTarget = false))
        assertTrue(OwnedTaskRules.shouldGoToTrainerBed(ownerSleeping = true, ownerDistance = 12.0))
        assertFalse(OwnedTaskRules.shouldGoToTrainerBed(ownerSleeping = true, ownerDistance = 12.01))
        assertTrue(OwnedTaskRules.shouldSleepOnBed(true, 1.2, onBedBlock = true, hasWalkTarget = false))
        assertFalse(OwnedTaskRules.shouldSleepOnBed(true, 1.2, onBedBlock = false, hasWalkTarget = false))
        assertFalse(OwnedTaskRules.shouldSleepOnBed(true, 1.2, onBedBlock = true, hasWalkTarget = true))
        assertTrue(OwnedTaskRules.shouldWakeFromTrainerBed(ownerSleeping = false))
    }

    @Test
    fun `pasture conflict targets hostile mobs inside the tether`() {
        val box = RoamBox.around(0, 64, 0)
        val mobs = listOf(
            HostileMob("zombie", 4.0, 64.0, 4.0, alive = true, isMob = true, isEnemy = true),
            HostileMob("creeper", 1.0, 64.0, 1.0, true, true, true, isCreeper = true),
            HostileMob("slime", 1.0, 64.0, 1.0, true, true, true, isSlime = true),
            HostileMob("piglin", 1.0, 64.0, 1.0, true, true, true, isPiglin = true),
            HostileMob("far", 40.0, 64.0, 0.0, true, true, true),
            HostileMob("passive", 1.0, 64.0, 1.0, true, true, isEnemy = false),
        )
        val target = OwnedTaskRules.nearestHostile(0.5, 64.0, 0.5, mobs, box)
        assertEquals("zombie", target?.id)
        assertTrue(OwnedTaskRules.shouldKeepTarget(target, box))
        assertFalse(OwnedTaskRules.shouldKeepTarget(mobs[4], box))
        assertNull(OwnedTaskRules.nearestHostile(0.5, 64.0, 0.5, mobs.filter { it.id != "zombie" }, box))
    }

    @Test
    fun `item interaction config parses desired items from original species json`() {
        val json = JsonParser.parseString(
            """
            {
              "name": "test",
              "configurations": [
                {
                  "type": "apply_behaviours",
                  "condition": "true",
                  "behaviours": ["cobblemon:test"]
                }
              ]
            }
            """.trimIndent(),
        ).asJsonObject
        assertNotNull(json)
        val behaviour = WildBehaviour.parse(
            JsonParser.parseString(
                """
                {
                  "resting": {"willSleepOnBed": true},
                  "itemInteract": {
                    "desiredItems": [
                      {"item": "minecraft:glass_bottle", "pickupPriority": -1},
                      {"item": "#minecraft:fox_food", "pickupPriority": 5, "fullnessValue": 2},
                      {"item": "minecraft:potion", "pickupPriority": 1, "returnItem": "minecraft:glass_bottle", "fullnessValue": 10}
                    ]
                  }
                }
                """.trimIndent(),
            ).asJsonObject,
        )!!
        assertTrue(behaviour.resting.willSleepOnBed)
        assertEquals(3, behaviour.pickupItems.size)
        assertEquals(-1, behaviour.pickupItems[0].pickupPriority)
        assertEquals("minecraft:fox_food", behaviour.pickupItems[1].tag)
        assertEquals("minecraft:glass_bottle", behaviour.pickupItems[2].returnItem)
        assertEquals(10, behaviour.pickupItems[2].fullnessValue)
    }

    @Test
    fun `pickup rules preserve priority, reach, eating cooldown and return items`() {
        val items = listOf(
            ObtainableItem(item = "minecraft:glass_bottle", pickupPriority = -1),
            ObtainableItem(tag = "minecraft:fox_food", pickupPriority = 5, fullnessValue = 2),
            ObtainableItem(item = "minecraft:potion", pickupPriority = 1, fullnessValue = 10, returnItem = "minecraft:glass_bottle"),
        )
        assertEquals(0, PickupRules.heldPriority(items, "minecraft:stone"))
        assertEquals(1, PickupRules.heldPriority(items, "minecraft:potion"))
        assertEquals(5, PickupRules.heldPriority(
            items,
            "minecraft:sweet_berries",
            tagMatches = { it == "minecraft:fox_food" },
        ))
        assertTrue(PickupRules.canSearch(mobGriefing = true, canDropHeldItem = true, disableWalkMemory = false))
        assertFalse(PickupRules.canSearch(mobGriefing = false, canDropHeldItem = true, disableWalkMemory = false))
        assertTrue(PickupRules.isWanted(items, 0, "minecraft:potion", 4.0, lineOfSight = true))
        assertFalse(PickupRules.isWanted(items, 1, "minecraft:potion", 4.0, lineOfSight = true))
        assertFalse(PickupRules.isWanted(items, 0, "minecraft:potion", 17.0, lineOfSight = true))
        assertTrue(PickupRules.canPickUp(true, true, 1.4, 1.5, true))
        assertFalse(PickupRules.canPickUp(true, true, 1.6, 1.5, true))
        assertTrue(PickupRules.canStartEating("minecraft:potion", true, true, busy = false, full = false))
        assertFalse(PickupRules.canStartEating("minecraft:potion", true, false, busy = false, full = false))
        assertTrue(PickupRules.canContinueEating(hasHeldItem = true, full = false, busy = false))
        assertFalse(PickupRules.canContinueEating(hasHeldItem = false, full = false, busy = false))
        val returned = PickupRules.finishEating("minecraft:potion", null, items[2], resultPriority = 1)
        assertEquals("minecraft:glass_bottle", returned.itemId)
        assertEquals(10, returned.fullness)
        assertFalse(returned.dropItem)
        val dropped = PickupRules.finishEating("minecraft:glass_bottle", "minecraft:glass_bottle", null, resultPriority = 0)
        assertNull(dropped.itemId)
        assertFalse(dropped.dropItem)
        val negative = PickupRules.finishEating("minecraft:potion", "minecraft:bowl", null, resultPriority = -1)
        assertEquals("minecraft:bowl", negative.itemId)
        assertTrue(negative.dropItem)
    }

    @Test
    fun `fox pickup config adds original fox food, regular food and generic item`() {
        val vulpix = PokemonFactory.create(registry.require("vulpix"), level = 20, random = Random(1))
        assertTrue(vulpix.species.ai.fox)
        val items = PickupRules.effectiveItems(vulpix)
        assertEquals(5, items[0].pickupPriority)
        assertEquals("minecraft:fox_food", items[0].tag)
        assertEquals(4, items[1].pickupPriority)
        assertEquals("q.item.is_food()", items[1].condition)
        assertEquals(1, items[2].pickupPriority)
        assertTrue(items.any { it.item == "minecraft:glass_bottle" && it.pickupPriority == -1 })
    }

    @Test
    fun `fox species itemInteract desired items are loaded into form behaviour`() {
        val vulpix = registry.require("vulpix")
        val items = vulpix.behaviour.pickupItems
        assertTrue(items.isNotEmpty())
        assertTrue(items.any { it.item == "minecraft:glass_bottle" && it.pickupPriority == -1 })
        assertTrue(items.any { it.item == "minecraft:potion" && it.returnItem == "minecraft:glass_bottle" })
        val pokemon = PokemonFactory.create(vulpix, level = 20, random = Random(2))
        assertEquals(items.size, pokemon.form.behaviour.pickupItems.size)
    }

    @Test
    fun `saccharine log safe move searches in front and descends to a safe spot`() {
        val asked = mutableListOf<Triple<Int, Int, Int>>()
        val safe = setOf(Triple(1, 62, 0))
        val spot = SaccharineLogRules.attemptSafeMove(
            startX = 0,
            startY = 64,
            startZ = 0,
            directionX = 1,
            directionY = 0,
            directionZ = 0,
            isSafe = { x, y, z ->
                asked.add(Triple(x, y, z))
                Triple(x, y, z) in safe
            },
        )
        assertEquals(Triple(1, 62, 0), spot)
        assertFalse(asked.any { it.first < 1 }, "search stays in front of the log")
        assertTrue(asked.any { it == Triple(1, 64, 0) })
    }

    @Test
    fun `saccharine log applies honey drenched, hidden ability and rare rolls`() {
        val eevee = registry.require("eevee")
        val pokemon = PokemonFactory.create(eevee, level = 20, random = Random(3))
        assertTrue(pokemon.form.abilityPool.hidden.isNotEmpty())
        assertTrue(SaccharineLogRules.shouldAffectSpawn(false, false))
        assertFalse(SaccharineLogRules.shouldAffectSpawn(true, false))
        assertTrue(SaccharineLogRules.applyForcedAspect(pokemon))
        assertFalse(SaccharineLogRules.applyForcedAspect(pokemon))
        assertTrue("honey_drenched" in pokemon.activeAspects)
        assertTrue(SaccharineLogRules.applyHiddenAbility(pokemon, Random(1), chance = 1.0))
        assertTrue(pokemon.abilityIsHidden)
        assertFalse(SaccharineLogRules.applyHiddenAbility(pokemon, Random(1), chance = 0.0))
        assertTrue(SaccharineLogRules.rollHiddenAbility(Random(1), chance = 1.0))
        assertFalse(SaccharineLogRules.rollHiddenAbility(Random(1), chance = 0.0))
        assertTrue(SaccharineLogRules.rollOneIn(Random(1), 1))
        assertFalse(SaccharineLogRules.rollOneIn(Random(1), 0))
        assertFalse(SaccharineLogRules.rollShiny(Random(1), shiny = true, chance = 1))
        assertFalse(SaccharineLogRules.rollAlpha(Random(1), isAlpha = true, chance = 1))
        val range = SaccharineLogRules.detectionSearchRange(10.0, 10.0)
        assertTrue(range >= 32)
        assertTrue(SaccharineLogRules.isWithinDetectionRange(0.0, 64.0, 0.0, 20.0, 64.0, 0.0))
        assertFalse(SaccharineLogRules.isWithinDetectionRange(0.0, 64.0, 0.0, 40.0, 64.0, 0.0))
    }

    @Test
    fun `wool visibility hides and restores original sheep wool bones`() {
        assertTrue(WoolVisibility.hiddenBones("mareep", sheared = true).contains("wool"))
        assertTrue(WoolVisibility.hiddenBones("mareep", sheared = false).isEmpty())
        assertTrue(WoolVisibility.hiddenBones("wooloo", sheared = true).contains("wool_shearable"))
        assertEquals(
            setOf("wool_shearable", "neck_wool_shearable"),
            WoolVisibility.hiddenBones("dubwool", sheared = true),
        )
        assertEquals(listOf("ground_walk_sheared", "ground_walk"), WoolVisibility.preferredWalkClips("mareep", true))
        assertEquals(listOf("ground_walk"), WoolVisibility.preferredWalkClips("mareep", false))
        assertEquals(listOf("eat"), WoolVisibility.eatClips("wooloo"))
        assertEquals(listOf("eat"), WoolVisibility.eatClips("dubwool"))
        assertTrue(WoolVisibility.eatClips("mareep").isEmpty())
        assertEquals(listOf("sleep"), WoolVisibility.poseClips("dubwool", "sleep"))
        assertEquals(listOf("faint"), WoolVisibility.poseClips("dubwool", "faint"))
    }

    @Test
    fun `owned target expression helpers stay compatible with original species data`() {
        val mareep = PokemonFactory.create(registry.require("mareep"), level = 20, random = Random(4))
        assertTrue(mareep.setFlagFeature("sheared", true))
        assertTrue(Molang.eval("q.has_aspect('sheared')", mapOf("q.has_aspect" to 1.0)) > 0.5)
        assertEquals("mareep", Identifier.cobblemon("mareep").path)
    }
}
