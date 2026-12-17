/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.storage

import com.cobblemon.paper.engine.pokedex.PokedexProgress
import com.cobblemon.paper.engine.pokemon.Pokemon
import java.util.UUID

/**
 * Immutable view of one store. Slot changes return new snapshots instead of
 * mutating shared state, which keeps a captured snapshot safe to hand to a
 * storage thread while the game thread keeps working.
 */
data class PokemonStoreSnapshot(
    val uuid: UUID,
    val owner: UUID,
    val type: StoreType,
    val position: String,
    val capacity: Int,
    val revision: Long = 0L,
    val slots: Map<Int, Pokemon> = emptyMap(),
) {
    init {
        require(capacity > 0) { "Store capacity must be positive, got $capacity" }
        require(position.isNotBlank()) { "Store position must not be blank" }
        require(revision >= 0) { "Store revision must not be negative, got $revision" }
        require(slots.keys.all { it in 0 until capacity }) {
            "Slot indexes ${slots.keys.filter { it !in 0 until capacity }} are outside 0 until $capacity"
        }
        val pokemonUuids = slots.values.map { it.uuid }
        require(pokemonUuids.size == pokemonUuids.toSet().size) {
            "Store $uuid contains the same Pokémon more than once"
        }
    }

    fun get(slot: Int): Pokemon? = slots[slot]

    fun pokemon(): List<Pokemon> = slots.toSortedMap().values.toList()

    fun findByUuid(pokemonUuid: UUID): Pokemon? = slots.values.firstOrNull { it.uuid == pokemonUuid }

    fun firstFreeSlot(): Int? = (0 until capacity).firstOrNull { it !in slots }

    /**
     * Puts [pokemon] into [slot], or removes whatever is in [slot] when null.
     * Putting a Pokémon that already sits in another slot of this store moves
     * it, preserving the one-Pokémon-one-slot invariant.
     */
    fun withSlot(slot: Int, pokemon: Pokemon?): PokemonStoreSnapshot {
        require(slot in 0 until capacity) { "Slot $slot is outside 0 until $capacity" }
        val updated = slots.toMutableMap()
        if (pokemon == null) {
            updated.remove(slot)
        } else {
            updated.entries
                .firstOrNull { it.key != slot && it.value.uuid == pokemon.uuid }
                ?.let { updated.remove(it.key) }
            updated[slot] = pokemon
        }
        return copy(slots = updated.toSortedMap())
    }

    fun remove(pokemonUuid: UUID): PokemonStoreSnapshot =
        copy(slots = slots.filterValues { it.uuid != pokemonUuid }.toSortedMap())
}

/**
 * The in-memory party and PC of one player. Slot and Pokémon UUID invariants
 * match [StoredPlayerStores], so the value can be encoded without a second
 * validation pass.
 */
data class PlayerStores(
    val owner: UUID,
    val party: PokemonStoreSnapshot,
    val pc: PokemonStoreSnapshot,
    val pokedex: PokedexProgress = PokedexProgress(owner),
    val pcBoxes: PcBoxes = PcBoxes.defaults(),
) {
    init {
        require(party.owner == owner) { "Party store belongs to ${party.owner}, not $owner" }
        require(pc.owner == owner) { "PC store belongs to ${pc.owner}, not $owner" }
        require(pokedex.owner == owner) { "Pokédex belongs to ${pokedex.owner}, not $owner" }
        require(party.type == StoreType.PARTY) { "Expected PARTY store, got ${party.type}" }
        require(pc.type == StoreType.PC) { "Expected PC store, got ${pc.type}" }
        require(party.capacity == StorageSizes.PARTY_SLOTS) {
            "Party capacity must be ${StorageSizes.PARTY_SLOTS}, got ${party.capacity}"
        }
        require(pc.capacity == StorageSizes.PC_SLOTS) {
            "PC capacity must be ${StorageSizes.PC_SLOTS}, got ${pc.capacity}"
        }
        require(party.uuid != pc.uuid) { "Party and PC cannot share store UUID ${party.uuid}" }
        val shared = party.slots.values.map { it.uuid }.toSet()
            .intersect(pc.slots.values.map { it.uuid }.toSet())
        require(shared.isEmpty()) {
            "The same Pokémon is in both the party and the PC: ${shared.joinToString()}"
        }
    }

    fun store(type: StoreType): PokemonStoreSnapshot = when (type) {
        StoreType.PARTY -> party
        StoreType.PC -> pc
    }

    fun withStore(store: PokemonStoreSnapshot): PlayerStores = when (store.type) {
        StoreType.PARTY -> copy(party = store)
        StoreType.PC -> copy(pc = store)
    }

    fun withPokedex(value: PokedexProgress): PlayerStores = copy(pokedex = value)

    fun withPcBoxes(value: PcBoxes): PlayerStores = copy(pcBoxes = value)

    companion object {
        fun fresh(owner: UUID): PlayerStores = PlayerStores(
            owner = owner,
            party = freshStore(owner, StoreType.PARTY),
            pc = freshStore(owner, StoreType.PC),
        )

        fun freshStore(owner: UUID, type: StoreType, revision: Long = 0L): PokemonStoreSnapshot =
            PokemonStoreSnapshot(
                uuid = StorageSizes.defaultStoreUuid(owner, type),
                owner = owner,
                type = type,
                position = StorageSizes.defaultPosition(type),
                capacity = StorageSizes.capacityOf(type),
                revision = revision,
            )
    }
}
