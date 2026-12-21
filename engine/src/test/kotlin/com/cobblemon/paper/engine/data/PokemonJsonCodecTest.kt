package com.cobblemon.paper.engine.data

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.pokemon.MoveSlot
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.stats.EVs
import com.cobblemon.paper.engine.stats.IVs
import com.cobblemon.paper.engine.stats.Natures
import com.cobblemon.paper.engine.stats.Stats
import com.cobblemon.paper.engine.storage.PlayerStores
import com.cobblemon.paper.engine.storage.StoredPokemon
import com.cobblemon.paper.engine.storage.StoreType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.random.Random

class PokemonJsonCodecTest {
    companion object {
        private lateinit var registry: SpeciesRegistry
        private lateinit var codec: PokemonJsonCodec

        @JvmStatic
        @BeforeAll
        fun loadSpecies() {
            registry = SpeciesRegistry.loadFromClasspath()
            codec = PokemonJsonCodec(registry)
        }
    }

    private fun samplePokemon(): Pokemon {
        val species = registry.require("pikachu")
        val ivs = IVs().apply {
            this[Stats.HP] = 31
            this[Stats.ATTACK] = 0
            this[Stats.DEFENCE] = 15
            this[Stats.SPECIAL_ATTACK] = 31
            this[Stats.SPECIAL_DEFENCE] = 10
            this[Stats.SPEED] = 20
            setHyperTrainedIV(Stats.ATTACK, 31)
        }
        val evs = EVs().apply {
            add(Stats.HP, 252)
            add(Stats.DEFENCE, 4)
            add(Stats.SPECIAL_ATTACK, 252)
            add(Stats.SPEED, 2)
        }
        val pokemon = Pokemon(
            uuid = UUID.randomUUID(),
            species = species,
            form = species.standardForm,
            level = 50,
            shiny = true,
            gender = Gender.FEMALE,
            nature = Natures.TIMID,
            mintedNature = Natures.MODEST,
            experience = species.experienceGroup.getExperience(50) + 123,
            ivs = ivs,
            evs = evs,
            friendship = 200,
            health = 0,
            status = "PARALYZED",
            nickname = "Sparky",
            heldItem = Identifier.cobblemon("light_ball"),
            caughtBall = Identifier.cobblemon("ultra_ball"),
            originalTrainer = "11111111-2222-3333-4444-555555555555",
            originalTrainerName = "Ash",
            isAlpha = true,
            scaleModifier = 1.25F,
            moves = mutableListOf(
                MoveSlot(Identifier.cobblemon("thunderbolt"), 10, 15),
                MoveSlot(Identifier.cobblemon("quick_attack"), 30, 30),
            ),
            maxLevel = 100,
        )
        pokemon.currentHealth = minOf(60, pokemon.maxHealth)
        pokemon.validate()
        return pokemon
    }

    @Test
    fun `all original species and their forms load`() {
        assertEquals(1025, registry.size, "Expected all 1025 original species files")
        assertNotNull(registry.get("pikachu"))

        registry.all().forEach { species ->
            assertEquals(
                Stats.PERMANENT,
                species.baseStats.keys,
                "${species.id} must have all permanent base stats",
            )
            assertTrue(
                species.baseStats.values.all { it > 0 },
                "${species.id} has a non-positive base stat: ${species.baseStats}",
            )
            assertEquals(
                species.baseStats,
                species.standardForm.baseStats,
                "${species.id} standard form must fall back to species base stats",
            )

            if (species.forms.isNotEmpty()) {
                assertSame(
                    species.standardForm,
                    species.forms.first(),
                    "${species.id} must place the standard form first",
                )
                val formNames = species.forms.map { it.name.lowercase() }
                assertEquals(
                    formNames.size,
                    formNames.toSet().size,
                    "${species.id} has duplicate form names: ${species.forms.map { it.name }}",
                )
            }
            species.forms.forEach { form ->
                assertEquals(
                    Stats.PERMANENT,
                    form.baseStats.keys,
                    "${species.id} form ${form.name} must have all permanent base stats",
                )
                assertTrue(
                    form.baseStats.values.all { it > 0 },
                    "${species.id} form ${form.name} has a non-positive base stat",
                )
                assertSame(species, form.species, "${species.id} form ${form.name} points at another species")
            }
            species.forms.forEach { form ->
                assertNotNull(species.getFormByName(form.name), "form ${form.name} must be found by name")
            }
        }
    }

    @Test
    fun `pikachu species data matches the original JSON`() {
        val pikachu = registry.require("pikachu")

        assertEquals(25, pikachu.nationalPokedexNumber)
        assertEquals(35, pikachu.baseStats[Stats.HP])
        assertEquals(55, pikachu.baseStats[Stats.ATTACK])
        assertEquals(40, pikachu.baseStats[Stats.DEFENCE])
        assertEquals(50, pikachu.baseStats[Stats.SPECIAL_ATTACK])
        assertEquals(50, pikachu.baseStats[Stats.SPECIAL_DEFENCE])
        assertEquals(90, pikachu.baseStats[Stats.SPEED])
        assertEquals(2, pikachu.evYield[Stats.SPEED])
        assertEquals(0, pikachu.evYield[Stats.DEFENCE])
        assertEquals(112, pikachu.baseExperienceYield)
        assertEquals(190, pikachu.catchRate)
        assertEquals(10, pikachu.eggCycles)
        assertEquals(50, pikachu.baseFriendship)
        assertEquals(0.5F, pikachu.baseScale)
        assertEquals(4F, pikachu.height)
        assertEquals(60F, pikachu.weight)
        assertEquals(0.5F, pikachu.maleRatio)
        assertTrue(pikachu.forms.any { it.name == "Gmax" })
        assertTrue(pikachu.forms.any { it.name == "Partner" })
    }

    @Test
    fun `pokemon payload round trip preserves every field`() {
        val pokemon = samplePokemon()
        val encoded = codec.encode(pokemon)
        val decoded = codec.decode(encoded)

        assertEquals(pokemon.uuid, decoded.uuid)
        assertEquals(pokemon.species.id, decoded.species.id)
        assertEquals(pokemon.form.name, decoded.form.name)
        assertEquals(pokemon.level, decoded.level)
        assertEquals(pokemon.experience, decoded.experience)
        assertEquals(pokemon.shiny, decoded.shiny)
        assertEquals(pokemon.gender, decoded.gender)
        assertEquals(pokemon.nature.identifier, decoded.nature.identifier)
        assertEquals(pokemon.mintedNature?.identifier, decoded.mintedNature?.identifier)
        assertEquals(pokemon.effectiveNature.identifier, decoded.effectiveNature.identifier)
        assertEquals(pokemon.friendship, decoded.friendship)
        assertEquals(pokemon.currentHealth, decoded.currentHealth)
        assertEquals(pokemon.status, decoded.status)
        assertEquals(pokemon.nickname, decoded.nickname)
        assertEquals(pokemon.heldItem, decoded.heldItem)
        assertEquals(pokemon.caughtBall, decoded.caughtBall)
        assertEquals(pokemon.originalTrainer, decoded.originalTrainer)
        assertEquals(pokemon.originalTrainerName, decoded.originalTrainerName)
        assertEquals(pokemon.isAlpha, decoded.isAlpha)
        assertEquals(pokemon.scaleModifier, decoded.scaleModifier)
        assertEquals(pokemon.maxLevel, decoded.maxLevel)
        assertEquals(pokemon.ivs.hyperTrainedIVs, decoded.ivs.hyperTrainedIVs)
        assertEquals(
            pokemon.moves.map { Triple(it.move, it.pp, it.maxPp) },
            decoded.moves.map { Triple(it.move, it.pp, it.maxPp) },
        )
        Stats.PERMANENT.forEach { stat ->
            assertEquals(pokemon.ivs.getOrDefault(stat), decoded.ivs.getOrDefault(stat), "IV $stat")
            assertEquals(pokemon.evs.getOrDefault(stat), decoded.evs.getOrDefault(stat), "EV $stat")
            assertEquals(pokemon.getStat(stat), decoded.getStat(stat), "stat $stat")
        }
        assertEquals(encoded, codec.encode(decoded), "encoding must be canonical")
    }

    @Test
    fun `pokemon payload persists fullness interaction cooldowns and droppable flag`() {
        val pokemon = samplePokemon()
        pokemon.currentFullness = pokemon.getMaxFullness()
        pokemon.interactionCooldowns["cobblemon:feed"] = 120
        pokemon.interactionCooldowns["minecraft:shear"] = 40
        pokemon.swapHeldItem(pokemon.heldItem, aiCanDrop = true)
        val encoded = codec.encode(pokemon)
        assertEquals(pokemon.currentFullness, encoded.get("fullness").asInt)
        assertTrue(encoded.get("canDropHeldItem").asBoolean)
        assertEquals(120, encoded.getAsJsonObject("interactionCooldowns").get("cobblemon:feed").asInt)

        val decoded = codec.decode(encoded)
        assertEquals(pokemon.currentFullness, decoded.currentFullness)
        assertEquals(120, decoded.interactionCooldowns["cobblemon:feed"])
        assertEquals(40, decoded.interactionCooldowns["minecraft:shear"])
        assertTrue(decoded.canDropHeldItem)
        assertEquals(encoded, codec.encode(decoded), "lifecycle fields must round trip canonically")

        assertThrows(IllegalArgumentException::class.java) {
            codec.decode(encoded.deepCopy().apply { addProperty("fullness", 101) })
        }
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode(
                encoded.deepCopy().apply {
                    getAsJsonObject("interactionCooldowns").addProperty("cobblemon:feed", -1)
                },
            )
        }
    }

    @Test
    fun `flag species features round trip without changing numeric features`() {
        val mareep = PokemonFactory.create(registry.require("mareep"), level = 20, random = Random(7))
        mareep.features["blocks_traveled"] = 128
        assertTrue(mareep.setFlagFeature("sheared", true))
        val encoded = codec.encode(mareep)
        val decoded = codec.decode(encoded)
        assertTrue(decoded.hasFlagFeature("sheared"))
        assertFalse(decoded.hasFlagFeature("has_nectar"))
        assertEquals(128, decoded.features["blocks_traveled"])
        assertEquals(mareep.activeAspects, decoded.activeAspects)
        assertTrue(encoded.getAsJsonObject("flags").get("sheared").asBoolean)
        assertEquals(encoded, codec.encode(decoded))
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode(
                encoded.deepCopy().apply {
                    getAsJsonObject("flags").addProperty("sheared", "yes")
                }
            )
        }
    }

    @Test
    fun `stored pokemon checks payload version and index columns`() {
        val pokemon = samplePokemon()
        val stored = StoredPokemon(
            uuid = pokemon.uuid,
            species = pokemon.species.id,
            form = pokemon.form.name,
            level = pokemon.level,
            payload = codec.encode(pokemon),
        )

        assertEquals(pokemon.uuid, codec.decode(stored).uuid)
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode(stored.copy(payloadVersion = 2))
        }
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode(stored.copy(level = stored.level + 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode(stored.copy(form = "Not A Form"))
        }
    }

    @Test
    fun `decode rejects malformed payloads instead of guessing`() {
        val encoded = codec.encode(samplePokemon())

        assertThrows(IllegalArgumentException::class.java) {
            codec.decode(encoded.deepCopy().apply { addProperty("species", "cobblemon:missingno") })
        }
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode(encoded.deepCopy().apply { remove("level") })
        }
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode(
                encoded.deepCopy().apply { getAsJsonObject("ivs").addProperty("hp", IVs.MAX_VALUE + 1) }
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode(
                encoded.deepCopy().apply { getAsJsonObject("evs").addProperty("hp", EVs.MAX_STAT_VALUE + 1) }
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode(encoded.deepCopy().apply { addProperty("gender", "UNKNOWN") })
        }
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode(encoded.deepCopy().apply { addProperty("nature", "cobblemon:not_a_nature") })
        }
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode(
                encoded.deepCopy().apply {
                    val moves = getAsJsonArray("moves")
                    moves.get(0).asJsonObject.addProperty("pp", 99)
                }
            )
        }
    }

    @Test
    fun `decode accepts payloads without optional fields`() {
        val species = registry.require("bulbasaur")
        val pokemon = PokemonFactory.create(species, level = 12)
        val encoded = codec.encode(pokemon)

        assertFalse(encoded.has("mintedNature"))
        assertFalse(encoded.has("status"))
        assertFalse(encoded.has("nickname"))
        assertFalse(encoded.has("heldItem"))
        assertFalse(encoded.has("originalTrainer"))
        assertFalse(encoded.has("originalTrainerName"))
        assertFalse(encoded.has("hyperTrainedIvs"))

        val decoded = codec.decode(encoded)

        assertNull(decoded.mintedNature)
        assertNull(decoded.status)
        assertNull(decoded.nickname)
        assertNull(decoded.heldItem)
        assertNull(decoded.originalTrainer)
        assertNull(decoded.originalTrainerName)
        assertTrue(decoded.ivs.hyperTrainedIVs.isEmpty())
        assertEquals(pokemon.level, decoded.level)
        assertEquals(pokemon.effectiveNature.identifier, decoded.effectiveNature.identifier)
        assertEquals(encoded, codec.encode(decoded))
    }

    @Test
    fun `decode restores legacy payloads without health at full health`() {
        val species = registry.require("bulbasaur")
        val pokemon = PokemonFactory.create(species, level = 12)
        val encoded = codec.encode(pokemon)

        val decoded = codec.decode(encoded.deepCopy().apply { remove("health") })

        assertEquals(decoded.maxHealth, decoded.currentHealth)
        assertFalse(decoded.isFainted)
    }

    @Test
    fun `decode rejects health above the maximum`() {
        val species = registry.require("bulbasaur")
        val pokemon = PokemonFactory.create(species, level = 12)
        val encoded = codec.encode(pokemon)

        assertThrows(IllegalArgumentException::class.java) {
            codec.decode(encoded.deepCopy().apply { addProperty("health", pokemon.maxHealth + 1) })
        }
    }

    @Test
    fun `decode accepts a species standard form by name`() {
        val species = registry.require("pikachu")
        val pokemon = PokemonFactory.create(species, level = 12)
        val encoded = codec.encode(pokemon)

        val decoded = codec.decode(encoded)

        assertEquals(species.standardForm.name, decoded.form.name)
        assertEquals(encoded, codec.encode(decoded))
    }

    @Test
    fun `player stores encode and decode`() {
        val owner = UUID.randomUUID()
        val partyOne = PokemonFactory.create(registry.require("pikachu"), level = 10)
        val partyTwo = PokemonFactory.create(registry.require("bulbasaur"), level = 20)
        val pcOne = PokemonFactory.create(registry.require("eevee"), level = 5)
        var stores = PlayerStores.fresh(owner)
        stores = stores.withStore(stores.party.withSlot(0, partyOne).withSlot(4, partyTwo))
        stores = stores.withStore(stores.pc.withSlot(29, pcOne))

        val stored = codec.encodePlayerStores(stores)
        assertNotNull(stored.party.slots[0])
        assertNotNull(stored.party.slots[4])
        assertEquals(StoreType.PC, stored.pc.type)
        assertNotNull(stored.pc.slots[29])

        val decoded = codec.decodePlayerStores(stored)

        assertEquals(owner, decoded.owner)
        assertEquals(stores.party.slots.keys, decoded.party.slots.keys)
        assertEquals(stores.pc.slots.keys, decoded.pc.slots.keys)
        assertEquals(partyOne.uuid, decoded.party.get(0)?.uuid)
        assertEquals(partyTwo.uuid, decoded.party.get(4)?.uuid)
        assertEquals(pcOne.uuid, decoded.pc.get(29)?.uuid)
        assertEquals(partyOne.getStat(Stats.ATTACK), decoded.party.get(0)?.getStat(Stats.ATTACK))
        assertEquals(stored, codec.encodePlayerStores(decoded))
    }
}
