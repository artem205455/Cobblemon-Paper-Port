/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.storage.mysql

import java.nio.ByteBuffer
import java.util.UUID

/** Converts UUIDs to and from the BINARY(16) columns of the schema. */
internal object Uuids {
    fun toBytes(uuid: UUID): ByteArray = ByteBuffer.allocate(16)
        .putLong(uuid.mostSignificantBits)
        .putLong(uuid.leastSignificantBits)
        .array()

    fun fromBytes(bytes: ByteArray): UUID {
        require(bytes.size == 16) { "UUID column must be BINARY(16), got ${bytes.size} bytes" }
        val buffer = ByteBuffer.wrap(bytes)
        return UUID(buffer.long, buffer.long)
    }
}
