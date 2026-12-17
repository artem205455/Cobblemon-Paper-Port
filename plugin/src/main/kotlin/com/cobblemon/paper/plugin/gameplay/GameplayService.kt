package com.cobblemon.paper.plugin.gameplay

import com.cobblemon.paper.engine.battles.BattleManager
import com.cobblemon.paper.engine.battles.BattlePlayer
import com.cobblemon.paper.engine.battles.PokemonBattle
import com.cobblemon.paper.engine.breeding.Breeding
import com.cobblemon.paper.engine.breeding.PokemonEgg
import com.cobblemon.paper.engine.catching.CaptureAttempt
import com.cobblemon.paper.engine.catching.CaptureCalculator
import com.cobblemon.paper.engine.catching.CaptureResult
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.evolution.EvolutionContext
import com.cobblemon.paper.engine.evolution.EvolutionService
import com.cobblemon.paper.engine.evolution.PartyMemberSnapshot
import com.cobblemon.paper.engine.pokedex.PokedexDefinition
import com.cobblemon.paper.engine.pokedex.PokedexKey
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.pokemon.Species
import com.cobblemon.paper.engine.spawning.SpawnContext
import com.cobblemon.paper.engine.spawning.SpawnPick
import com.cobblemon.paper.engine.spawning.SpawnSelector
import com.cobblemon.paper.engine.storage.StoreType
import com.cobblemon.paper.plugin.session.PlayerSession
import com.cobblemon.paper.plugin.session.Placement
import kotlin.random.Random

data class CaptureOutcome(
    val pokemon: Pokemon,
    val capture: CaptureResult,
    val placement: Placement?,
)

data class DexProgressView(
    val dex: PokedexDefinition,
    val seen: Int,
    val caught: Int,
) {
    val total: Int get() = dex.entries.size
}

/** Optional world/action facts supplied when rolling a capture. */
data class CaptureSettings(
    val turn: Int = 1,
    val inBattle: Boolean = false,
    val isFishing: Boolean = false,
    val isSubmerged: Boolean = false,
    val isNight: Boolean = false,
    val lightLevel: Int = 15,
    val isRaining: Boolean = false,
    val isThundering: Boolean = false,
    val previouslyCaught: Boolean = false,
    val throwerLevel: Int? = null,
)

/**
 * Gameplay actions on a player's loaded session. All methods run on the main
 * thread and mark the session dirty so the normal storage service persists the
 * mutated Pokémon payload. Battle operations delegate to the Showdown engine;
 * its output is delivered through [PaperBattleListener].
 */
class GameplayService(private val data: RuntimeData) {

    fun heal(session: PlayerSession, type: StoreType, slot: Int): Pokemon? {
        val pokemon = pokemonAt(session, type, slot) ?: return null
        pokemon.heal()
        pokemon.moves.forEach { it.restore() }
        pokemon.status = null
        session.markDirty()
        return pokemon
    }

    fun evolve(
        session: PlayerSession,
        type: StoreType,
        slot: Int,
        context: EvolutionContext,
    ): EvolutionService.Applied? {
        val pokemon = pokemonAt(session, type, slot) ?: return null
        val candidates = EvolutionService.candidates(pokemon, data.species, context)
        val selected = if (context.usedItem != null) {
            candidates.firstOrNull { it.evolution.isItemInteract } ?: candidates.firstOrNull()
        } else {
            candidates.firstOrNull { it.evolution.isLevelUp } ?: candidates.firstOrNull()
        } ?: return null
        val applied = EvolutionService.apply(pokemon, selected) ?: return null
        session.markDirty()
        return applied
    }

    fun evolutionContext(
        session: PlayerSession,
        pokemon: Pokemon,
        usedItem: Identifier? = null,
        timeOfDay: Int? = null,
        isRaining: Boolean? = null,
        isThundering: Boolean? = null,
    ): EvolutionContext {
        val party = session.stores?.party?.pokemon()
            ?.filter { it.uuid != pokemon.uuid }
            ?.map { PartyMemberSnapshot.of(it) }
            ?: emptyList()
        return EvolutionContext(
            usedItem = usedItem,
            timeOfDay = timeOfDay,
            isRaining = isRaining,
            isThundering = isThundering,
            party = party,
        )
    }

    /** Creates a bred egg from two party slots without mutating the parents. */
    fun breed(session: PlayerSession, slotA: Int, slotB: Int, random: Random = Random.Default): PokemonEgg? {
        val stores = session.stores ?: return null
        if (slotA == slotB) return null
        val first = stores.party.get(slotA) ?: return null
        val second = stores.party.get(slotB) ?: return null
        return Breeding.createEgg(first, second, random) { id -> data.species.get(id) }
    }

    fun recordSeen(session: PlayerSession, pokemon: Pokemon): Boolean {
        val changed = session.pokedex.recordSeen(pokemon)
        if (changed) session.markDirty()
        return changed
    }

    fun recordCaught(session: PlayerSession, pokemon: Pokemon): Boolean {
        val changed = session.pokedex.recordCaught(pokemon)
        if (changed) session.markDirty()
        return changed
    }

    fun isCaught(session: PlayerSession, key: PokedexKey): Boolean =
        session.pokedex.isCaught(key)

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
        ball: CaptureBall,
        settings: CaptureSettings = CaptureSettings(),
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
        val highestPartyLevel = settings.throwerLevel
            ?: stores.party.pokemon().maxOfOrNull { it.level }
            ?: 1
        val ballContext = BallContext(
            target = pokemon,
            highestPartyLevel = highestPartyLevel,
            caughtCount = session.pokedex.caughtCount(),
            alreadyOwned = session.pokedex.records().any { record ->
                record.key.species == species.id && record.caught
            },
            previouslyCaught = settings.previouslyCaught,
            turn = settings.turn,
            inBattle = settings.inBattle,
            isFishing = settings.isFishing,
            isSubmerged = settings.isSubmerged,
            isNight = settings.isNight,
            lightLevel = settings.lightLevel,
            isRaining = settings.isRaining,
            isThundering = settings.isThundering,
        )
        val attempt = CaptureAttempt(
            catchRate = pokemon.form.catchRate,
            maxHealth = pokemon.maxHealth,
            currentHealth = pokemon.currentHealth,
            level = pokemon.level,
            status = pokemon.status,
            ballBonus = ball.bonus(ballContext),
            guaranteed = ball.guaranteed,
            inBattle = settings.inBattle,
            highestPartyLevel = highestPartyLevel,
            caughtCount = session.pokedex.caughtCount(),
            alreadyOwned = ballContext.alreadyOwned,
        )
        val capture = CaptureCalculator.calculate(attempt, random)
        session.pokedex.recordSeen(pokemon)
        var placement: Placement? = null
        if (capture.success) {
            placement = session.place(pokemon)
            if (placement != null) {
                session.pokedex.recordCaught(pokemon)
            }
        }
        session.markDirty()
        return CaptureOutcome(pokemon, capture, placement)
    }

    fun chooseSpawn(context: SpawnContext, random: Random = Random.Default): SpawnPick? =
        SpawnSelector.choose(data.spawns, context, random)

    fun startWildBattle(
        session: PlayerSession,
        partySlot: Int,
        wildSpecies: Species,
        wildLevel: Int,
        random: Random = Random.Default,
    ): PokemonBattle? {
        val stores = session.stores ?: return null
        val party = stores.party.pokemon()
        if (party.isEmpty() || stores.party.get(partySlot) == null) return null
        if (party.none { !it.isFainted }) return null
        val wild = PokemonFactory.create(
            species = wildSpecies,
            level = wildLevel,
            random = random,
        )
        return try {
            BattleManager.startWild(BattlePlayer(session.uuid, session.name, party), wild)
        } catch (_: RuntimeException) {
            null
        }
    }

    fun dexProgress(session: PlayerSession, dex: PokedexDefinition): DexProgressView {
        val progress = session.pokedex
        var seen = 0
        var caught = 0
        for (speciesId in dex.entries) {
            val entry = data.pokedex.entryFor(speciesId)
            val seenMatch = if (entry != null) {
                entry.isUnlocked(progress, 0, caught = false)
            } else {
                progress.records().any { it.key.species == speciesId && it.seen }
            }
            val caughtMatch = if (entry != null) {
                entry.isUnlocked(progress, 0, caught = true)
            } else {
                progress.records().any { it.key.species == speciesId && it.caught }
            }
            if (seenMatch) seen++
            if (caughtMatch) caught++
        }
        return DexProgressView(dex, seen, caught)
    }

    private fun pokemonAt(session: PlayerSession, type: StoreType, slot: Int): Pokemon? {
        val stores = session.stores ?: return null
        return stores.store(type).get(slot)
    }
}
