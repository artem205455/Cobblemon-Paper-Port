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
        require(
            HOST.matches(host) || IPV6.matches(host) || IPV6_BRACKETED.matches(host)
        ) {
            "database.host '$host' may only contain letters, digits, '.', '-', '_' " +
                "(or be an IPv6 address)"
        }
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

    /**
     * JDBC URL for this database. TLS is used when the server supports it and
     * plain TCP otherwise (`sslMode=PREFERRED`), which works on shared hosting
     * where TLS is required as well as on local servers without certificates.
     */
    fun jdbcUrl(): String {
        val hostPart = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
        return "jdbc:mysql://$hostPart:$port/$database" +
            "?useUnicode=true&characterEncoding=utf8" +
            "&sslMode=PREFERRED&allowPublicKeyRetrieval=true"
    }

    companion object {
        private val DATABASE_NAME = Regex("[A-Za-z0-9_$-]+")
        private val HOST = Regex("[A-Za-z0-9_.-]+")
        private val IPV6 = Regex("[0-9A-Fa-f:]+")
        private val IPV6_BRACKETED = Regex("\\[[0-9A-Fa-f:]+]")

        /**
         * Accepts a plain host name (`db123.host.example.com`), an IP address,
         * or `host:port`, and returns the clean host and port. Pasting a
         * `jdbc:mysql://...` URL into the host setting is tolerated too.
         */
        fun splitHostAndPort(rawHost: String, fallbackPort: Int): Pair<String, Int> {
            var value = rawHost.trim()
            if (value.startsWith("jdbc:mysql://", ignoreCase = true)) {
                value = value.substring("jdbc:mysql://".length)
            } else if (value.startsWith("mysql://", ignoreCase = true)) {
                value = value.substring("mysql://".length)
            }
            val slash = value.indexOf('/')
            if (slash >= 0) {
                value = value.substring(0, slash)
            }
            if (value.isEmpty()) {
                return value to fallbackPort
            }
            if (value.startsWith("[")) {
                val end = value.indexOf(']')
                if (end > 0) {
                    val host = value.substring(1, end)
                    val rest = value.substring(end + 1)
                    val port = if (rest.startsWith(":")) {
                        parsePort(rest.substring(1))
                    } else {
                        fallbackPort
                    }
                    return host to port
                }
            }
            val colon = value.indexOf(':')
            if (colon > 0 && value.indexOf(':', colon + 1) < 0) {
                val host = value.substring(0, colon)
                val portText = value.substring(colon + 1)
                val port = if (portText.isEmpty()) fallbackPort else parsePort(portText)
                return host to port
            }
            return value to fallbackPort
        }

        private fun parsePort(text: String): Int {
            val port = text.toIntOrNull()
                ?: throw IllegalArgumentException("database.port must be a number, got '$text'")
            if (port !in 1..65535) {
                throw IllegalArgumentException("database.port must be in 1..65535, got $port")
            }
            return port
        }
    }
}
