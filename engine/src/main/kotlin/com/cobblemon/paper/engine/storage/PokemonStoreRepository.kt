/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.storage

import java.util.UUID
import java.util.concurrent.CompletableFuture

/**
 * Storage port for a player's party and PC. All methods must be safe to call
 * from any thread and must never block the caller while doing I/O.
 */
interface PokemonStoreRepository {
    /**
     * Loads the player's party and PC. Stores that have never been saved are
     * returned empty with revision 0.
     */
    fun load(owner: UUID): CompletableFuture<StoredPlayerStores>

    /**
     * Atomically saves the player's party and PC. If either stored revision does
     * not match [StoredPlayerStores]'s revision, nothing is written and the
     * future fails with [StorageConflictException]. On success the returned
     * value has the new revisions.
     *
     * [playerName] is optional; when present it is recorded in the players
     * table (and never logged by the backend).
     */
    fun save(
        stores: StoredPlayerStores,
        playerName: String? = null,
    ): CompletableFuture<StoredPlayerStores>

    /**
     * Stops accepting work, waits briefly for in-flight saves and releases the
     * backend's resources. After this call the repository must not be used.
     */
    fun close()
}
