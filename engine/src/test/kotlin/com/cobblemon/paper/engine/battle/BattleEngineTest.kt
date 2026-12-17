package com.cobblemon.paper.engine.battle

import com.cobblemon.paper.engine.TestFixtures
import com.cobblemon.paper.engine.moves.MoveRegistry
import com.cobblemon.paper.engine.stats.Stats
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.random.Random

class BattleEngineTest {
    private val moves = MoveRegistry.builtin()
    private val damageCalculator = DamageCalculator(moves)
    private val engine = BattleEngine(moves)

    private fun balancedSpecies(id: String, types: List<String> = listOf("normal")) =
        TestFixtures.species(
            id = id,
            types = types,
            baseStats = Stats.PERMANENT.associateWith { 100 },
        )

    @Test
    fun `damage calculator applies stab and type effectiveness`() {
        val waterAttacker = TestFixtures.pokemon(balancedSpecies("attacker", listOf("water")), level = 50)
        val nonWaterAttacker = TestFixtures.pokemon(balancedSpecies("normalattacker", listOf("normal")), level = 50)
        val fireDefender = TestFixtures.pokemon(balancedSpecies("firedender", listOf("fire")), level = 50)
        val normalDefender = TestFixtures.pokemon(balancedSpecies("normaldefender", listOf("normal")), level = 50)
        val watergun = moves.require("watergun")

        val againstFire = damageCalculator.calculate(
            BattlePokemon(waterAttacker),
            BattlePokemon(fireDefender),
            watergun,
            critical = false,
            randomFactor = 1F,
        )
        val againstNormal = damageCalculator.calculate(
            BattlePokemon(waterAttacker),
            BattlePokemon(normalDefender),
            watergun,
            critical = false,
            randomFactor = 1F,
        )
        val noStab = damageCalculator.calculate(
            BattlePokemon(nonWaterAttacker),
            BattlePokemon(fireDefender),
            watergun,
            critical = false,
            randomFactor = 1F,
        )

        assertEquals(2F, againstFire.effectiveness, 0.001F)
        assertEquals(1.5F, againstFire.stab, 0.001F)
        assertEquals(1F, noStab.stab, 0.001F)
        assertEquals(1F, againstNormal.effectiveness, 0.001F)
        assertTrue(againstFire.damage > againstNormal.damage)
        assertTrue(againstFire.damage > noStab.damage)
        assertFalse(againstFire.immune)
    }

    @Test
    fun `turn order, faint, experience and pp consumption work`() {
        val attackerSpecies = TestFixtures.species(
            id = "fastattacker",
            types = listOf("electric"),
            baseStats = Stats.PERMANENT.associateWith { 80 } + mapOf(
                Stats.SPEED to 200,
                Stats.SPECIAL_ATTACK to 150,
            ),
        )
        val defenderSpecies = TestFixtures.species(
            id = "slowdefender",
            baseStats = Stats.PERMANENT.associateWith { 50 } + mapOf(Stats.SPEED to 10),
        )
        val attacker = TestFixtures.pokemon(
            attackerSpecies,
            level = 50,
            moves = listOf("thunderbolt"),
        )
        val defender = TestFixtures.pokemon(
            defenderSpecies,
            level = 5,
            moves = listOf("tackle"),
            health = 1,
        )
        val experienceBefore = attacker.experience
        val battle = engine.startBattle(
            UUID.randomUUID(), listOf(attacker),
            UUID.randomUUID(), listOf(defender),
        )

        val events = engine.turn(
            battle,
            BattleAction.Move(0, 0),
            BattleAction.Move(1, 0),
            Random(1),
        )

        assertTrue(battle.ended)
        assertEquals(0, battle.winner)
        assertEquals(0, defender.currentHealth)
        assertTrue(events.any { it is BattleEvent.MoveUsed && it.side == 0 && it.damage > 0 })
        assertTrue(events.any { it is BattleEvent.Fainted && it.side == 1 })
        assertTrue(events.any { it is BattleEvent.BattleEnded && it.winner == 0 })
        assertTrue(events.any { it is BattleEvent.Message && it.text.contains("experience points") })
        assertTrue(attacker.experience > experienceBefore)
        assertEquals(14, attacker.moves[0].pp)
    }

    @Test
    fun `burn halves physical damage`() {
        val attackerSpecies = balancedSpecies("burnattacker")
        val defenderSpecies = balancedSpecies("burndefender")
        val normal = TestFixtures.pokemon(attackerSpecies, level = 50)
        val burned = TestFixtures.pokemon(attackerSpecies, level = 50, status = "burn")
        val defender = TestFixtures.pokemon(defenderSpecies, level = 50)
        val tackle = moves.require("tackle")

        val normalDamage = damageCalculator.calculate(
            BattlePokemon(normal),
            BattlePokemon(defender),
            tackle,
            critical = false,
            randomFactor = 1F,
        ).damage
        val burnDamage = damageCalculator.calculate(
            BattlePokemon(burned),
            BattlePokemon(defender),
            tackle,
            critical = false,
            randomFactor = 1F,
        ).damage

        assertTrue(normalDamage > 0)
        assertTrue(burnDamage > 0)
        assertTrue(burnDamage < normalDamage)
        assertTrue(burnDamage <= normalDamage / 2 + 1)
        assertTrue(BattlePokemon.isBurned(burned.status))
    }

    @Test
    fun `poison deals end of turn damage and does not end the battle`() {
        val species = TestFixtures.species("poisonmon", moves = listOf("1:growl"))
        val poisoned = TestFixtures.pokemon(species, level = 50, moves = listOf("growl"), status = "poison")
        val defender = TestFixtures.pokemon(species, level = 50, moves = listOf("growl"))
        val before = poisoned.currentHealth
        val expectedDamage = maxOf(1, poisoned.maxHealth / 8)
        val battle = engine.startBattle(
            UUID.randomUUID(), listOf(poisoned),
            UUID.randomUUID(), listOf(defender),
        )

        val events = engine.turn(
            battle,
            BattleAction.Move(0, 0),
            BattleAction.Move(1, 0),
            Random(1),
        )

        assertEquals(before - expectedDamage, poisoned.currentHealth)
        assertFalse(battle.ended)
        assertTrue(events.any { it is BattleEvent.Damage && it.side == 0 && it.source == "poison" })
        assertTrue(events.any { it is BattleEvent.TurnEnded })
    }

    @Test
    fun `switching changes the active pokemon and clears its stages`() {
        val species = TestFixtures.species("switchmon", moves = listOf("1:growl"))
        val first = TestFixtures.pokemon(species, level = 50, moves = listOf("growl"))
        val second = TestFixtures.pokemon(species, level = 50, moves = listOf("growl"))
        val opponent = TestFixtures.pokemon(species, level = 50, moves = listOf("growl"))
        val battle = engine.startBattle(
            UUID.randomUUID(), listOf(first, second),
            UUID.randomUUID(), listOf(opponent),
        )
        val firstActive = battle.sides[0].active()
        firstActive.boost(Stats.ATTACK, 2)

        val events = engine.turn(
            battle,
            BattleAction.Switch(0, 1),
            BattleAction.Move(1, 0),
            Random(1),
        )

        assertNotSame(firstActive, battle.sides[0].active())
        assertEquals(1, battle.sides[0].activeIndex)
        assertEquals(0, firstActive.stage(Stats.ATTACK))
        assertEquals(-1, battle.sides[0].active().stage(Stats.ATTACK))
        assertTrue(events.any { it is BattleEvent.Switched && it.side == 0 && it.partyIndex == 1 })
        assertFalse(battle.ended)
    }

    @Test
    fun `forfeit ends the battle in favour of the other side`() {
        val species = TestFixtures.species("forfeitmon", moves = listOf("1:tackle"))
        val a = TestFixtures.pokemon(species, level = 50, moves = listOf("tackle"))
        val b = TestFixtures.pokemon(species, level = 50, moves = listOf("tackle"))
        val battle = engine.startBattle(
            UUID.randomUUID(), listOf(a),
            UUID.randomUUID(), listOf(b),
        )

        val events = engine.turn(battle, BattleAction.Forfeit(0), BattleAction.Move(1, 0), Random(1))

        assertTrue(battle.ended)
        assertEquals(1, battle.winner)
        assertTrue(events.any { it is BattleEvent.BattleEnded && it.winner == 1 })
    }

    @Test
    fun `healing moves restore health and report the heal`() {
        val species = TestFixtures.species("healmon", moves = listOf("1:recover", "1:growl"))
        val healer = TestFixtures.pokemon(
            species,
            level = 50,
            moves = listOf("recover"),
            health = 1,
        )
        val opponent = TestFixtures.pokemon(species, level = 50, moves = listOf("growl"))
        val before = healer.currentHealth
        val battle = engine.startBattle(
            UUID.randomUUID(), listOf(healer),
            UUID.randomUUID(), listOf(opponent),
        )

        val events = engine.turn(
            battle,
            BattleAction.Move(0, 0),
            BattleAction.Move(1, 0),
            Random(1),
        )

        assertTrue(healer.currentHealth > before)
        assertNotNull(events.firstOrNull { it is BattleEvent.Healed && it.side == 0 })
        assertFalse(battle.ended)
    }
}
