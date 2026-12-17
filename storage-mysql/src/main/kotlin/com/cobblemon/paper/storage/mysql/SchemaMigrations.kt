/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.storage.mysql

import java.sql.Connection

/**
 * Ordered, idempotent schema migrations. Migration 1 uses
 * CREATE TABLE IF NOT EXISTS, and migration 2 checks information_schema
 * before adding its unique index, so a failed migration can be retried safely.
 * MySQL commits DDL implicitly, so a migration is recorded only after all of
 * its statements succeeded.
 */
internal object SchemaMigrations {
    private data class Migration(
        val version: Int,
        val statements: List<String>,
        val alreadyApplied: (Connection) -> Boolean = { false },
    )

    private val migrations: List<Migration> = listOf(
        Migration(
            version = 1,
            statements = listOf(
                """
                CREATE TABLE IF NOT EXISTS players (
                    uuid        BINARY(16) PRIMARY KEY,
                    name        VARCHAR(16) NULL,
                    created_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    updated_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
                )
                """.trimIndent(),
                """
                CREATE TABLE IF NOT EXISTS pokemon (
                    uuid            BINARY(16) PRIMARY KEY,
                    species         VARCHAR(128) NOT NULL,
                    form            VARCHAR(128) NOT NULL,
                    level           INT NOT NULL,
                    payload         JSON NOT NULL,
                    payload_version INT NOT NULL,
                    revision        BIGINT NOT NULL DEFAULT 1,
                    updated_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
                )
                """.trimIndent(),
                """
                CREATE TABLE IF NOT EXISTS stores (
                    store_uuid  BINARY(16) PRIMARY KEY,
                    owner_uuid  BINARY(16) NOT NULL,
                    store_type  VARCHAR(32) NOT NULL,
                    revision    BIGINT NOT NULL DEFAULT 1,
                    updated_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    KEY idx_stores_owner (owner_uuid)
                )
                """.trimIndent(),
                """
                CREATE TABLE IF NOT EXISTS store_slots (
                    store_uuid   BINARY(16) NOT NULL,
                    position     VARCHAR(128) NOT NULL,
                    slot_index   INT NOT NULL,
                    pokemon_uuid BINARY(16) NULL,
                    PRIMARY KEY (store_uuid, slot_index)
                )
                """.trimIndent(),
            ),
        ),
        Migration(
            version = 2,
            alreadyApplied = { connection ->
                indexExists(connection, "store_slots", "uq_store_slots_pokemon")
            },
            statements = listOf(
                // A Pokémon can only occupy one slot across all stores. The
                // index also speeds up the orphan-row cleanup on release.
                "ALTER TABLE store_slots ADD UNIQUE KEY uq_store_slots_pokemon (pokemon_uuid)",
            ),
        ),
        Migration(
            version = 3,
            alreadyApplied = { connection -> columnExists(connection, "players", "pokedex_payload") },
            statements = listOf(
                "ALTER TABLE players ADD COLUMN pokedex_payload JSON NULL",
            ),
        ),
        Migration(
            version = 4,
            alreadyApplied = { connection -> columnExists(connection, "players", "pc_boxes_payload") },
            statements = listOf(
                "ALTER TABLE players ADD COLUMN pc_boxes_payload JSON NULL",
            ),
        ),
    )

    private fun columnExists(connection: Connection, table: String, column: String): Boolean =
        connection.prepareStatement(
            "SELECT 1 FROM information_schema.columns " +
                "WHERE table_schema = DATABASE() AND table_name = ? AND column_name = ? LIMIT 1"
        ).use { statement ->
            statement.setString(1, table)
            statement.setString(2, column)
            statement.executeQuery().use { rows -> rows.next() }
        }

    fun apply(connection: Connection) {
        connection.createStatement().use { statement ->
            statement.executeUpdate(
                """
                CREATE TABLE IF NOT EXISTS schema_migrations (
                    version     INT PRIMARY KEY,
                    applied_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
                )
                """.trimIndent()
            )
        }

        val applied = mutableSetOf<Int>()
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT version FROM schema_migrations").use { rows ->
                while (rows.next()) {
                    applied.add(rows.getInt(1))
                }
            }
        }

        for (migration in migrations) {
            if (migration.version in applied) {
                continue
            }
            if (!migration.alreadyApplied(connection)) {
                for (sql in migration.statements) {
                    connection.createStatement().use { statement -> statement.executeUpdate(sql) }
                }
            }
            connection.prepareStatement(
                "INSERT IGNORE INTO schema_migrations (version) VALUES (?)"
            ).use { statement ->
                statement.setInt(1, migration.version)
                statement.executeUpdate()
            }
        }
    }

    private fun indexExists(connection: Connection, table: String, index: String): Boolean =
        connection.prepareStatement(
            "SELECT 1 FROM information_schema.statistics " +
                "WHERE table_schema = DATABASE() AND table_name = ? AND index_name = ? LIMIT 1"
        ).use { statement ->
            statement.setString(1, table)
            statement.setString(2, index)
            statement.executeQuery().use { rows -> rows.next() }
        }
}
