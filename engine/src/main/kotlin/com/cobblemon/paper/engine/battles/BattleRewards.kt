/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Battle experience, EV yield and evolution progress rewards ported from
 * PokemonBattle.end() and ExperienceCalculator.
 */
package com.cobblemon.paper.engine.battles

import com.cobblemon.paper.engine.evolution.EvolutionContext
import com.cobblemon.paper.engine.evolution.PartyMemberSnapshot
import com.cobblemon.paper.engine.evolution.Requirement
import com.cobblemon.paper.engine.experience.ExperienceGainContext
import com.cobblemon.paper.engine.experience.StandardExperienceCalculator
import com.cobblemon.paper.engine.item.HeldItemEffects
import com.cobblemon.paper.engine.item.HeldItemProvider

data class BattleRewardConfig(
    val awardExperienceToFaintedPokemon: Boolean = false,
    val awardExperienceOnBattleLoss: Boolean = false,
    val experienceShareMultiplier: Double = 2.0,
    val luckyEggMultiplier: Double = 1.5,
    val experienceMultiplier: Double = 2.0,
    val maxPokemonLevel: Int = 100,
)

object BattleRewards {
    /**
     * Applies the end-of-battle side effects to every participating Pokémon:
     * XP and EV yields for winners, defeat snapshots for evolution conditions,
     * the persistent use-move/damage/recoil/critical-hit counters and the
     * original rule that heals wild Pokémon when the battle ends.
     */
    fun apply(
        battle: PokemonBattle,
        config: BattleRewardConfig = BattleRewardConfig(),
    ): List<BattleReward> {
        val rewards = mutableListOf<BattleReward>()

        for (actor in battle.actors) {
            for (battlePokemon in actor.pokemonList) {
                recordUsageCounters(battlePokemon)
            }
        }

        for (actor in battle.actors) {
            val faintedPokemon = actor.pokemonList.filter { it.health <= 0 }
            for (opponent in actor.getSide().opposite.actors) {
                val opponentPokemon = opponent.pokemonList.filter {
                    if (config.awardExperienceToFaintedPokemon) true else it.health > 0
                }
                for (fainted in faintedPokemon) {
                    for (winner in opponentPokemon) {
                        if (config.awardExperienceToFaintedPokemon) {
                            val enemyFaintedAt = fainted.faintedAt ?: continue
                            val opponentFaintedAt = winner.faintedAt
                            if (opponentFaintedAt != null && opponentFaintedAt <= enemyFaintedAt) {
                                continue
                            }
                        }
                        val facedFainted = winner.facedOpponents.contains(fainted)
                        val winnerHeldItem = HeldItemProvider.showdownId(winner.pokemon.heldItem)
                        val multiplier = when {
                            !facedFainted && winnerHeldItem == "experienceshare" ->
                                config.experienceShareMultiplier
                            facedFainted -> 1.0
                            else -> continue
                        }
                        if (opponent.type == ActorType.PLAYER && facedFainted) {
                            winner.pokemon.recordDefeated(PartyMemberSnapshot.of(fainted.pokemon))
                        }
                        val enemyTeamWiped = actor.pokemonList.all { it.health <= 0 || it.gone }
                        if (opponent.type != ActorType.PLAYER) {
                            continue
                        }
                        val experience = experienceFor(winner, fainted, multiplier, opponent, config)
                        val evYield = HeldItemEffects.boostedEvYield(
                            evYieldFor(fainted),
                            winner.pokemon.heldItem,
                        )
                        if (experience > 0 && (enemyTeamWiped || config.awardExperienceOnBattleLoss)) {
                            winner.pokemon.addExperience(experience)
                        }
                        for ((stat, amount) in evYield) {
                            winner.pokemon.evs.add(stat, amount)
                        }
                        if (experience > 0 || evYield.isNotEmpty()) {
                            rewards.add(
                                BattleReward(
                                    actor = opponent,
                                    pokemon = winner,
                                    experience = if (enemyTeamWiped || config.awardExperienceOnBattleLoss) experience else 0,
                                    evs = evYield,
                                )
                            )
                        }
                    }
                }
            }
        }

        // The original heals wild Pokémon when the battle ends.
        for (actor in battle.actors) {
            if (actor.type == ActorType.WILD) {
                for (battlePokemon in actor.pokemonList) {
                    battlePokemon.pokemon.heal()
                }
            }
        }
        return rewards
    }

    private fun recordUsageCounters(battlePokemon: BattlePokemon) {
        val pokemon = battlePokemon.pokemon
        for ((move, count) in battlePokemon.moveUseCounts) {
            pokemon.addEvolutionProgress("use_move:$move", count)
        }
        if (battlePokemon.damageTaken > 0) {
            pokemon.addEvolutionProgress("damage_taken", battlePokemon.damageTaken)
        }
        if (battlePokemon.recoilTaken > 0) {
            pokemon.addEvolutionProgress("recoil", battlePokemon.recoilTaken)
        }
        if (battlePokemon.criticalHits > 0) {
            val previous = pokemon.evolutionProgress("critical_hits")
            if (battlePokemon.criticalHits > previous) {
                pokemon.addEvolutionProgress("critical_hits", battlePokemon.criticalHits - previous)
            }
        }
    }

    private fun experienceFor(
        winner: BattlePokemon,
        defeated: BattlePokemon,
        participationMultiplier: Double,
        winnerActor: BattleActor,
        config: BattleRewardConfig,
    ): Int {
        val defeatedPokemon = defeated.pokemon
        val context = ExperienceGainContext(
            baseExperienceYield = defeatedPokemon.form.baseExperienceYield,
            opponentLevel = defeatedPokemon.level,
            victorLevel = winner.pokemon.level,
            participationMultiplier = participationMultiplier,
            originalTrainer = winnerActor.playerId != null &&
                winner.pokemon.originalTrainer == winnerActor.playerId.toString(),
            luckyEggMultiplier = config.luckyEggMultiplier,
            luckyEggActive = HeldItemProvider.showdownId(winner.pokemon.heldItem) == "luckyegg",
            evolutionReady = isEvolutionReady(winner),
            friendship = winner.pokemon.friendship,
            experienceMultiplier = config.experienceMultiplier,
        )
        return StandardExperienceCalculator.calculate(context)
    }

    private fun isEvolutionReady(battlePokemon: BattlePokemon): Boolean =
        battlePokemon.pokemon.form.evolutions.any { evolution ->
            evolution.isLevelUp &&
                evolution.requirements.any { it is Requirement.Level } &&
                evolution.requirements.all { it.check(battlePokemon.pokemon, EvolutionContext()) }
        }

    private fun evYieldFor(defeated: BattlePokemon) =
        defeated.pokemon.form.evYield.filterValues { it > 0 }
}
