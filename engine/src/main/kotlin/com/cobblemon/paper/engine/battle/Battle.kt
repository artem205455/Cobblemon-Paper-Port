/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Server-side singles battle engine. Move data, type chart and experience
 * formulas come from the loaded Cobblemon/Showdown data; world/visual effects
 * are emitted as [BattleEvent]s for the Paper adapter.
 */
package com.cobblemon.paper.engine.battle

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.experience.ExperienceCalculator
import com.cobblemon.paper.engine.experience.ExperienceGainContext
import com.cobblemon.paper.engine.experience.StandardExperienceCalculator
import com.cobblemon.paper.engine.moves.DamageCategory
import com.cobblemon.paper.engine.moves.MoveRegistry
import com.cobblemon.paper.engine.moves.MoveTemplate
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.stats.Stat
import com.cobblemon.paper.engine.stats.Stats
import com.cobblemon.paper.engine.types.ElementalType
import com.cobblemon.paper.engine.types.TypeEffectiveness
import java.util.UUID
import java.util.Locale
import kotlin.math.floor
import kotlin.math.max
import kotlin.random.Random

/** One active Pokémon of a battle, wrapping the persistent Pokémon model. */
class BattlePokemon(val pokemon: Pokemon) {
    private val stages = mutableMapOf<Stat, Int>()
    var flinched: Boolean = false
    var protected: Boolean = false
    var chargingMove: Identifier? = null
    var lastMove: Identifier? = null

    fun stage(stat: Stat): Int = stages[stat] ?: 0

    fun boost(stat: Stat, delta: Int): Int {
        val before = stage(stat)
        val after = (before + delta).coerceIn(MIN_STAGE, MAX_STAGE)
        stages[stat] = after
        return after - before
    }

    fun clearStages() {
        stages.clear()
    }

    fun resetTurn() {
        flinched = false
        protected = false
    }

    /**
     * Battle stat after stat stages, paralysis speed drop and critical rules.
     * The original formulas operate on the permanent stats computed by
     * [CobblemonStatProvider].
     */
    fun stat(
        stat: Stat,
        ignoreNegative: Boolean = false,
        ignorePositive: Boolean = false,
    ): Int {
        var stage = stage(stat)
        if (ignoreNegative && stage < 0) stage = 0
        if (ignorePositive && stage > 0) stage = 0
        var value = pokemon.getStat(stat).toDouble() * stageMultiplier(stage)
        val status = pokemon.status?.lowercase(Locale.ROOT)
        if (stat == Stats.SPEED && (status == "paralysis" || status == "paralyzed")) {
            value *= 0.5
        }
        return max(1, value.toInt())
    }

    companion object {
        const val MIN_STAGE = -6
        const val MAX_STAGE = 6

        fun stageMultiplier(stage: Int): Double = when (stage.coerceIn(MIN_STAGE, MAX_STAGE)) {
            -6 -> 2.0 / 8.0
            -5 -> 2.0 / 7.0
            -4 -> 2.0 / 6.0
            -3 -> 2.0 / 5.0
            -2 -> 2.0 / 4.0
            -1 -> 2.0 / 3.0
            0 -> 1.0
            1 -> 3.0 / 2.0
            2 -> 4.0 / 2.0
            3 -> 5.0 / 2.0
            4 -> 6.0 / 2.0
            5 -> 7.0 / 2.0
            6 -> 8.0 / 2.0
            else -> 1.0
        }

        fun isBurned(status: String?): Boolean =
            status?.lowercase(Locale.ROOT) == "burn"

        fun isParalyzed(status: String?): Boolean {
            val normalized = status?.lowercase(Locale.ROOT)
            return normalized == "paralysis" || normalized == "paralyzed"
        }
    }
}

class BattleSide(
    val index: Int,
    val owner: UUID? = null,
    val party: MutableList<BattlePokemon>,
    var activeIndex: Int = 0,
) {
    init {
        require(index == 0 || index == 1) { "Battle side index must be 0 or 1" }
        require(party.isNotEmpty()) { "Battle side $index has no Pokémon" }
        require(activeIndex in party.indices) { "Active index $activeIndex outside party" }
    }

    fun active(): BattlePokemon = party[activeIndex]

    fun hasAvailable(): Boolean = party.any { !it.pokemon.isFainted }

    fun firstAvailableIndex(): Int = party.indexOfFirst { !it.pokemon.isFainted }
}

sealed interface BattleAction {
    val side: Int

    data class Move(override val side: Int, val moveSlot: Int) : BattleAction
    data class Switch(override val side: Int, val partyIndex: Int) : BattleAction
    data class Forfeit(override val side: Int) : BattleAction
}

sealed interface BattleEvent {
    data class TurnStarted(val turn: Int) : BattleEvent
    data class MoveUsed(
        val side: Int,
        val move: Identifier,
        val targetSide: Int,
        val hit: Boolean,
        val damage: Int,
        val effectiveness: Float,
        val critical: Boolean,
        val immune: Boolean = false,
    ) : BattleEvent

    data class Damage(
        val side: Int,
        val amount: Int,
        val remainingHp: Int,
        val source: String,
    ) : BattleEvent

    data class Healed(val side: Int, val amount: Int, val remainingHp: Int) : BattleEvent
    data class StatChanged(val side: Int, val stat: Stat, val stages: Int, val totalStages: Int) : BattleEvent
    data class StatusChanged(val side: Int, val status: String?) : BattleEvent
    data class Switched(val side: Int, val partyIndex: Int) : BattleEvent
    data class Fainted(val side: Int) : BattleEvent
    data class Message(val text: String) : BattleEvent
    data class TurnEnded(val turn: Int) : BattleEvent
    data class BattleEnded(val winner: Int?) : BattleEvent
}

class Battle(
    val id: UUID = UUID.randomUUID(),
    val sides: List<BattleSide>,
    var turn: Int = 0,
    var ended: Boolean = false,
    var winner: Int? = null,
) {
    init {
        require(sides.size == 2) { "Only two-sided battles are supported" }
        require(sides[0].index == 0 && sides[1].index == 1) { "Battle sides must be indexed 0 and 1" }
    }

    fun active(side: Int): BattlePokemon = sides[side].active()

    fun opponent(side: Int): BattleSide = sides[1 - side]
}

data class DamageResult(
    val damage: Int,
    val effectiveness: Float,
    val stab: Float,
    val critical: Boolean,
    val immune: Boolean,
)

/**
 * Gen V+ damage calculation. Type chart, stats, categories, accuracy, status
 * and stat stages follow the original games; ability modifiers cover the
 * common battle abilities represented by the current data.
 */
class DamageCalculator(private val moveRegistry: MoveRegistry) {

    fun calculate(
        attacker: BattlePokemon,
        defender: BattlePokemon,
        move: MoveTemplate,
        critical: Boolean = false,
        randomFactor: Float = 1F,
    ): DamageResult {
        if (move.category == DamageCategory.STATUS || move.power <= 0) {
            return DamageResult(0, 1F, 1F, critical, false)
        }

        val attackerTypes = attacker.pokemon.form.types.mapNotNull(ElementalType::fromIdentifier)
        val defenderTypes = defender.pokemon.form.types.mapNotNull(ElementalType::fromIdentifier)
        val moveType = ElementalType.fromIdentifier(move.type)
        var effectiveness = if (moveType == null) 1F else TypeEffectiveness.multiplier(moveType, defenderTypes)
        val attackerAbility = attacker.pokemon.ability?.path?.lowercase(Locale.ROOT)
        val defenderAbility = defender.pokemon.ability?.path?.lowercase(Locale.ROOT)

        if (moveType != null && isAbilityImmune(defenderAbility, moveType)) {
            effectiveness = 0F
        }
        if (effectiveness <= 0F) {
            return DamageResult(0, 0F, 1F, critical, true)
        }

        val stab = if (attackerTypes.any { it == moveType }) {
            if (attackerAbility == "adaptability") 2F else 1.5F
        } else {
            1F
        }

        // Fixed-damage moves (Seismic Toss, Night Shade, Dragon Rage, Sonic Boom).
        if (move.power == 1) {
            val fixed = when (move.id.path) {
                "seismictoss", "nightshade" -> attacker.pokemon.level
                "dragonrage" -> 40
                "sonicboom" -> 20
                "psywave" -> attacker.pokemon.level
                else -> attacker.pokemon.level
            }
            return DamageResult(fixed, effectiveness, stab, critical, false)
        }

        val physical = move.category == DamageCategory.PHYSICAL
        val attackStat = attacker.stat(
            if (physical) Stats.ATTACK else Stats.SPECIAL_ATTACK,
            ignoreNegative = critical,
        )
        val defenceStat = defender.stat(
            if (physical) Stats.DEFENCE else Stats.SPECIAL_DEFENCE,
            ignorePositive = critical,
        )

        var base = floor(2.0 * attacker.pokemon.level / 5.0 + 2.0)
        base = floor(base * move.power * attackStat / max(1, defenceStat))
        base = floor(base / 50.0) + 2.0

        var modifier = 1.0
        if (critical) modifier *= 1.5
        modifier *= randomFactor.coerceIn(0.85F, 1.0F).toDouble()
        modifier *= stab.toDouble()
        modifier *= effectiveness.toDouble()
        if (physical && BattlePokemon.isBurned(attacker.pokemon.status) && attackerAbility != "guts") {
            modifier *= 0.5
        }

        // Attacker abilities.
        if (attackerAbility == "technician" && move.power <= 60) modifier *= 1.5
        if (attackerAbility == "toughclaws" && move.contact) modifier *= 1.3
        if (attackerAbility == "ironfist" && move.punch) modifier *= 1.2
        if (attackerAbility == "sharpness" && move.slicing) modifier *= 1.5
        if (attackerAbility == "strongjaw" && move.id.path.contains("fang")) modifier *= 1.5
        if (attackerAbility == "megalauncher" && (move.id.path.contains("pulse") || move.id.path.contains("aura"))) {
            modifier *= 1.5
        }
        if (attackerAbility == "sheerforce" && (move.status != null || move.statChanges.isNotEmpty())) {
            modifier *= 1.3
        }
        if (attackerAbility == "tintedlens" && effectiveness < 1F) modifier *= 2.0
        if (attackerAbility == "sniper" && critical) modifier *= 1.5

        // Defender abilities.
        if ((defenderAbility == "filter" || defenderAbility == "solidrock") && effectiveness > 1F) {
            modifier *= 0.75
        }
        if (defenderAbility == "multiscale" &&
            defender.pokemon.currentHealth >= defender.pokemon.maxHealth
        ) {
            modifier *= 0.5
        }
        if (defenderAbility == "furcoat" && physical) modifier *= 0.5
        if (defenderAbility == "icescales" && !physical) modifier *= 0.5
        if ((defenderAbility == "heatproof" || defenderAbility == "waterbubble" || defenderAbility == "thickfat") &&
            moveType != null && (moveType == ElementalType.FIRE || (defenderAbility == "thickfat" && moveType == ElementalType.ICE))
        ) {
            modifier *= 0.5
        }

        val damage = floor(base * modifier).toInt().coerceAtLeast(1)
        return DamageResult(damage, effectiveness, stab, critical, false)
    }

    private fun isAbilityImmune(ability: String?, moveType: ElementalType): Boolean = when (ability) {
        "waterabsorb", "stormdrain", "dryskin" -> moveType == ElementalType.WATER
        "voltabsorb", "lightningrod", "motordrive" -> moveType == ElementalType.ELECTRIC
        "flashfire", "wellbakedbody" -> moveType == ElementalType.FIRE
        "sapsipper" -> moveType == ElementalType.GRASS
        "levitate", "eartheater" -> moveType == ElementalType.GROUND
        else -> false
    }
}

/**
 * Turn-based singles battle engine. Both actions are submitted together for a
 * turn; switches resolve before moves, then moves run by priority and speed.
 */
class BattleEngine(
    private val moveRegistry: MoveRegistry,
    private val damageCalculator: DamageCalculator = DamageCalculator(moveRegistry),
    private val experienceCalculator: ExperienceCalculator = StandardExperienceCalculator,
) {

    fun startBattle(
        owner0: UUID?,
        party0: List<Pokemon>,
        owner1: UUID?,
        party1: List<Pokemon>,
    ): Battle {
        require(party0.isNotEmpty()) { "Side 0 has no Pokémon" }
        require(party1.isNotEmpty()) { "Side 1 has no Pokémon" }
        val battlePokemon0 = party0.map { BattlePokemon(it) }.toMutableList()
        val battlePokemon1 = party1.map { BattlePokemon(it) }.toMutableList()
        val side0 = BattleSide(0, owner0, battlePokemon0, firstAvailable(battlePokemon0))
        val side1 = BattleSide(1, owner1, battlePokemon1, firstAvailable(battlePokemon1))
        val battle = Battle(sides = listOf(side0, side1))
        if (!side0.hasAvailable() || !side1.hasAvailable()) {
            battle.ended = true
            battle.winner = when {
                !side0.hasAvailable() && !side1.hasAvailable() -> null
                !side0.hasAvailable() -> 1
                else -> 0
            }
        }
        return battle
    }

    private fun firstAvailable(party: List<BattlePokemon>): Int {
        val index = party.indexOfFirst { !it.pokemon.isFainted }
        return if (index >= 0) index else 0
    }

    fun forfeit(battle: Battle, side: Int): List<BattleEvent> {
        if (battle.ended) return emptyList()
        val events = mutableListOf<BattleEvent>()
        battle.ended = true
        battle.winner = 1 - side
        events += BattleEvent.BattleEnded(battle.winner)
        return events
    }

    fun turn(
        battle: Battle,
        action0: BattleAction,
        action1: BattleAction,
        random: Random = Random.Default,
    ): List<BattleEvent> {
        val events = mutableListOf<BattleEvent>()
        if (battle.ended) return events
        require(action0.side == 0) { "First action must belong to side 0" }
        require(action1.side == 1) { "Second action must belong to side 1" }

        battle.turn += 1
        events += BattleEvent.TurnStarted(battle.turn)
        for (side in battle.sides) {
            side.active().resetTurn()
        }

        val actions = listOf(action0, action1)
        val forfeiting = actions.firstOrNull { it is BattleAction.Forfeit }
        if (forfeiting != null) {
            battle.ended = true
            battle.winner = 1 - forfeiting.side
            events += BattleEvent.BattleEnded(battle.winner)
            return events
        }

        val switched = mutableSetOf<Int>()
        for (action in actions) {
            if (action is BattleAction.Switch) {
                if (performSwitch(battle, action.side, action.partyIndex)) {
                    switched += action.side
                    events += BattleEvent.Switched(action.side, action.partyIndex)
                    events += BattleEvent.Message(
                        "${battle.sides[action.side].active().pokemon.species.name} was sent out!"
                    )
                }
            }
        }

        val moveActions = actions
            .filterIsInstance<BattleAction.Move>()
            .filter { it.side !in switched }
        val ordered = moveActions.sortedWith(
            compareByDescending<BattleAction.Move> { action ->
                movePriority(battle, action)
            }.thenByDescending { action ->
                battle.sides[action.side].active().stat(Stats.SPEED)
            }
        )

        val acted = mutableSetOf<Int>()
        for (action in ordered) {
            if (battle.ended) break
            acted += action.side
            executeMove(battle, action.side, action.moveSlot, random, events, acted)
        }

        if (!battle.ended) {
            endOfTurn(battle, events, random)
        }
        if (!battle.ended) {
            events += BattleEvent.TurnEnded(battle.turn)
        }
        return events
    }

    private fun movePriority(battle: Battle, action: BattleAction.Move): Int {
        val slot = battle.sides[action.side].active().pokemon.moves.getOrNull(action.moveSlot)
        val template = slot?.let { moveRegistry.get(it.move) }
        return template?.priority ?: 0
    }

    private fun performSwitch(battle: Battle, sideIndex: Int, partyIndex: Int): Boolean {
        val side = battle.sides.getOrNull(sideIndex) ?: return false
        val target = side.party.getOrNull(partyIndex) ?: return false
        if (partyIndex == side.activeIndex) return false
        if (target.pokemon.isFainted) return false
        val current = side.active()
        current.clearStages()
        current.chargingMove = null
        current.flinched = false
        current.protected = false
        side.activeIndex = partyIndex
        target.resetTurn()
        return true
    }

    private fun executeMove(
        battle: Battle,
        sideIndex: Int,
        moveSlotIndex: Int,
        random: Random,
        events: MutableList<BattleEvent>,
        acted: Set<Int>,
    ) {
        val side = battle.sides[sideIndex]
        val targetSideIndex = 1 - sideIndex
        val targetSide = battle.sides[targetSideIndex]
        val actor = side.active()
        val target = targetSide.active()
        if (actor.pokemon.isFainted) return
        if (actor.flinched) {
            actor.flinched = false
            events += BattleEvent.Message("${actor.pokemon.species.name} flinched and couldn't move!")
            return
        }
        val actorStatus = actor.pokemon.status?.lowercase(Locale.ROOT)
        if (actorStatus == "sleep") {
            events += BattleEvent.Message("${actor.pokemon.species.name} is fast asleep!")
            return
        }
        if (actorStatus == "freeze") {
            if (random.nextFloat() >= 0.2F) {
                events += BattleEvent.Message("${actor.pokemon.species.name} is frozen solid!")
                return
            }
            actor.pokemon.status = null
            events += BattleEvent.StatusChanged(sideIndex, null)
            events += BattleEvent.Message("${actor.pokemon.species.name} thawed out!")
        }
        if ((actorStatus == "paralysis" || actorStatus == "paralyzed") && random.nextFloat() < 0.25F) {
            events += BattleEvent.Message("${actor.pokemon.species.name} is paralyzed! It can't move!")
            return
        }
        if (target.pokemon.isFainted) return

        val slot = actor.pokemon.moves.getOrNull(moveSlotIndex)
        var struggle = false
        var template: MoveTemplate? = if (slot != null && slot.pp > 0) {
            moveRegistry.get(slot.move) ?: fallbackMove(slot.move)
        } else {
            null
        }
        if (template == null) {
            struggle = true
            template = moveRegistry.get("struggle") ?: fallbackMove(Identifier.cobblemon("struggle"))
        }
        val move: MoveTemplate = template ?: return

        actor.lastMove = move.id
        if (move.twoTurn && actor.chargingMove == move.id) {
            actor.chargingMove = null
        } else {
            if (!struggle && slot != null) {
                slot.pp = (slot.pp - 1).coerceAtLeast(0)
            }
            if (move.twoTurn) {
                actor.chargingMove = move.id
                events += BattleEvent.Message("${actor.pokemon.species.name} is charging ${move.name}!")
                return
            }
        }

        val targetsOpponent = !(move.category == DamageCategory.STATUS && (
            move.healingFraction != null || move.statusSelf ||
                (move.statChanges.isNotEmpty() && move.statChanges.all { it.self })
            ))
        var hit = true
        if (targetsOpponent && target.protected) {
            hit = false
            events += BattleEvent.Message("${target.pokemon.species.name} protected itself!")
        }
        if (hit && move.accuracy in 1..99) {
            val stage = actor.stage(Stats.ACCURACY) - target.stage(Stats.EVASION)
            val chance = (move.accuracy * BattlePokemon.stageMultiplier(stage)).toInt().coerceIn(1, 100)
            hit = random.nextInt(100) < chance
        }

        val critical = when {
            move.alwaysCriticalHit -> true
            move.highCriticalHitRatio -> random.nextFloat() < 1F / 8F
            else -> random.nextFloat() < 1F / 24F
        }
        val randomFactor = 0.85F + random.nextFloat() * 0.15F

        if (!hit) {
            val accuracyMove = move.accuracy in 1..99
            events += BattleEvent.MoveUsed(
                side = sideIndex,
                move = move.id,
                targetSide = targetSideIndex,
                hit = false,
                damage = 0,
                effectiveness = 1F,
                critical = false,
            )
            if (accuracyMove) {
                events += BattleEvent.Message("${actor.pokemon.species.name}'s attack missed!")
            }
            return
        }

        val result = damageCalculator.calculate(actor, target, move, critical, randomFactor)
        events += BattleEvent.MoveUsed(
            side = sideIndex,
            move = move.id,
            targetSide = targetSideIndex,
            hit = true,
            damage = result.damage,
            effectiveness = result.effectiveness,
            critical = result.critical,
            immune = result.immune,
        )

        if (!result.immune) {
            if (result.effectiveness > 1F) {
                events += BattleEvent.Message("It's super effective!")
            } else if (result.effectiveness in 0F..0.5F) {
                events += BattleEvent.Message("It's not very effective...")
            }
            if (result.critical) {
                events += BattleEvent.Message("A critical hit!")
            }
            if (result.stab > 1F) {
                // The original client shows STAB through its own battle log;
                // no extra message is required here.
            }
        }

        if (result.damage > 0 && !result.immune) {
            val before = target.pokemon.currentHealth
            target.pokemon.currentHealth = (before - result.damage).coerceAtLeast(0)
            val dealt = before - target.pokemon.currentHealth
            if (move.drainFraction != null && dealt > 0) {
                heal(actor, sideIndex, max(1, (dealt * move.drainFraction!!).toInt()), events)
            }
            if (move.recoilFraction != null && dealt > 0 &&
                actor.pokemon.ability?.path?.lowercase(Locale.ROOT) != "rockhead"
            ) {
                damageSelf(actor, sideIndex, max(1, (dealt * move.recoilFraction!!).toInt()), "recoil", events)
            }
        }

        if (move.status != null) {
            val chance = move.statusChance.coerceIn(0F, 1F)
            if (chance >= 1F || random.nextFloat() < chance) {
                val statusTarget = if (move.statusSelf) actor else target
                val statusSide = if (move.statusSelf) sideIndex else targetSideIndex
                if (move.statusSelf || statusTarget.pokemon.status == null) {
                    val normalized = normalizeStatus(move.status!!)
                    statusTarget.pokemon.status = normalized
                    statusTarget.pokemon.statusTimer = if (normalized == "sleep") random.nextInt(1, 4) else 0
                    events += BattleEvent.StatusChanged(statusSide, normalized)
                }
            }
        }

        for (change in move.statChanges) {
            if (move.statChance < 1F && random.nextFloat() >= move.statChance) continue
            if (!change.self && target.protected) continue
            val statTarget = if (change.self) actor else target
            val statSide = if (change.self) sideIndex else targetSideIndex
            val applied = statTarget.boost(change.stat, change.stages)
            if (applied != 0) {
                events += BattleEvent.StatChanged(statSide, change.stat, applied, statTarget.stage(change.stat))
            }
        }

        if (move.healingFraction != null) {
            heal(actor, sideIndex, max(1, (actor.pokemon.maxHealth * move.healingFraction!!).toInt()), events)
        }

        if (move.flinchChance > 0F && targetSideIndex !in acted &&
            !target.pokemon.isFainted && random.nextFloat() < move.flinchChance
        ) {
            target.flinched = true
            events += BattleEvent.Message("${target.pokemon.species.name} flinched!")
        }

        if (move.id.path == "protect" || move.id.path == "detect" || move.id.path == "kingsshield") {
            actor.protected = true
        }

        if (target.pokemon.isFainted) {
            events += BattleEvent.Fainted(targetSideIndex)
            awardExperience(actor.pokemon, target.pokemon, events)
        }
        if (actor.pokemon.isFainted) {
            events += BattleEvent.Fainted(sideIndex)
        }
        if (target.pokemon.isFainted || actor.pokemon.isFainted) {
            handleFaints(battle, events)
        }
    }

    private fun heal(actor: BattlePokemon, sideIndex: Int, amount: Int, events: MutableList<BattleEvent>) {
        val before = actor.pokemon.currentHealth
        val capped = minOf(amount, actor.pokemon.maxHealth - before)
        if (capped > 0) {
            actor.pokemon.currentHealth = before + capped
            events += BattleEvent.Healed(sideIndex, capped, actor.pokemon.currentHealth)
        }
    }

    private fun damageSelf(
        actor: BattlePokemon,
        sideIndex: Int,
        amount: Int,
        source: String,
        events: MutableList<BattleEvent>,
    ) {
        val before = actor.pokemon.currentHealth
        actor.pokemon.currentHealth = (before - amount).coerceAtLeast(0)
        val dealt = before - actor.pokemon.currentHealth
        if (dealt > 0) {
            events += BattleEvent.Damage(sideIndex, dealt, actor.pokemon.currentHealth, source)
        }
    }

    private fun awardExperience(victor: Pokemon, defeated: Pokemon, events: MutableList<BattleEvent>) {
        val context = ExperienceGainContext(
            baseExperienceYield = defeated.species.baseExperienceYield,
            opponentLevel = defeated.level,
            victorLevel = victor.level,
            participationMultiplier = 1.0,
            originalTrainer = true,
        )
        val gain = experienceCalculator.calculate(context)
        if (gain <= 0) return
        val oldLevel = victor.level
        victor.addExperience(gain)
        events += BattleEvent.Message("${victor.species.name} gained $gain experience points.")
        if (victor.level > oldLevel) {
            events += BattleEvent.Message("${victor.species.name} grew to level ${victor.level}!")
            val learned = victor.species.moves.levelUpMoves
                .filterKeys { it in (oldLevel + 1)..victor.level }
                .values.flatten().distinct()
            for (move in learned) {
                val maxPp = moveRegistry.maxPp(move)
                if (victor.learnMove(move, maxPp)) {
                    events += BattleEvent.Message("${victor.species.name} learned ${move.path}!")
                }
            }
        }
    }

    private fun handleFaints(battle: Battle, events: MutableList<BattleEvent>) {
        for (side in battle.sides) {
            if (side.active().pokemon.isFainted) {
                val replacement = side.party.indexOfFirst { !it.pokemon.isFainted }
                if (replacement >= 0) {
                    side.active().clearStages()
                    side.active().chargingMove = null
                    side.activeIndex = replacement
                    side.active().resetTurn()
                    events += BattleEvent.Switched(side.index, replacement)
                    events += BattleEvent.Message(
                        "${side.active().pokemon.species.name} was sent out!"
                    )
                }
            }
        }
        val available0 = battle.sides[0].hasAvailable()
        val available1 = battle.sides[1].hasAvailable()
        if (!available0 || !available1) {
            val winner = when {
                !available0 && !available1 -> null
                !available0 -> 1
                else -> 0
            }
            battle.ended = true
            battle.winner = winner
            events += BattleEvent.BattleEnded(winner)
        }
    }

    private fun endOfTurn(battle: Battle, events: MutableList<BattleEvent>, random: Random) {
        for (side in battle.sides) {
            val active = side.active()
            if (active.pokemon.isFainted) continue
            val status = active.pokemon.status?.lowercase(Locale.ROOT) ?: continue
            when (status) {
                "burn" -> {
                    damageSelf(active, side.index, max(1, active.pokemon.maxHealth / 16), "burn", events)
                    if (active.pokemon.isFainted) events += BattleEvent.Fainted(side.index)
                }
                "poison" -> {
                    damageSelf(active, side.index, max(1, active.pokemon.maxHealth / 8), "poison", events)
                    if (active.pokemon.isFainted) events += BattleEvent.Fainted(side.index)
                }
                "bad_poison", "badly_poisoned" -> {
                    damageSelf(active, side.index, max(1, active.pokemon.maxHealth / 8), "bad_poison", events)
                    if (active.pokemon.isFainted) events += BattleEvent.Fainted(side.index)
                }
                "sleep" -> {
                    active.pokemon.statusTimer -= 1
                    if (active.pokemon.statusTimer <= 0) {
                        active.pokemon.status = null
                        active.pokemon.statusTimer = 0
                        events += BattleEvent.StatusChanged(side.index, null)
                        events += BattleEvent.Message("${active.pokemon.species.name} woke up!")
                    }
                }
                "freeze" -> {
                    if (random.nextFloat() < 0.2F) {
                        active.pokemon.status = null
                        events += BattleEvent.StatusChanged(side.index, null)
                        events += BattleEvent.Message("${active.pokemon.species.name} thawed out!")
                    }
                }
            }
        }
        handleFaints(battle, events)
    }

    private fun normalizeStatus(status: String): String {
        val normalized = status.trim().lowercase(Locale.ROOT)
        return when (normalized) {
            "paralyzed" -> "paralysis"
            "frozen" -> "freeze"
            "badly_poisoned", "badlypoisoned" -> "bad_poison"
            else -> normalized
        }
    }

    private fun fallbackMove(id: Identifier): MoveTemplate = MoveTemplate(
        id = id,
        name = id.path.split('_', '-').filter { it.isNotEmpty() }
            .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase(Locale.ROOT) } },
        type = Identifier.cobblemon("normal"),
        category = DamageCategory.PHYSICAL,
        power = 40,
        accuracy = 100,
        maxPp = 15,
    )
}
