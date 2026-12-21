package com.cobblemon.paper.plugin.session

import com.cobblemon.paper.engine.pokedex.PokedexKey
import com.cobblemon.paper.engine.pokedex.PokedexProgress
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.storage.PcBoxes
import com.cobblemon.paper.engine.storage.PlayerStores
import com.cobblemon.paper.engine.storage.StoreType
import com.cobblemon.paper.engine.storage.StoredPlayerStores
import java.util.UUID
import java.util.concurrent.CompletableFuture

data class Placement(val type: StoreType, val slot: Int)

/**
 * In-memory state of one online player. All mutable fields are touched only
 * from the server's main thread; the encoded snapshots handed to the storage
 * executor are immutable.
 */
class PlayerSession(val uuid: UUID, val name: String) {
    var stores: PlayerStores? = null
    var loadError: Throwable? = null
    var dirty: Boolean = false
    var mutationVersion: Long = 0L
        private set
    var inFlight: CompletableFuture<StoredPlayerStores>? = null

    private val fallbackPokedex = PokedexProgress(uuid)

    /** Per-player Pokédex progress, persisted with the player stores. */
    val pokedex: PokedexProgress
        get() = stores?.pokedex ?: fallbackPokedex

    /** Persisted PC box names and wallpapers; null until stores load. */
    val pcBoxes: PcBoxes? get() = stores?.pcBoxes

    fun partyPokemon(): List<Pokemon> = stores?.party?.pokemon() ?: emptyList()

    fun firstUsablePartyPokemon(): Pokemon? = partyPokemon().firstOrNull { !it.isFainted }

    fun partySlotOf(pokemonUuid: UUID): Int? =
        stores?.party?.slots?.entries?.firstOrNull { it.value.uuid == pokemonUuid }?.key

    fun markSeen(pokemon: Pokemon): Boolean {
        val current = stores ?: return false
        val changed = current.pokedex.recordSeen(pokemon)
        if (changed) markDirty()
        return changed
    }

    fun markCaught(pokemon: Pokemon): Boolean {
        val current = stores ?: return false
        val changed = current.pokedex.recordCaught(pokemon)
        if (changed) markDirty()
        return changed
    }

    fun updateBoxes(transform: (PcBoxes) -> PcBoxes): Boolean {
        val current = stores ?: return false
        val updated = transform(current.pcBoxes)
        if (updated == current.pcBoxes) return false
        stores = current.withPcBoxes(updated)
        markDirty()
        return true
    }

    fun caughtSpeciesCount(): Int =
        stores?.pokedex?.records()?.filter { it.caught }?.map { it.key.species }?.toSet()?.size ?: 0

    /** True when any form of [species] has been caught, as the capture formula requires. */
    fun isSpeciesCaught(species: com.cobblemon.paper.engine.core.Identifier): Boolean =
        stores?.pokedex?.records()?.any { it.caught && it.key.species == species } ?: false

    fun isCaught(pokemon: Pokemon): Boolean = pokedex.isCaught(PokedexKey.of(pokemon))

    fun isSeen(pokemon: Pokemon): Boolean = pokedex.isSeen(PokedexKey.of(pokemon))

    fun place(pokemon: Pokemon): Placement? {
        val current = stores ?: return null
        check(current.party.findByUuid(pokemon.uuid) == null && current.pc.findByUuid(pokemon.uuid) == null) {
            "Pokémon ${pokemon.uuid} is already stored"
        }

        val partySlot = current.party.firstFreeSlot()
        if (partySlot != null) {
            stores = current.withStore(current.party.withSlot(partySlot, pokemon))
            markDirty()
            return Placement(StoreType.PARTY, partySlot)
        }

        val pcSlot = current.pc.firstFreeSlot()
        if (pcSlot != null) {
            stores = current.withStore(current.pc.withSlot(pcSlot, pokemon))
            markDirty()
            return Placement(StoreType.PC, pcSlot)
        }

        return null
    }

    /**
     * Moves a Pokémon to [toSlot] in [toType]. If the destination contains a
     * different Pokémon, the two are swapped, including across party and PC.
     * Returns false when the source slot is empty or either slot is out of range.
     */
    fun move(fromType: StoreType, fromSlot: Int, toType: StoreType, toSlot: Int): Boolean {
        val current = stores ?: return false
        val fromStore = current.store(fromType)
        val toStore = current.store(toType)
        if (fromSlot !in 0 until fromStore.capacity || toSlot !in 0 until toStore.capacity) {
            return false
        }
        val moving = fromStore.get(fromSlot) ?: return false
        if (fromType == toType && fromSlot == toSlot) {
            return true
        }
        val displaced = toStore.get(toSlot)

        if (fromType == toType) {
            var updated = fromStore.withSlot(fromSlot, null).withSlot(toSlot, moving)
            if (displaced != null) {
                updated = updated.withSlot(fromSlot, displaced)
            }
            stores = current.withStore(updated)
        } else {
            val newFrom = fromStore.withSlot(fromSlot, displaced)
            val newTo = toStore.withSlot(toSlot, null).withSlot(toSlot, moving)
            val newParty = if (toType == StoreType.PARTY) newTo else newFrom
            val newPc = if (toType == StoreType.PC) newTo else newFrom
            stores = PlayerStores(
                owner = current.owner,
                party = newParty,
                pc = newPc,
                pokedex = current.pokedex,
                pcBoxes = current.pcBoxes,
            )
        }
        markDirty()
        return true
    }

    /**
     * Moves the Pokémon at [fromSlot] to the first free slot of [targetType].
     * Returns null when the source slot is empty or the target store is full.
     */
    fun moveToFirstFree(fromType: StoreType, fromSlot: Int, targetType: StoreType): Placement? {
        val current = stores ?: return null
        current.store(fromType).get(fromSlot) ?: return null
        val targetSlot = current.store(targetType).firstFreeSlot() ?: return null
        if (targetType == fromType && targetSlot == fromSlot) {
            return Placement(targetType, targetSlot)
        }
        return if (move(fromType, fromSlot, targetType, targetSlot)) {
            Placement(targetType, targetSlot)
        } else {
            null
        }
    }

    /**
     * Original `PlayerPartyStore.onSecondPassed`: runs every second for an
     * online player outside battle. Fainted party Pokémon recover after
     * `faintedTimer`, damaged Pokémon passively heal after `healTimer`, and
     * fullness and interaction cooldowns advance by 20 ticks.
     */
    fun onSecondPassed(inBattle: Boolean): Boolean {
        val current = stores ?: return false
        if (inBattle) return false
        var party = current.party
        var changed = false
        for ((slot, pokemon) in current.party.slots) {
            var pokemonChanged = false
            if (pokemon.isFainted) {
                pokemon.faintedTimer -= 1
                if (pokemon.faintedTimer <= -1) {
                    val health = kotlin.math.ceil(pokemon.maxHealth * Pokemon.FAINT_AWAKEN_HEALTH_PERCENT).toInt()
                    pokemon.currentHealth = health
                    pokemonChanged = true
                }
            } else if (pokemon.currentHealth < pokemon.maxHealth) {
                pokemon.healTimer -= 1
                if (pokemon.healTimer <= -1) {
                    val amount = maxOf(1.0, pokemon.maxHealth.toDouble() * Pokemon.HEAL_PERCENT)
                    pokemon.currentHealth = pokemon.currentHealth + kotlin.math.round(amount).toInt()
                    pokemonChanged = true
                }
            }
            if (pokemon.currentFullness > 0) {
                val fullness = pokemon.currentFullness
                val cycle = pokemon.metabolismCycle
                pokemon.tickMetabolism(20)
                if (pokemon.currentFullness != fullness || pokemon.metabolismCycle != cycle) {
                    pokemonChanged = true
                }
            }
            if (pokemon.interactionCooldowns.isNotEmpty()) {
                val cooldowns = LinkedHashMap(pokemon.interactionCooldowns)
                pokemon.tickInteractionCooldown(20)
                if (cooldowns != pokemon.interactionCooldowns) {
                    pokemonChanged = true
                }
            }
            if (pokemonChanged) {
                party = party.withSlot(slot, pokemon)
                changed = true
            }
        }
        if (changed) {
            stores = current.withStore(party)
            markDirty()
        }
        return changed
    }

    /**
     * Original `didSleep` for the player's party: sleeping in a bed restores
     * half health, cures status conditions and partially restores move PP.
     */
    fun healPartyOnSleep(): Boolean {
        val current = stores ?: return false
        var party = current.party
        var changed = false
        for ((slot, pokemon) in current.party.slots) {
            val health = pokemon.currentHealth
            val status = pokemon.status
            val pp = pokemon.moves.map { it.pp }
            pokemon.didSleep()
            if (pokemon.currentHealth != health || pokemon.status != status || pokemon.moves.map { it.pp } != pp) {
                party = party.withSlot(slot, pokemon)
                changed = true
            }
        }
        if (changed) {
            stores = current.withStore(party)
            markDirty()
        }
        return changed
    }

    /**
     * Moves the local revision tokens to the ones a completed save produced.
     * Content changed while that save was in flight stays in place.
     */
    fun applyRevisions(saved: StoredPlayerStores) {
        val current = stores ?: return
        current.pokedex.revision = saved.pokedex.revision
        current.pcBoxes.revision = saved.pcBoxes.revision
        stores = PlayerStores(
            owner = current.owner,
            party = current.party.copy(revision = saved.party.revision),
            pc = current.pc.copy(revision = saved.pc.revision),
            pokedex = current.pokedex,
            pcBoxes = current.pcBoxes,
        )
    }

    fun markDirty() {
        dirty = true
        mutationVersion++
    }
}
