package com.cobblemon.paper.engine.data

import com.cobblemon.paper.engine.stats.Stats
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.UUID
import java.util.zip.GZIPOutputStream

class LegacyStoreImporterTest {
    companion object {
        private lateinit var species: SpeciesRegistry
        private lateinit var codec: PokemonJsonCodec
        private lateinit var importer: LegacyStoreImporter

        @JvmStatic
        @BeforeAll
        fun load() {
            species = SpeciesRegistry.loadFromClasspath()
            codec = PokemonJsonCodec(species)
            importer = LegacyStoreImporter(species, codec)
        }
    }

    @Test
    fun `old party store JSON with Base IVs and MoveName imports`() {
        val store = """
            {
              "SlotCount": 6,
              "Slot0": {
                "UUID": [1, 2, 3, 4],
                "Species": "cobblemon:pikachu",
                "FormId": "Normal",
                "Level": 25,
                "IVs": {
                  "Base": {
                    "HP": 31, "Attack": 30, "Defence": 29,
                    "Special Attack": 28, "Special Defence": 27, "Speed": 26
                  }
                },
                "EVs": {"HP": 4, "Speed": 252},
                "MoveSet": [
                  {"MoveName": "thunderbolt", "MovePP": 15, "RaisedPPStages": 0},
                  {"MoveName": "quickattack", "MovePP": 30, "RaisedPPStages": 0}
                ],
                "Ability": {"AbilityName": "static"},
                "Status": {"StatusName": "burn"},
                "HeldItem": {"id": "cobblemon:light_ball"},
                "Gender": "FEMALE",
                "Shiny": 1,
                "Friendship": 120,
                "Health": 50,
                "Nature": "hardy",
                "OriginalTrainer": "11111111-2222-3333-4444-555555555555"
              },
              "Slot1": {
                "UUID": [5, 6, 7, 8],
                "Species": "cobblemon:bulbasaur",
                "Level": 10
              }
            }
        """.trimIndent()
        val pokemon = importer.importAnyFile(store)
        assertEquals(2, pokemon.size)
        val pikachu = pokemon[0]
        assertEquals(UUID.fromString("00000001-0000-0002-0000-000300000004"), pikachu.uuid)
        assertEquals("pikachu", pikachu.species.id.path)
        assertEquals(25, pikachu.level)
        assertEquals(31, pikachu.ivs[Stats.HP])
        assertEquals(26, pikachu.ivs[Stats.SPEED])
        assertEquals(252, pikachu.evs[Stats.SPEED])
        assertEquals("static", pikachu.ability?.path)
        assertEquals(listOf("thunderbolt", "quickattack"), pikachu.moves.map { it.move.path })
        assertEquals(15, pikachu.moves[0].pp)
        assertEquals("brn", pikachu.status)
        assertEquals("light_ball", pikachu.heldItem?.path)
        assertEquals("bulbasaur", pokemon[1].species.id.path)
    }

    @Test
    fun `old PC store JSON imports every box slot`() {
        val store = """
            {
              "BoxCount": 2,
              "BoxCountLocked": true,
              "Box0": {
                "BoxName": "Old Box",
                "Slot0": {
                  "UUID": "22222222-2222-3333-4444-555555555555",
                  "Species": "cobblemon:bulbasaur",
                  "Level": 12
                },
                "Slot29": {
                  "UUID": "33333333-2222-3333-4444-555555555555",
                  "Species": "cobblemon:squirtle",
                  "Level": 13
                }
              },
              "Box1": {
                "Slot0": {
                  "UUID": "44444444-2222-3333-4444-555555555555",
                  "Species": "cobblemon:charmander",
                  "Level": 14
                }
              }
            }
        """.trimIndent()
        val pokemon = importer.importAnyFile(store)
        assertEquals(3, pokemon.size)
        assertEquals(listOf("bulbasaur", "squirtle", "charmander"), pokemon.map { it.species.id.path })
        assertEquals(listOf(12, 13, 14), pokemon.map { it.level })
    }

    @Test
    fun `old SNBT store and NDJSON MongoDB exports import`() {
        val snbt = """
            {
              SlotCount: 1,
              Slot0: {
                UUID: [I;9,10,11,12],
                Species: "cobblemon:pidgey",
                Level: 8,
                IVs: {HP: 31, Speed: 31},
                MoveSet: [{MoveName: "tackle", MovePP: 35, RaisedPPStages: 0}],
                Ability: {AbilityName: "keeneye"}
              }
            }
        """.trimIndent()
        val snbtPokemon = importer.importAnyFile(snbt)
        assertEquals(1, snbtPokemon.size)
        assertEquals("pidgey", snbtPokemon[0].species.id.path)
        assertEquals(31, snbtPokemon[0].ivs[Stats.HP])

        val ndjson = listOf(
            """{"pokemon": {"uuid": "55555555-2222-3333-4444-555555555555", "species": "cobblemon:eevee", "level": {"${'$'}numberInt": "15"}}}""",
            """{"_id": {"${'$'}oid": "65a1b2c3d4e5f60718293a4b"}, "uuid": "66666666-2222-3333-4444-555555555555", "species": "cobblemon:oddish", "level": 9}""",
        ).joinToString("\n")
        val mongoPokemon = importer.importMongoDocuments(ndjson)
        assertEquals(2, mongoPokemon.size)
        assertEquals(listOf("eevee", "oddish"), mongoPokemon.map { it.species.id.path })
        assertEquals(listOf(15, 9), mongoPokemon.map { it.level })
    }

    @Test
    fun `old MongoDB player document with party and PC arrays imports`() {
        val document = """
            {
              "_id": {"${'$'}oid": "65a1b2c3d4e5f60718293a4b"},
              "party": [
                {"uuid": "77777777-2222-3333-4444-555555555555", "species": "cobblemon:pikachu", "level": 20}
              ],
              "pc": [
                {"pokemon": {"uuid": "88888888-2222-3333-4444-555555555555", "species": "cobblemon:bulbasaur", "level": 11}}
              ]
            }
        """.trimIndent()
        val pokemon = importer.importMongoDocuments(document)
        assertEquals(2, pokemon.size)
        assertTrue(pokemon.any { it.species.id.path == "pikachu" })
        assertTrue(pokemon.any { it.species.id.path == "bulbasaur" })
        assertEquals(2, pokemon.map { it.uuid }.toSet().size)
    }

    @Test
    fun `binary gzip NBT Pokemon file imports through the binary reader`() {
        val output = ByteArrayOutputStream()
        GZIPOutputStream(output).use { gzip ->
            DataOutputStream(gzip).use { out ->
                out.writeByte(10) // root compound
                out.writeUTF("") // root name (short, empty)
                out.writeByte(11) // UUID int array
                out.writeUTF("UUID")
                out.writeInt(4)
                listOf(9, 10, 11, 12).forEach(out::writeInt)
                out.writeByte(8) // Species string
                out.writeUTF("Species")
                out.writeUTF("cobblemon:charmander")
                out.writeByte(3) // Level int
                out.writeUTF("Level")
                out.writeInt(12)
                out.writeByte(0) // end root compound
            }
        }
        val pokemon = importer.importBinaryFile(output.toByteArray())
        assertEquals(1, pokemon.size)
        assertEquals("charmander", pokemon[0].species.id.path)
        assertEquals(12, pokemon[0].level)
        assertEquals(UUID.fromString("00000009-0000-000a-0000-000b0000000c"), pokemon[0].uuid)
    }
}
