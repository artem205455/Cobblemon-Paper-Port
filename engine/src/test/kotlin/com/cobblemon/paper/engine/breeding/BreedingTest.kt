package com.cobblemon.paper.engine.breeding

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.pokemon.FormData
import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.pokemon.MoveSlot
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.stats.IVs
import com.cobblemon.paper.engine.stats.Nature
import com.cobblemon.paper.engine.stats.Natures
import com.cobblemon.paper.engine.stats.Stats
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.random.Random

class BreedingTest {
    companion object {
        private lateinit var registry: SpeciesRegistry

        @JvmStatic
        @BeforeAll
        fun loadSpecies() {
            registry = SpeciesRegistry.loadFromClasspath()
        }
    }

    private fun parent(
        species: String,
        gender: Gender,
        nature: Nature = Natures.HARDY,
        ivs: IVs = IVs(),
        ability: String? = null,
        heldItem: String? = null,
        moves: List<String> = emptyList(),
        form: FormData? = null,
    ): Pokemon {
        val speciesData = registry.require(species)
        val pokemon = Pokemon(
            species = speciesData,
            form = form ?: speciesData.standardForm,
            level = 50,
            gender = gender,
            nature = nature,
            ivs = ivs,
            ability = ability?.let { Identifier.cobblemon(it) },
            heldItem = heldItem?.let { Identifier.cobblemon(it) },
            moves = moves.mapTo(mutableListOf()) { MoveSlot(Identifier.cobblemon(it), 10, 10) },
        )
        pokemon.heal()
        return pokemon
    }

    private fun ivs(vararg values: Int): IVs {
        val ivs = IVs()
        ivs.doWithoutEmitting {
            Stats.entries.filter { it in Stats.PERMANENT }.forEachIndexed { index, stat ->
                ivs[stat] = values[index]
            }
        }
        return ivs
    }

    @Test
    fun `ditto breeds with non-undiscovered pokemon and produces the baby species`() {
        val ditto = parent("ditto", Gender.GENDERLESS)
        val pikachu = parent("pikachu", Gender.MALE)
        val egg = Breeding.createEgg(ditto, pikachu, Random(1), { id -> registry.get(id) })
        assertTrue(egg != null, "Ditto must breed with a non-undiscovered Pokémon")
        assertEquals("pichu", egg!!.pokemon.species.id.path)
        assertEquals(1, egg.pokemon.level)
        assertEquals(registry.require("pichu").eggCycles * Breeding.STEPS_PER_EGG_CYCLE, egg.steps)
        assertEquals(egg.pokemon.maxHealth, egg.pokemon.currentHealth)
        assertTrue(!Breeding.isCompatible(ditto, parent("ditto", Gender.GENDERLESS)), "Two Ditto cannot breed")
        assertNull(
            Breeding.createEgg(ditto, parent("pichu", Gender.FEMALE), Random(1), { id -> registry.get(id) }),
            "Undiscovered baby Pokémon cannot breed even with Ditto",
        )
    }

    @Test
    fun `mother determines the baby species through the pre-evolution chain`() {
        val pikachuMother = parent("pikachu", Gender.FEMALE)
        val eeveeFather = parent("eevee", Gender.MALE)
        val fromPikachu = Breeding.createEgg(pikachuMother, eeveeFather, Random(2), { id -> registry.get(id) })
        assertTrue(fromPikachu != null, "Pikachu and Eevee share the field egg group")
        assertEquals("pichu", fromPikachu!!.pokemon.species.id.path)

        val eeveeMother = parent("eevee", Gender.FEMALE)
        val pikachuFather = parent("pikachu", Gender.MALE)
        val fromEevee = Breeding.createEgg(eeveeMother, pikachuFather, Random(2), { id -> registry.get(id) })
        assertTrue(fromEevee != null, "Eevee and Pikachu share the field egg group")
        assertEquals("eevee", fromEevee!!.pokemon.species.id.path)

        val raichuMother = parent("raichu", Gender.FEMALE)
        val fromRaichu = Breeding.createEgg(raichuMother, pikachuFather, Random(2), { id -> registry.get(id) })
        assertTrue(fromRaichu != null, "Raichu and Pikachu share the field and fairy egg groups")
        assertEquals("pichu", fromRaichu!!.pokemon.species.id.path)
    }

    @Test
    fun `incompatible pairs are rejected`() {
        val malePikachu = parent("pikachu", Gender.MALE)
        val femalePikachu = parent("pikachu", Gender.FEMALE)
        val femaleMagikarp = parent("magikarp", Gender.FEMALE)
        val magnemite = parent("magnemite", Gender.GENDERLESS)
        val ditto = parent("ditto", Gender.GENDERLESS)

        assertTrue(Breeding.check(femalePikachu, femalePikachu) is BreedingResult.Incompatible)
        assertTrue(Breeding.check(femalePikachu, malePikachu) is BreedingResult.Compatible)
        assertTrue(
            Breeding.check(malePikachu, femaleMagikarp) is BreedingResult.Incompatible,
            "Pikachu and Magikarp have no shared egg group",
        )
        assertTrue(
            Breeding.check(magnemite, malePikachu) is BreedingResult.Incompatible,
            "Genderless non-Ditto Pokémon need Ditto",
        )
        assertTrue(Breeding.check(magnemite, ditto) is BreedingResult.Compatible)
        assertTrue(Breeding.check(femalePikachu, ditto) is BreedingResult.Compatible)
        assertNull(Breeding.createEgg(femalePikachu, femalePikachu, Random(1), { id -> registry.get(id) }))
        assertNull(Breeding.createEgg(malePikachu, femaleMagikarp, Random(1), { id -> registry.get(id) }))
        val reason = (Breeding.check(femalePikachu, femalePikachu) as BreedingResult.Incompatible).reason
        assertTrue(reason.isNotBlank())
    }

    @Test
    fun `everstone passes nature and destiny knot inherits five IVs`() {
        val carrier = parent(
            "pikachu",
            Gender.FEMALE,
            nature = Natures.TIMID,
            ivs = ivs(31, 0, 31, 0, 31, 0),
            heldItem = "everstone",
        )
        val partner = parent(
            "eevee",
            Gender.MALE,
            nature = Natures.JOLLY,
            ivs = ivs(0, 31, 0, 31, 0, 31),
            heldItem = "destiny_knot",
        )
        val egg = Breeding.createEgg(carrier, partner, Random(3), { id -> registry.get(id) })
        assertTrue(egg != null)
        assertEquals(Natures.TIMID, egg!!.pokemon.nature, "Everstone holder's nature must pass down")
        val childIvs = egg.pokemon.ivs.asMap()
        assertEquals(Stats.PERMANENT, childIvs.keys)
        assertTrue(childIvs.values.all { it in 0..IVs.MAX_VALUE })
        val inheritedLike = childIvs.values.count { it == 0 || it == 31 }
        assertTrue(inheritedLike >= 5, "Destiny Knot must inherit five IVs, got $childIvs")

        val powerCarrier = parent(
            "pikachu",
            Gender.FEMALE,
            ivs = ivs(31, 0, 31, 0, 31, 0),
            heldItem = "power_weight",
        )
        val plainPartner = parent(
            "eevee",
            Gender.MALE,
            ivs = ivs(0, 31, 0, 31, 0, 31),
        )
        val powerEgg = Breeding.createEgg(powerCarrier, plainPartner, Random(4), { id -> registry.get(id) })
        assertTrue(powerEgg != null)
        assertEquals(31, powerEgg!!.pokemon.ivs[Stats.HP] ?: -1, "Power Weight must pass down HP")
        val powerInheritedLike = powerEgg.pokemon.ivs.asMap().values.count { it == 0 || it == 31 }
        assertTrue(powerInheritedLike >= 3, "Three IVs are inherited without Destiny Knot")
    }

    @Test
    fun `egg moves and hidden ability are inherited`() {
        val mother = parent(
            "eevee",
            Gender.FEMALE,
            ability = "anticipation",
            moves = listOf("wish", "curse", "tackle"),
        )
        val father = parent("pikachu", Gender.MALE, ability = "static", moves = listOf("tackle"))
        val egg = Breeding.createEgg(mother, father, Random(7), { id -> registry.get(id) })
        assertTrue(egg != null)
        val moves = egg!!.pokemon.moves.map { it.move.path }
        assertEquals(listOf("wish", "curse", "tackle", "tailwhip"), moves)
        assertTrue(moves.size <= Pokemon.MAX_MOVE_SLOTS)

        val abilities = (0..40).mapNotNull { seed ->
            Breeding.createEgg(mother, father, Random(seed), { id -> registry.get(id) })?.pokemon?.abilityShowdownId
        }
        assertTrue("anticipation" in abilities, "Hidden ability must be reachable from the mother")
        assertTrue(
            abilities.any { it == "runaway" || it == "adaptability" },
            "Standard abilities remain possible when the hidden ability roll fails",
        )
        assertTrue(abilities.all { it in setOf("anticipation", "runaway", "adaptability") })
    }
}
