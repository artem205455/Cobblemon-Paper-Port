package com.cobblemon.paper.plugin.session

import com.cobblemon.paper.engine.pokemon.Pokemon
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
     * Moves the local revision tokens to the ones a completed save produced.
     * Content changed while that save was in flight stays in place.
     */
    fun applyRevisions(saved: StoredPlayerStores) {
        val current = stores ?: return
        stores = PlayerStores(
            owner = current.owner,
            party = current.party.copy(revision = saved.party.revision),
            pc = current.pc.copy(revision = saved.pc.revision),
        )
    }

    fun markDirty() {
        dirty = true
        mutationVersion++
    }
}
