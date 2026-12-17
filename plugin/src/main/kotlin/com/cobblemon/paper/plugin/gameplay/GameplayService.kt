package com.cobblemon.paper.plugin.gameplay

import com.cobblemon.paper.engine.battle.Battle
import com.cobblemon.paper.engine.battle.BattleAction
import com.cobblemon.paper.engine.battle.BattleEvent
import com.cobblemon.paper.engine.capture.CaptureContext
import com.cobblemon.paper.engine.capture.CaptureResult
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.evolution.EvolutionContext
import com.cobblemon.paper.engine.evolution.EvolutionResult
import com.cobblemon.paper.engine.moves.DamageCategory
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.pokemon.Species
import com.cobblemon.paper.engine.spawning.SpawnContext
import com.cobblemon.paper.engine.spawning.SpawnResult
import com.cobblemon.paper.engine.storage.PokemonStoreSnapshot
import com.cobblemon.paper.engine.storage.StoreType
import com.cobblemon.paper.plugin.session.PlayerSession
import com.cobblemon.paper.plugin.session.Placement
import kotlin.random.Random

data class CaptureOutcome(
    val pokemon: Pokemon,
    val capture: CaptureResult,
    val placement: Placement?,
)

/**
 * Gameplay actions on a player's loaded session. All methods run on the main
 * thread and mark the session dirty so the normal storage service persists the
 * mutated Pokémon and Pokédex payload.
 */
class GameplayService(private val data: RuntimeData) {

    fun heal(session: PlayerSession, type: StoreType, slot: Int): Pokemon? {
        val pokemon = pokemonAt(session, type, slot) ?: return null
        pokemon.heal()
        pokemon.restorePp()
        pokemon.status = null
        pokemon.statusTimer = 0
        session.markDirty()
        return pokemon
    }

    fun evolve(
        session: PlayerSession,
        type: StoreType,
        slot: Int,
        context: EvolutionContext,
        evolutionId: String? = null,
    ): EvolutionResult? {
        val pokemon = pokemonAt(session, type, slot) ?: return null
        val evolution = if (evolutionId == null) {
            data.evolutions.eligible(pokemon, context).firstOrNull()
        } else {
            data.evolutions.find(pokemon, evolutionId, context)
        } ?: return null
        val result = data.evolutions.evolve(pokemon, evolution, data.moves, context) ?: return null
        session.markDirty()
        return result
    }

    /** Builds the evolution context from the Pokémon and the supplied action. */
    fun evolveWithContext(
        session: PlayerSession,
        type: StoreType,
        slot: Int,
        evolutionId: String? = null,
        usedItem: Identifier? = null,
        trade: Boolean = false,
        time: com.cobblemon.paper.engine.evolution.EvolutionTime =
            com.cobblemon.paper.engine.evolution.EvolutionTime.DAY,
    ): EvolutionResult? {
        val pokemon = pokemonAt(session, type, slot) ?: return null
        val context = data.evolutions.contextFor(
            pokemon = pokemon,
            moveRegistry = data.moves,
            usedItem = usedItem,
            trade = trade,
            time = time,
        )
        return evolve(session, type, slot, context, evolutionId)
    }

    fun markSeen(session: PlayerSession, species: Identifier): Boolean {
        val pokedex = session.pokedex ?: return false
        val changed = data.pokedexService.markSeen(pokedex, species)
        if (changed) session.markDirty()
        return changed
    }

    fun markCaught(session: PlayerSession, species: Identifier): Boolean {
        val pokedex = session.pokedex ?: return false
        val changed = data.pokedexService.markCaught(pokedex, species)
        if (changed) session.markDirty()
        return changed
    }

    /**
     * Rolls a capture for a freshly generated wild Pokémon. The Pokédex records
     * seen on any attempt and caught only when the Pokémon is placed in the
     * player's party/PC. Returns null when the player has no storage space or
     * the session is not loaded.
     */
    fun capture(
        session: PlayerSession,
        species: Species,
        level: Int,
        ball: com.cobblemon.paper.engine.items.PokeBall,
        context: CaptureContext,
        random: Random = Random.Default,
    ): CaptureOutcome? {
        val stores = session.stores ?: return null
        if (stores.party.firstFreeSlot() == null && stores.pc.firstFreeSlot() == null) {
            return null
        }
        val pokemon = PokemonFactory.create(
            species = species,
            level = level,
            originalTrainer = session.uuid.toString(),
            originalTrainerName = session.name,
            random = random,
        )
        pokemon.caughtBall = ball.id
        val capture = data.captureCalculator.calculate(pokemon, ball, context, random)
        val pokedex = stores.pokedex
        data.pokedexService.markSeen(pokedex, species.id)
        var placement: Placement? = null
        if (capture.isSuccessfulCapture) {
            placement = session.place(pokemon)
            if (placement != null) {
                data.pokedexService.markCaught(pokedex, species.id)
            }
        }
        session.markDirty()
        return CaptureOutcome(pokemon, capture, placement)
    }

    fun selectSpawn(context: SpawnContext, random: Random = Random.Default): SpawnResult? =
        data.spawnSelector.select(context, random)

    fun startWildBattle(
        session: PlayerSession,
        partySlot: Int,
        wildSpecies: Species,
        wildLevel: Int,
        random: Random = Random.Default,
    ): Battle? {
        val stores = session.stores ?: return null
        val playerPokemon = stores.party.get(partySlot) ?: return null
        if (playerPokemon.isFainted) return null
        val wild = PokemonFactory.create(
            species = wildSpecies,
            level = wildLevel,
            random = random,
        )
        return data.battleEngine.startBattle(
            owner0 = session.uuid,
            party0 = listOf(playerPokemon),
            owner1 = null,
            party1 = listOf(wild),
        )
    }

    /** Runs one auto-selected turn: each side uses its strongest available move. */
    fun autoBattleTurn(battle: Battle, random: Random = Random.Default): List<BattleEvent> {
        if (battle.ended) return emptyList()
        return data.battleEngine.turn(
            battle,
            autoAction(battle, 0),
            autoAction(battle, 1),
            random,
        )
    }

    private fun autoAction(battle: Battle, side: Int): BattleAction {
        val active = battle.sides[side].active()
        val moves = active.pokemon.moves
        if (moves.isNotEmpty()) {
            val bestIndex = moves.indices
                .filter { moves[it].pp > 0 }
                .maxByOrNull { index ->
                    val template = data.moves.get(moves[index].move)
                    when {
                        template == null -> 0
                        template.category == DamageCategory.STATUS -> 1
                        else -> 1 + template.power * (if (template.accuracy == 0) 2 else template.accuracy) / 100
                    }
                }
            if (bestIndex != null) {
                return BattleAction.Move(side, bestIndex)
            }
        }
        return BattleAction.Move(side, 0)
    }

    private fun pokemonAt(session: PlayerSession, type: StoreType, slot: Int): Pokemon? {
        val stores = session.stores ?: return null
        val store: PokemonStoreSnapshot = stores.store(type)
        return store.get(slot)
    }
}
