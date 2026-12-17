package com.cobblemon.paper.engine.items

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.fishing.Fishing
import com.cobblemon.paper.engine.pokemon.MoveSlot
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.spawning.SpawnContext
import com.cobblemon.paper.engine.spawning.SpawnRegistry
import com.cobblemon.paper.engine.spawning.SpawnSelector
import com.cobblemon.paper.engine.stats.Natures
import com.cobblemon.paper.engine.stats.Stats
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.random.Random

class GameItemsTest {
    companion object {
        private lateinit var registry: SpeciesRegistry

        @JvmStatic
        @BeforeAll
        fun loadSpecies() {
            registry = SpeciesRegistry.loadFromClasspath()
        }
    }

    private fun pokemon(species: String, level: Int = 20): Pokemon =
        PokemonFactory.create(registry.require(species), level = level, random = Random(1))

    private fun slot(move: String, pp: Int, maxPp: Int): MoveSlot =
        MoveSlot(Identifier.cobblemon(move), pp, maxPp)

    @Test
    fun `original tms berries and fossils load`() {
        assertEquals(334, GameItems.tms.size)
        assertEquals(70, GameItems.berries.size)
        assertEquals(15, GameItems.fossils.size)

        val thunderbolt = GameItems.tms.forMove("thunderbolt")
        assertNotNull(thunderbolt, "thunderbolt TM must load")
        assertEquals("thunderbolt", thunderbolt!!.movePath)
        assertEquals("electric", thunderbolt.type.path)
        assertFalse(thunderbolt.passivelyObtained)
        assertEquals(2, thunderbolt.recipe.size)
        assertEquals(Identifier.cobblemon("electric_gem"), thunderbolt.recipe[0].item)
        assertEquals(9, thunderbolt.recipe[0].count)
        assertEquals(Identifier.cobblemon("magnet"), thunderbolt.recipe[1].item)
        assertEquals(1, thunderbolt.recipe[1].count)
        assertTrue(GameItems.tms.forMove("dreameater")!!.passivelyObtained)
        assertTrue(GameItems.tms.isRecipeIngredient("electric_gem"), "TM recipe ingredients must resolve plain ids")
        assertTrue(
            GameItems.tms.isRecipeIngredient("cobblemon:magnet"),
            "TM recipe ingredients must resolve namespaced ids",
        )
        assertFalse(GameItems.tms.isRecipeIngredient("chest"), "Non-recipe items are not TM ingredients")
        assertTrue(GameItems.isKnownItem("electric_gem"), "TM crafting ingredients are known game items")
        assertTrue(GameItems.isKnownItem("medicinal_brew"), "Cooking ingredients are known game items")

        val cheri = GameItems.berries.get("cheri")
        assertNotNull(cheri, "cheri berry must load")
        assertEquals(10, cheri!!.flavour("SPICY"))
        assertEquals(0, cheri.flavour("DRY"))

        val omanyte = GameItems.fossils.get("omanyte")
        assertNotNull(omanyte, "omanyte fossil must load")
        assertEquals("omanyte", omanyte!!.result.path)
        assertTrue(GameItems.fossils.forItem("helix_fossil").any { it.id.path == "omanyte" })
        assertTrue(GameItems.tms.all().isNotEmpty())
        assertTrue(GameItems.berries.all().isNotEmpty())
        assertTrue(GameItems.fossils.all().isNotEmpty())
    }

    @Test
    fun `tms teach learnable moves once and bench when full`() {
        val pikachu = pokemon("pikachu")
        val first = GameItems.useTechnicalMachine(pikachu, "thunderbolt")
        assertTrue(first.applied)
        assertTrue(first.consumed)
        assertEquals("thunderbolt", first.learnedMove?.path)
        assertTrue(pikachu.moves.any { it.move.path == "thunderbolt" })
        assertTrue(pikachu.moves.all { it.maxPp > 0 })

        val again = GameItems.useTechnicalMachine(pikachu, "thunderbolt")
        assertFalse(again.applied)
        assertFalse(again.consumed)

        val magikarp = pokemon("magikarp")
        val cannotLearn = GameItems.useTechnicalMachine(magikarp, "thunderbolt")
        assertFalse(cannotLearn.applied)
        assertTrue(magikarp.moves.isEmpty())

        val full = pokemon("pikachu")
        full.moves.add(slot("tackle", 35, 35))
        full.moves.add(slot("growl", 40, 40))
        full.moves.add(slot("thundershock", 30, 30))
        full.moves.add(slot("quickattack", 30, 30))
        val benched = GameItems.useTechnicalMachine(full, "thunderbolt")
        assertTrue(benched.applied)
        assertEquals(4, full.moves.size)
        assertTrue(full.benchedMoves.contains(Identifier.cobblemon("thunderbolt")))
    }

    @Test
    fun `berries cure statuses heal and restore pp`() {
        val pikachu = pokemon("pikachu")
        pikachu.status = "par"
        val cured = GameItems.useBerry(pikachu, "cheri")
        assertTrue(cured.applied)
        assertNull(pikachu.status)

        pikachu.status = "brn"
        val wrongBerry = GameItems.useBerry(pikachu, "cheri")
        assertFalse(wrongBerry.applied)
        assertEquals("brn", pikachu.status)
        val lum = GameItems.useBerry(pikachu, "lum")
        assertTrue(lum.applied)
        assertNull(pikachu.status)

        pikachu.currentHealth = 5
        val oran = GameItems.useBerry(pikachu, "oran")
        assertTrue(oran.applied)
        assertEquals(15, pikachu.currentHealth)

        pikachu.currentHealth = 1
        val sitrusHeal = floor(pikachu.maxHealth * 0.33).toInt()
        val sitrus = GameItems.useBerry(pikachu, "sitrus")
        assertTrue(sitrus.applied)
        assertEquals(1 + sitrusHeal, pikachu.currentHealth)

        val leppaTarget = pokemon("pikachu")
        leppaTarget.moves.add(slot("thunderbolt", 2, 12))
        val leppa = GameItems.useBerry(leppaTarget, "leppa")
        assertTrue(leppa.applied)
        assertEquals(12, leppaTarget.moves.first().pp)
        val noDepleted = GameItems.useBerry(leppaTarget, "leppa")
        assertFalse(noDepleted.applied)

        val pomegTarget = pokemon("pikachu")
        pomegTarget.evs[Stats.HP] = 100
        pomegTarget.friendship = 50
        val pomeg = GameItems.useBerry(pomegTarget, "pomeg")
        assertTrue(pomeg.applied)
        assertEquals(90, pomegTarget.evs[Stats.HP])
        assertEquals(60, pomegTarget.friendship)
    }

    @Test
    fun `medicines mints vitamins feathers and candies apply`() {
        val pikachu = pokemon("pikachu", 20)
        pikachu.currentHealth = 5
        val potion = GameItems.useItem("potion", pikachu)
        assertTrue(potion.applied)
        assertTrue(potion.consumed)
        assertEquals(Identifier.cobblemon("glass_bottle"), potion.replacement)
        assertEquals(25, pikachu.currentHealth)

        pikachu.currentHealth = 0
        val revive = GameItems.useItem("revive", pikachu)
        assertTrue(revive.applied)
        assertEquals(ceil(pikachu.maxHealth / 2F).toInt(), pikachu.currentHealth)

        pikachu.currentHealth = 0
        val maxRevive = GameItems.useItem("max_revive", pikachu)
        assertTrue(maxRevive.applied)
        assertEquals(pikachu.maxHealth, pikachu.currentHealth)

        pikachu.status = "tox"
        val antidote = GameItems.useItem("antidote", pikachu)
        assertTrue(antidote.applied)
        assertNull(pikachu.status)
        assertEquals(Identifier.cobblemon("glass_bottle"), antidote.replacement)

        pikachu.nature = Natures.HARDY
        assertEquals(Natures.HARDY, pikachu.effectiveNature)
        val mint = GameItems.useItem("adamant_mint", pikachu)
        assertTrue(mint.applied)
        assertEquals(Natures.ADAMANT, pikachu.effectiveNature)
        assertEquals(Natures.ADAMANT.identifier, mint.mintedNature)
        assertFalse(GameItems.useItem("adamant_mint", pikachu).applied)

        val protein = GameItems.useItem("protein", pikachu)
        assertTrue(protein.applied)
        assertEquals(10, pikachu.evs[Stats.ATTACK])
        assertEquals(Identifier.cobblemon("glass_bottle"), protein.replacement)

        val feather = GameItems.useItem("health_feather", pikachu)
        assertTrue(feather.applied)
        assertEquals(1, pikachu.evs[Stats.HP])
        assertNull(feather.replacement)

        val levelBefore = pikachu.level
        val rareCandy = GameItems.useItem("rare_candy", pikachu)
        assertTrue(rareCandy.applied)
        assertEquals(levelBefore + 1, pikachu.level)
    }

    @Test
    fun `fossils revive only matching combinations`() {
        val omanyte = GameItems.reviveFossil(listOf("helix_fossil"), registry, Random(3))
        assertNotNull(omanyte, "Helix Fossil must revive Omanyte")
        assertEquals("omanyte", omanyte!!.fossil.id.path)
        assertEquals("omanyte", omanyte.pokemon.species.id.path)
        assertEquals(1, omanyte.pokemon.level)

        val dracovish = GameItems.reviveFossil(
            listOf("fossilized_fish", "fossilized_drake"),
            registry,
            Random(3),
        )
        assertNotNull(dracovish, "Fossilized Fish and Drake must revive Dracovish")
        assertEquals("dracovish", dracovish!!.pokemon.species.id.path)

        assertNull(GameItems.reviveFossil(listOf("helix_fossil", "dome_fossil"), registry, Random(3)))
        assertNull(GameItems.reviveFossil(listOf("unknown_fossil"), registry, Random(3)))
        assertNull(GameItems.reviveFossil(emptyList(), registry, Random(3)))
    }

    @Test
    fun `unknown items and berries are rejected`() {
        val pikachu = pokemon("pikachu")
        assertNull(GameItems.tms.get("not_a_move"))
        assertNull(GameItems.berries.get("not_a_berry"))
        assertFalse(GameItems.useItem("unknown_item", pikachu).applied)
        assertFalse(GameItems.useBerry(pikachu, "unknown_berry").applied)
        assertFalse(GameItems.useTechnicalMachine(pikachu, "not_a_move").applied)
        val apple = GameItems.useItem("potion", pokemon("pikachu", 20).apply { currentHealth = maxHealth })
        assertFalse(apple.applied)
    }

    @Test
    fun `poke rods load and fishing selects only fishing spawns`() {
        assertEquals(48, GameItems.pokeRods.size)
        val rod = GameItems.pokeRods.get("poke_rod")
        assertNotNull(rod, "poke_rod must load")
        assertEquals("cobblemon:poke_ball", rod!!.pokeBallId.toString())
        assertEquals("#282828", rod.lineColor)
        val ancientRod = GameItems.pokeRods.get("ancient_poke_rod")
        assertNotNull(ancientRod)
        assertEquals("cobblemon:ancient_poke_ball", ancientRod!!.pokeBallId.toString())
        assertTrue(GameItems.isKnownItem("poke_rod"))

        val spawns = SpawnRegistry.loadFromClasspath()
        val base = SpawnContext(
            positionType = "fishing",
            biomeMatches = { it == "#cobblemon:is_coast" },
            baseBlockMatches = { false },
            nearbyBlockMatches = { false },
            skyLight = 15,
            blockLight = 0,
            y = 62,
            timeOfDay = 6000,
            isRaining = false,
            isThundering = false,
            isFishing = true,
            canSeeSky = true,
            lureLevel = 1,
        )
        val fishingContext = Fishing.context(base, 1)
        assertEquals("fishing", fishingContext.positionType)
        assertTrue(fishingContext.isFishing)
        assertEquals(1, fishingContext.lureLevel)

        val eligible = SpawnSelector.eligible(spawns, fishingContext)
        assertTrue(eligible.any { it.entry.id == "krabby-3" })
        assertTrue(eligible.all { it.entry.positionType == "fishing" })
        val pick = Fishing.choose(spawns, base, 1, Random(5))
        assertNotNull(pick, "Fishing on a coast with lure level 1 must pick a spawn")
        assertEquals("fishing", pick!!.entry.positionType)
        assertTrue(pick.level in pick.entry.minLevel..pick.entry.maxLevel)
    }
}
