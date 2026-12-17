/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.battles

import com.cobblemon.paper.engine.battles.showdown.ShowdownService
import com.cobblemon.paper.engine.catching.CaptureResult
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.random.Random

/**
 * Owns the active Showdown battles. Showdown output arrives on its own JS
 * threads and is only enqueued by [ShowdownService.messageListener]; every
 * battle state change happens when [tick] drains that queue on the server
 * thread.
 */
object BattleManager {
    private val battles = ConcurrentHashMap<UUID, PokemonBattle>()
    private val incoming = ConcurrentLinkedQueue<Pair<UUID, String>>()

    @Volatile private var service: ShowdownService? = null
    @Volatile private var listener: BattleListener = object : BattleListener {}
    @Volatile private var captureResolver: CaptureResolver? = null
    @Volatile private var random: Random = Random.Default

    val isInstalled: Boolean get() = service != null

    fun install(
        showdownService: ShowdownService,
        battleListener: BattleListener,
        resolver: CaptureResolver? = null,
        rng: Random = Random.Default,
    ) {
        service = showdownService
        listener = battleListener
        captureResolver = resolver
        random = rng
        showdownService.messageListener = { battleId, message ->
            incoming.add(battleId to message)
        }
    }

    fun setListener(battleListener: BattleListener) {
        listener = battleListener
    }

    fun activeBattles(): List<PokemonBattle> = battles.values.toList()

    fun getBattle(id: UUID): PokemonBattle? = battles[id]

    fun battleByPlayer(playerId: UUID): PokemonBattle? =
        battles.values.firstOrNull { battle -> battle.participantOfPlayer(playerId) != null }

    fun startWild(
        player: BattlePlayer,
        wild: com.cobblemon.paper.engine.pokemon.Pokemon,
        format: BattleFormat = BattleFormat.GEN_9_SINGLES,
    ): PokemonBattle {
        requireInstalled()
        if (format.battleType != BattleType.SINGLES) {
            throw IllegalArgumentException("Wild battles support the singles format.")
        }
        if (battleByPlayer(player.uuid) != null) {
            throw IllegalStateException("You are already in a battle.")
        }
        val party = orderedParty(player.party)
        val playerActor = BattleActor(
            uuid = UUID.randomUUID(),
            type = ActorType.PLAYER,
            pokemonList = party.map { BattlePokemon(it) },
            playerId = player.uuid,
            displayName = player.name,
        )
        val wildActor = BattleActor(
            uuid = UUID.randomUUID(),
            type = ActorType.WILD,
            pokemonList = listOf(BattlePokemon(wild)),
            displayName = wild.nickname ?: wild.species.name,
        )
        return launch(
            format = format,
            side1 = listOf(playerActor),
            side2 = listOf(wildActor),
            isPvW = true,
            isPvP = false,
        )
    }

    /** Starts a singles battle against an AI-controlled trainer party. */
    fun startTrainer(
        player: BattlePlayer,
        trainerName: String,
        trainerParty: List<com.cobblemon.paper.engine.pokemon.Pokemon>,
        format: BattleFormat = BattleFormat.GEN_9_SINGLES,
    ): PokemonBattle {
        requireInstalled()
        if (battleByPlayer(player.uuid) != null) {
            throw IllegalStateException("You are already in a battle.")
        }
        require(trainerParty.isNotEmpty()) { "Trainer $trainerName has no Pokémon." }
        val party = orderedParty(player.party)
        val playerActor = BattleActor(
            uuid = UUID.randomUUID(),
            type = ActorType.PLAYER,
            pokemonList = party.map { BattlePokemon(it) },
            playerId = player.uuid,
            displayName = player.name,
        )
        val trainerActor = BattleActor(
            uuid = UUID.randomUUID(),
            type = ActorType.TRAINER,
            pokemonList = trainerParty.map { BattlePokemon(it) },
            displayName = trainerName,
        )
        return launch(
            format = format,
            side1 = listOf(playerActor),
            side2 = listOf(trainerActor),
            isPvW = false,
            isPvP = false,
        )
    }

    fun startPvp(
        player1: BattlePlayer,
        player2: BattlePlayer,
        format: BattleFormat = BattleFormat.GEN_9_SINGLES,
    ): PokemonBattle {
        requireInstalled()
        require(player1.uuid != player2.uuid) { "A player cannot battle themselves." }
        if (battleByPlayer(player1.uuid) != null) throw IllegalStateException("${player1.name} is already in a battle.")
        if (battleByPlayer(player2.uuid) != null) throw IllegalStateException("${player2.name} is already in a battle.")
        val party1 = orderedParty(player1.party)
        val party2 = orderedParty(player2.party)
        val actor1 = BattleActor(
            uuid = UUID.randomUUID(),
            type = ActorType.PLAYER,
            pokemonList = party1.map { BattlePokemon(it) },
            playerId = player1.uuid,
            displayName = player1.name,
        )
        val actor2 = BattleActor(
            uuid = UUID.randomUUID(),
            type = ActorType.PLAYER,
            pokemonList = party2.map { BattlePokemon(it) },
            playerId = player2.uuid,
            displayName = player2.name,
        )
        return launch(
            format = format,
            side1 = listOf(actor1),
            side2 = listOf(actor2),
            isPvW = false,
            isPvP = true,
        )
    }

    private fun launch(
        format: BattleFormat,
        side1: List<BattleActor>,
        side2: List<BattleActor>,
        isPvW: Boolean,
        isPvP: Boolean,
    ): PokemonBattle {
        val showdown = requireInstalled()
        for (actor in side1 + side2) {
            for (battlePokemon in actor.pokemonList) {
                BattleMoveSetPreparer.ensureMoves(battlePokemon.pokemon)
            }
        }
        val battle = PokemonBattle(
            battleId = UUID.randomUUID(),
            format = format,
            side1Actors = side1,
            side2Actors = side2,
            isPvW = isPvW,
            isPvP = isPvP,
            service = showdown,
            listener = listener,
            captureResolver = captureResolver,
            random = random,
        )
        battles[battle.battleId] = battle
        try {
            battle.start()
        } catch (e: RuntimeException) {
            battles.remove(battle.battleId)
            throw e
        }
        return battle
    }

    private fun orderedParty(party: List<com.cobblemon.paper.engine.pokemon.Pokemon>): List<com.cobblemon.paper.engine.pokemon.Pokemon> {
        val present = party.filter { it.currentHealth > 0 }
        if (present.isEmpty()) {
            throw IllegalStateException("You have no Pokémon that can battle.")
        }
        return present + party.filter { it.currentHealth <= 0 }
    }

    private fun requireInstalled(): ShowdownService =
        service ?: throw IllegalStateException("Showdown is not installed yet.")

    /** Processes queued Showdown messages and advances all active battles. */
    fun tick() {
        var processed = 0
        while (processed < MAX_MESSAGES_PER_TICK) {
            val (battleId, message) = incoming.poll() ?: break
            val battle = battles[battleId] ?: continue
            try {
                battle.handleMessage(message)
            } catch (e: RuntimeException) {
                LOGGER.log(Level.SEVERE, "Failed to process a Showdown message for battle $battleId", e)
                battle.stop()
            }
            processed++
        }
        for (battle in battles.values.toList()) {
            if (battle.ended) {
                battles.remove(battle.battleId)
                continue
            }
            try {
                battle.tick()
            } catch (e: RuntimeException) {
                LOGGER.log(Level.SEVERE, "Battle ${battle.battleId} failed while ticking", e)
                battle.stop()
            }
            if (battle.ended) {
                battles.remove(battle.battleId)
            }
        }
    }

    fun onPlayerQuit(playerId: UUID) {
        for (battle in battles.values.toList()) {
            val participant = battle.participantOfPlayer(playerId) ?: continue
            if (!battle.ended) {
                battle.stop()
            }
        }
    }

    /** Stops every battle, used on plugin disable before the JS context closes. */
    fun stopAll() {
        incoming.clear()
        for (battle in battles.values.toList()) {
            try {
                if (!battle.ended) battle.stop()
            } catch (e: RuntimeException) {
                LOGGER.log(Level.WARNING, "Failed to stop battle ${battle.battleId}", e)
            }
        }
        battles.clear()
    }

    private const val MAX_MESSAGES_PER_TICK = 256
    private val LOGGER: Logger = Logger.getLogger("CobblemonPaper-Battles")
}

/** The outcome of a capture attempt, used by tests and the capture UI. */
@Suppress("unused")
fun captureResultSummary(result: CaptureResult): String = when {
    result.success && result.critical -> "Critical capture!"
    result.success -> "Gotcha!"
    result.shakes == 0 -> "The Pokémon broke free!"
    result.shakes == 1 -> "It appeared to be caught!"
    result.shakes == 2 -> "Almost had it!"
    else -> "So close!"
}
