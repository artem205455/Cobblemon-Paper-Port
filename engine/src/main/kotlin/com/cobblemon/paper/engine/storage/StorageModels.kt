/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.storage

import com.cobblemon.paper.engine.core.Identifier
import com.google.gson.JsonObject
import java.nio.charset.StandardCharsets
import java.util.UUID

enum class StoreType {
    PARTY,
    PC,
}

object StorageSizes {
    const val PARTY_SLOTS = 6
    const val PC_BOX_SIZE = 30
    const val PC_BOX_COUNT = 30
    const val PC_SLOTS = PC_BOX_SIZE * PC_BOX_COUNT

    fun capacityOf(type: StoreType): Int = when (type) {
        StoreType.PARTY -> PARTY_SLOTS
        StoreType.PC -> PC_SLOTS
    }

    fun pcBoxOf(slot: Int): Int {
        require(slot in 0 until PC_SLOTS) { "PC slot $slot outside 0 until $PC_SLOTS" }
        return slot / PC_BOX_SIZE
    }

    fun pcSlotOf(slot: Int): Int {
        require(slot in 0 until PC_SLOTS) { "PC slot $slot outside 0 until $PC_SLOTS" }
        return slot % PC_BOX_SIZE
    }

    fun pcSlot(box: Int, slotInBox: Int): Int {
        require(box in 0 until PC_BOX_COUNT) { "PC box $box outside 0 until $PC_BOX_COUNT" }
        require(slotInBox in 0 until PC_BOX_SIZE) { "PC box slot $slotInBox outside 0 until $PC_BOX_SIZE" }
        return box * PC_BOX_SIZE + slotInBox
    }

    fun defaultPosition(type: StoreType): String = when (type) {
        StoreType.PARTY -> "party"
        StoreType.PC -> "pc"
    }

    /**
     * Deterministic store UUID, so an empty store has a stable identity before its
     * first save. The original Cobblemon creates the store UUID on the client and
     * then persists it; a server-only plugin needs a value it can derive locally.
     */
    fun defaultStoreUuid(owner: UUID, type: StoreType): UUID =
        UUID.nameUUIDFromBytes(
            "cobblemon-paper:store:${type.name.lowercase()}:$owner".toByteArray(StandardCharsets.UTF_8)
        )
}

/**
 * A serialized Pokémon as persisted by a storage backend. The [payload] is the
 * canonical JSON produced by the engine codec; the remaining columns exist for
 * indexing and human inspection and must always agree with the payload.
 */
data class StoredPokemon(
    val uuid: UUID,
    val species: Identifier,
    val form: String,
    val level: Int,
    val payload: JsonObject,
    val payloadVersion: Int = CURRENT_PAYLOAD_VERSION,
) {
    init {
        require(level >= 1) { "Level must be at least 1, got $level" }
        require(form.isNotBlank()) { "Form must not be blank" }
        require(payloadVersion > 0) { "Payload version must be positive, got $payloadVersion" }
    }

    companion object {
        const val CURRENT_PAYLOAD_VERSION = 1
    }
}

/**
 * A persisted store. [revision] is the optimistic concurrency token: saving is
 * only allowed when the stored revision matches, and every successful save
 * increments it.
 */
data class StoredStore(
    val uuid: UUID,
    val owner: UUID,
    val type: StoreType,
    val position: String,
    val capacity: Int,
    val revision: Long,
    val slots: Map<Int, StoredPokemon> = emptyMap(),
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

    fun get(slot: Int): StoredPokemon? = slots[slot]
}

/**
 * A persisted player Pokédex payload. The payload is the canonical JSON
 * produced by [com.cobblemon.paper.engine.pokedex.PokedexJsonCodec];
 * [revision] is the optimistic concurrency token for this row.
 */
data class StoredPokedex(
    val owner: UUID,
    val payload: JsonObject = JsonObject(),
    val payloadVersion: Int = CURRENT_PAYLOAD_VERSION,
    val revision: Long = 0L,
) {
    init {
        require(payloadVersion > 0) { "Pokedex payload version must be positive, got $payloadVersion" }
        require(revision >= 0) { "Pokedex revision must not be negative, got $revision" }
    }

    companion object {
        const val CURRENT_PAYLOAD_VERSION = 1
    }
}

/**
 * A persisted player PC box configuration payload (box names and wallpapers).
 * The payload is the canonical JSON produced by [PcBoxes.encode]; [revision]
 * is the optimistic concurrency token for this row.
 */
data class StoredPcBoxes(
    val owner: UUID,
    val payload: JsonObject = JsonObject(),
    val payloadVersion: Int = CURRENT_PAYLOAD_VERSION,
    val revision: Long = 0L,
) {
    init {
        require(payloadVersion > 0) { "PC boxes payload version must be positive, got $payloadVersion" }
        require(revision >= 0) { "PC boxes revision must not be negative, got $revision" }
    }

    companion object {
        const val CURRENT_PAYLOAD_VERSION = 1
    }
}

/**
 * The aggregate saved and loaded for one player: the party, the PC, the
 * Pokédex and the PC box configuration. A Pokémon can only be in one slot of
 * one store, including across the party/PC boundary.
 */
data class StoredPlayerStores(
    val owner: UUID,
    val party: StoredStore,
    val pc: StoredStore,
    val pokedex: StoredPokedex = StoredPokedex(owner),
    val pcBoxes: StoredPcBoxes = StoredPcBoxes(owner),
) {
    init {
        require(party.owner == owner) { "Party store belongs to ${party.owner}, not $owner" }
        require(pc.owner == owner) { "PC store belongs to ${pc.owner}, not $owner" }
        require(pokedex.owner == owner) { "Pokedex belongs to ${pokedex.owner}, not $owner" }
        require(pcBoxes.owner == owner) { "PC boxes belong to ${pcBoxes.owner}, not $owner" }
        require(party.type == StoreType.PARTY) { "Expected PARTY store, got ${party.type}" }
        require(pc.type == StoreType.PC) { "Expected PC store, got ${pc.type}" }
        require(party.capacity == StorageSizes.PARTY_SLOTS) {
            "Party capacity must be ${StorageSizes.PARTY_SLOTS}, got ${party.capacity}"
        }
        require(pc.capacity == StorageSizes.PC_SLOTS) {
            "PC capacity must be ${StorageSizes.PC_SLOTS}, got ${pc.capacity}"
        }
        require(party.uuid != pc.uuid) { "Party and PC cannot share store UUID ${party.uuid}" }
        val partyPokemon = party.slots.values.map { it.uuid }.toSet()
        val pcPokemon = pc.slots.values.map { it.uuid }.toSet()
        require(partyPokemon.intersect(pcPokemon).isEmpty()) {
            "The same Pokémon is in both the party and the PC"
        }
    }

    fun store(type: StoreType): StoredStore = when (type) {
        StoreType.PARTY -> party
        StoreType.PC -> pc
    }

    /**
     * Replaces only the revision tokens with the ones a previous save produced,
     * keeping the (newer) captured content. Used when a save has to be queued
     * behind one that is still in flight.
     */
    fun rebaseRevisions(saved: StoredPlayerStores): StoredPlayerStores = copy(
        party = party.copy(revision = saved.party.revision),
        pc = pc.copy(revision = saved.pc.revision),
        pokedex = pokedex.copy(revision = saved.pokedex.revision),
        pcBoxes = pcBoxes.copy(revision = saved.pcBoxes.revision),
    )
}
