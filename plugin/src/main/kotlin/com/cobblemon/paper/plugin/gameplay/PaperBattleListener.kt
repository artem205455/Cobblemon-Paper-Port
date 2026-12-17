package com.cobblemon.paper.plugin.gameplay

import com.cobblemon.paper.engine.battles.ActorType
import com.cobblemon.paper.engine.battles.BattleAction
import com.cobblemon.paper.engine.battles.BattleActor
import com.cobblemon.paper.engine.battles.BattleChoiceException
import com.cobblemon.paper.engine.battles.BattleListener
import com.cobblemon.paper.engine.battles.BattleOutcome
import com.cobblemon.paper.engine.battles.BattleRequest
import com.cobblemon.paper.engine.battles.BattleResult
import com.cobblemon.paper.engine.battles.PokemonBattle
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.entity.Player

/**
 * Bridges Showdown battle messages and pending requests to online Paper
 * players. Pending choices stay open for [AUTO_CHOOSE_DELAY_TICKS] so the
 * player can answer through the battle GUI or `/battle move`; when they do not,
 * the first usable move (or the first available switch) is chosen so a battle
 * never blocks the server.
 */
class PaperBattleListener(private val plugin: CobblemonPaperPlugin) : BattleListener {

    override fun onBattleMessage(battle: PokemonBattle, message: String) {
        for (actor in battle.actors) {
            if (actor.type == ActorType.PLAYER) {
                send(actor, message)
            }
        }
    }

    override fun onActorMessage(battle: PokemonBattle, actor: BattleActor, message: String) {
        send(actor, message)
    }

    override fun onRequest(battle: PokemonBattle, actor: BattleActor, request: BattleRequest) {
        if (actor.type != ActorType.PLAYER || !request.needsChoice) return
        if (!plugin.isAcceptingTasks) return
        try {
            plugin.server.scheduler.runTaskLater(plugin, Runnable {
                if (battle.ended || !actor.mustChoose) return@Runnable
                val current = actor.request ?: return@Runnable
                if (!current.needsChoice) return@Runnable
                val actions = chooseActions(actor, current)
                try {
                    battle.choose(actor, actions)
                } catch (_: BattleChoiceException) {
                    try {
                        battle.choose(actor, List(current.slotsNeedingChoice) { BattleAction.Default })
                    } catch (_: RuntimeException) {
                        // The battle may have ended between the request and this tick.
                    }
                } catch (_: RuntimeException) {
                    // The battle may have ended between the request and this tick.
                }
            }, AUTO_CHOOSE_DELAY_TICKS)
        } catch (_: RuntimeException) {
            // The plugin was disabled before the task could be scheduled.
        }
    }

    override fun onBattleEnd(battle: PokemonBattle, result: BattleResult) {
        val summary = when (result.outcome) {
            BattleOutcome.CAPTURE -> "You caught the wild Pokémon!"
            BattleOutcome.VICTORY -> "You won the battle!"
            BattleOutcome.FORFEIT -> "The battle ended by forfeit."
            BattleOutcome.FLED -> "You fled from the battle."
            BattleOutcome.TIE -> "The battle ended in a draw."
            BattleOutcome.STOPPED -> "The battle was stopped."
        }
        for (actor in result.winners + result.losers) {
            if (actor.type == ActorType.PLAYER) {
                send(actor, summary)
            }
        }
        if (result.outcome == BattleOutcome.CAPTURE) {
            val capture = result.capture ?: return
            val playerActor = result.winners.firstOrNull { it.type == ActorType.PLAYER } ?: return
            val session = playerActor.playerId?.let { plugin.sessions?.session(it) } ?: return
            session.pokedex.recordCaught(capture.target.pokemon)
            session.markDirty()
            plugin.sessions?.saveNow(session)
            return
        }
        for (actor in battle.actors) {
            if (actor.type != ActorType.PLAYER) continue
            val session = actor.playerId?.let { plugin.sessions?.session(it) } ?: continue
            session.markDirty()
            plugin.sessions?.saveNow(session)
        }
    }

    private fun chooseActions(actor: BattleActor, request: BattleRequest): List<BattleAction> {
        val actions = mutableListOf<BattleAction>()
        for (index in 0 until request.slotsNeedingChoice) {
            val forceSwitch = request.forceSwitch.getOrNull(index) ?: false
            if (forceSwitch) {
                val candidate = actor.pokemonList.indexOfFirst { pokemon ->
                    pokemon.isAlive() && actor.activePokemon.none { it.battlePokemon === pokemon }
                }
                actions.add(
                    if (candidate >= 0) BattleAction.Switch(candidate) else BattleAction.Default
                )
            } else {
                val moveset = request.active?.getOrNull(index)
                val move = moveset?.moves?.firstOrNull { it.canUse() }
                actions.add(
                    if (move != null) BattleAction.Move(move.id) else BattleAction.Default
                )
            }
        }
        return actions.ifEmpty { listOf(BattleAction.Default) }
    }

    private fun send(actor: BattleActor, message: String) {
        val playerId = actor.playerId ?: return
        val player: Player = plugin.server.onlinePlayers.firstOrNull { it.uniqueId == playerId } ?: return
        if (message.isBlank()) return
        player.sendMessage(Component.text(message, NamedTextColor.GRAY))
    }

    companion object {
        /** Three seconds for the player to pick a move before the battle auto-plays. */
        const val AUTO_CHOOSE_DELAY_TICKS = 60L
    }
}
