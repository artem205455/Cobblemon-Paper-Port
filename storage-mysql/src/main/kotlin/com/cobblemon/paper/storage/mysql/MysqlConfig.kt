/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.storage.mysql

data class MysqlConfig(
    val host: String,
    val port: Int,
    val database: String,
    val username: String,
    val password: String,
    val maximumPoolSize: Int = 10,
    val minimumIdle: Int = 2,
    val connectionTimeoutMs: Long = 10_000,
    val ioThreads: Int = 2,
) {
    init {
        require(host.isNotBlank()) { "database.host must not be blank" }
        require(port in 1..65535) { "database.port must be in 1..65535, got $port" }
        require(database.isNotBlank()) { "database.name must not be blank" }
        require(DATABASE_NAME.matches(database)) {
            "database.name '$database' may only contain letters, digits, '_', '$' and '-'"
        }
        require(username.isNotBlank()) { "database.username must not be blank" }
        require(maximumPoolSize in 1..128) {
            "database.pool.maximumPoolSize must be in 1..128, got $maximumPoolSize"
        }
        require(minimumIdle in 0..maximumPoolSize) {
            "database.pool.minimumIdle must be in 0..$maximumPoolSize, got $minimumIdle"
        }
        require(connectionTimeoutMs in 250..300_000) {
            "database.pool.connectionTimeout must be in 250..300000 ms, got $connectionTimeoutMs"
        }
        require(ioThreads in 1..64) { "storage.ioThreads must be in 1..64, got $ioThreads" }
    }

    companion object {
        private val DATABASE_NAME = Regex("[A-Za-z0-9_$-]+")
    }
}
