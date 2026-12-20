package com.cobblemon.paper.plugin.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ConfigTextTest {
    @Test
    fun `reads database values when a previous line has an unclosed quote`() {
        val text = """
            database:
              host: "db.plugged.host"
              port: 3306
              name: "cobblemon"
              username: "user
              password: "2txYz2>Juab9NUjBhnirNn)v"
              pool:
                maximumPoolSize: 10
        """.trimIndent()

        val values = ConfigText.parse(text)

        assertEquals("db.plugged.host", values["database.host"])
        assertEquals("3306", values["database.port"])
        assertEquals("cobblemon", values["database.name"])
        assertEquals("user", values["database.username"])
        assertEquals("2txYz2>Juab9NUjBhnirNn)v", values["database.password"])
        assertEquals("10", values["database.pool.maximumPoolSize"])
    }

    @Test
    fun `host accepts letters digits dots hyphens and embedded port`() {
        val text = """
            database:
              host: 'mysql123-db_01.hosting.example.com:3307'
              password: "a\"b\\c"
        """.trimIndent()

        val values = ConfigText.parse(text)

        assertEquals("mysql123-db_01.hosting.example.com:3307", values["database.host"])
        assertEquals("a\"b\\c", values["database.password"])
    }

    @Test
    fun `tolerates extra indentation, tabs and inline comments`() {
        val text = """
            database:
              host: "db123.example.com" # host from the hosting panel
              port: 3307
                password: 'secret#value'
            storage:
              type: file
              directory: "playerdata"
        """.trimIndent()

        val values = ConfigText.parse(text)

        assertEquals("db123.example.com", values["database.host"])
        assertEquals("3307", values["database.port"])
        assertEquals("secret#value", values["database.password"])
        assertEquals("file", values["storage.type"])
        assertEquals("playerdata", values["storage.directory"])
    }

    @Test
    fun `missing keys stay absent`() {
        val values = ConfigText.parse("# only comments\nstorage:\n  type: auto\n")

        assertEquals("auto", values["storage.type"])
        assertNull(values["database.host"])
    }
}
