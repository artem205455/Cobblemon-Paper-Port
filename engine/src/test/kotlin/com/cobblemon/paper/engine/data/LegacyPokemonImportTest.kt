package com.cobblemon.paper.engine.data

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.stats.Stats
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.random.Random

class LegacyPokemonImportTest {
    companion object {
        private lateinit var registry: SpeciesRegistry
        private lateinit var codec: PokemonJsonCodec
        private lateinit var importer: LegacyPokemonImporter

        @JvmStatic
        @BeforeAll
        fun load() {
            registry = SpeciesRegistry.loadFromClasspath()
            codec = PokemonJsonCodec(registry)
            importer = LegacyPokemonImporter(registry, codec)
        }
    }

    @Test
    fun `canonical and legacy JSON payloads import`() {
        val canonical = codec.encode(PokemonFactory.create(registry.require("pikachu"), level = 20, random = Random(1)))
        val imported = importer.importJson(canonical.toString())
        assertEquals(canonical, codec.encode(imported))

        val legacy = """
            {
              "UUID": [1, 2, 3, 4],
              "Species": "cobblemon:pikachu",
              "Level": 25,
              "IVs": {
                "HP": 31, "Attack": 30, "Defence": 29,
                "Special Attack": 28, "Special Defence": 27, "Speed": 26
              },
              "EVs": {"HP": 4, "Speed": 252},
              "MoveSet": [{"id": "thunderbolt", "pp": 15, "ppMax": 15}],
              "Ability": "static",
              "Gender": "FEMALE",
              "Shiny": 1,
              "Friendship": 120,
              "Health": 50,
              "ScaleModifier": 1.5,
              "Nickname": "Old Sparky",
              "OriginalTrainer": "11111111-2222-3333-4444-555555555555"
            }
        """.trimIndent()
        val pokemon = importer.importJson(legacy)
        assertEquals(UUID.fromString("00000001-0000-0002-0000-000300000004"), pokemon.uuid)
        assertEquals("pikachu", pokemon.species.id.path)
        assertEquals(25, pokemon.level)
        assertEquals(31, pokemon.ivs[Stats.HP])
        assertEquals(26, pokemon.ivs[Stats.SPEED])
        assertEquals(252, pokemon.evs[Stats.SPEED])
        assertEquals(Gender.FEMALE, pokemon.gender)
        assertTrue(pokemon.shiny)
        assertEquals(120, pokemon.friendship)
        assertEquals(50, pokemon.currentHealth)
        assertEquals(1.5F, pokemon.scaleModifier)
        assertEquals("Old Sparky", pokemon.nickname)
        assertEquals("static", pokemon.ability?.path)
        assertEquals("thunderbolt", pokemon.moves.single().move.path)
        assertEquals(15, pokemon.moves.single().pp)
        assertEquals("11111111-2222-3333-4444-555555555555", pokemon.originalTrainer)
    }

    @Test
    fun `SNBT compounds import into the canonical model`() {
        val snbt = """
            {
              UUID:[I;1,2,3,4],
              Species:"cobblemon:pikachu",
              Level:30,
              Experience:33750,
              Friendship:70,
              Health:40,
              Gender:"MALE",
              IVs:{HP:31,Attack:31,Defence:31,SpecialAttack:31,SpecialDefence:31,Speed:31},
              EVs:{Speed:252},
              MoveSet:[{id:"thunderbolt",pp:15,ppMax:15},{id:"quick_attack",pp:30,ppMax:30}],
              BenchedMoves:["irontail"],
              Ability:"static",
              Shiny:1b,
              ScaleModifier:1.2f,
              HeldItem:"cobblemon:light_ball"
            }
        """.trimIndent()
        val pokemon = importer.importAny(snbt)
        assertEquals(UUID.fromString("00000001-0000-0002-0000-000300000004"), pokemon.uuid)
        assertEquals(30, pokemon.level)
        assertEquals(33750, pokemon.experience)
        assertEquals(70, pokemon.friendship)
        assertEquals(40, pokemon.currentHealth)
        assertEquals(Gender.MALE, pokemon.gender)
        assertEquals(31, pokemon.ivs[Stats.SPECIAL_ATTACK])
        assertEquals(31, pokemon.ivs[Stats.SPECIAL_DEFENCE])
        assertEquals(252, pokemon.evs[Stats.SPEED])
        assertEquals(listOf("thunderbolt", "quick_attack"), pokemon.moves.map { it.move.path })
        assertEquals(listOf(Identifier.cobblemon("irontail")), pokemon.benchedMoves)
        assertTrue(pokemon.shiny)
        assertEquals(1.2F, pokemon.scaleModifier)
        assertEquals("cobblemon:light_ball", pokemon.heldItem?.toString())
    }

    @Test
    fun `MongoDB extended JSON documents import`() {
        val mongo = """
            {
              "_id": {"${'$'}oid": "65a1b2c3d4e5f60718293a4b"},
              "uuid": "11111111-2222-3333-4444-555555555555",
              "species": "cobblemon:pikachu",
              "form": "Normal",
              "level": {"${'$'}numberInt": "30"},
              "experience": {"${'$'}numberLong": "33750"},
              "ivs": {
                "hp": {"${'$'}numberInt": "31"},
                "attack": {"${'$'}numberInt": "30"},
                "defence": {"${'$'}numberDouble": "29.0"},
                "special_attack": {"${'$'}numberInt": "28"},
                "special_defence": {"${'$'}numberInt": "27"},
                "speed": {"${'$'}numberInt": "26"}
              },
              "evs": {"speed": {"${'$'}numberInt": "252"}},
              "moves": [{"move": "thunderbolt", "pp": 10, "maxPp": 15}],
              "gender": "MALE",
              "shiny": false,
              "health": {"${'$'}numberInt": "20"},
              "ability": "cobblemon:static",
              "friendship": 90
            }
        """.trimIndent()
        val pokemon = importer.importMongo(mongo)
        assertEquals(UUID.fromString("11111111-2222-3333-4444-555555555555"), pokemon.uuid)
        assertEquals(30, pokemon.level)
        assertEquals(33750, pokemon.experience)
        assertEquals(31, pokemon.ivs[Stats.HP])
        assertEquals(29, pokemon.ivs[Stats.DEFENCE])
        assertEquals(252, pokemon.evs[Stats.SPEED])
        assertEquals(20, pokemon.currentHealth)
        assertEquals("thunderbolt", pokemon.moves.single().move.path)
        assertFalse(pokemon.shiny)
    }

    @Test
    fun `binary UUIDs and nested Mongo wrappers import`() {
        val bytes = ByteArray(16)
        for (i in bytes.indices) bytes[i] = (i + 1).toByte()
        val base64 = java.util.Base64.getEncoder().encodeToString(bytes)
        val document = """
            {
              "pokemon": {
                "uuid": {"${'$'}binary": {"base64": "$base64", "subType": "04"}},
                "species": "cobblemon:bulbasaur",
                "level": 10
              }
            }
        """.trimIndent()
        val pokemon = importer.importMongo(document)
        var high = 0L
        var low = 0L
        for (i in 0 until 8) {
            high = (high shl 8) or (bytes[i].toLong() and 0xFF)
            low = (low shl 8) or (bytes[i + 8].toLong() and 0xFF)
        }
        val expected = UUID(high, low)
        assertEquals(expected, pokemon.uuid)
        assertEquals("bulbasaur", pokemon.species.id.path)
        assertEquals(10, pokemon.level)
        assertNotNull(pokemon.ability)
    }
}
