package com.cobblemon.paper.storage.mysql

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MysqlConfigTest {
    private fun config(
        host: String,
        port: Int = 3306,
        database: String = "cobblemon",
    ): MysqlConfig = MysqlConfig(
        host = host,
        port = port,
        database = database,
        username = "cobblemon",
        password = "secret",
    )

    @Test
    fun `host accepts letters digits dots hyphens and underscores`() {
        val host = "mysql123-db_01.hosting.example.com"
        val loaded = config(host)

        assertEquals(host, loaded.host)
        assertTrue(loaded.jdbcUrl().contains("//$host:3306/cobblemon"))
    }

    @Test
    fun `jdbc url prefers tls and allows public key retrieval`() {
        val url = config("db123.example.com", port = 3307).jdbcUrl()

        assertTrue(url.startsWith("jdbc:mysql://db123.example.com:3307/cobblemon?"))
        assertTrue(url.contains("sslMode=PREFERRED"))
        assertTrue(url.contains("allowPublicKeyRetrieval=true"))
    }

    @Test
    fun `host and port can be given together in the host field`() {
        assertEquals(
            "db123.example.com" to 3307,
            MysqlConfig.splitHostAndPort(" db123.example.com:3307 ", 3306),
        )
        assertEquals(
            "db123.example.com" to 3307,
            MysqlConfig.splitHostAndPort("jdbc:mysql://db123.example.com:3307/cobblemon", 3306),
        )
        assertEquals(
            "123.45.67.89" to 3306,
            MysqlConfig.splitHostAndPort("123.45.67.89", 3306),
        )
        assertEquals(
            "::1" to 3306,
            MysqlConfig.splitHostAndPort("[::1]", 3306),
        )
    }

    @Test
    fun `invalid host characters and ports are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            config("bad host")
        }
        assertThrows(IllegalArgumentException::class.java) {
            config("db.example.com/path")
        }
        assertThrows(IllegalArgumentException::class.java) {
            MysqlConfig.splitHostAndPort("db.example.com:notaport", 3306)
        }
        assertThrows(IllegalArgumentException::class.java) {
            config("db.example.com", port = 70000)
        }
    }
}
