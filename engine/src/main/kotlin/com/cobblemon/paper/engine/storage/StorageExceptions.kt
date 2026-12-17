/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.storage

import java.util.UUID

open class StorageException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * A save tried to overwrite a store that changed since it was loaded. The
 * backend never silently overwrites the newer row.
 */
class StorageConflictException(
    val storeUuid: UUID,
    val expectedRevision: Long,
    val actualRevision: Long,
) : StorageException(
    "Store $storeUuid was modified: expected revision $expectedRevision, database has $actualRevision"
)

/**
 * The backend could not be reached or returned an error. Callers may retry the
 * operation; nothing was committed.
 */
class StorageUnavailableException(message: String, cause: Throwable? = null) : StorageException(message, cause)
