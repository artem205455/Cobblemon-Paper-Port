package com.cobblemon.paper.engine.cooking

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.items.GameItems
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

class CookingTest {
    companion object {
        private lateinit var registry: CookingRegistry

        @JvmStatic
        @BeforeAll
        fun load() {
            registry = CookingRegistry.loadFromClasspath(GameItems.berries.all())
        }
    }

    @Test
    fun `original seasonings and campfire recipes load`() {
        assertTrue(registry.parseErrors.isEmpty(), "Unexpected cooking parse errors: ${registry.parseErrors.take(5)}")
        assertEquals(116, registry.recipes.size)
        assertTrue(registry.seasonings.size >= 150, "Expected seasonings and berries, found ${registry.seasonings.size}")

        val egg = registry.seasoningFor("minecraft:egg")
        assertNotNull(egg)
        assertEquals(FoodData(2, 1.2f), egg!!.food)
        assertEquals("white", egg.colour)
        assertEquals(egg, registry.seasoningFor("egg"), "Seasoning lookup must accept ids without a namespace")

        val cheri = registry.seasoningFor("cobblemon:cheri_berry")
        assertNotNull(cheri, "Original berries must be sideloaded as seasonings")
        assertEquals(10, cheri!!.flavours[Flavour.SPICY])
        assertNotNull(cheri.food, "Berries carry an empty FoodData like the original Seasonings")
        assertEquals(cheri, registry.seasoningFor("cheri_berry"), "Berry seasoning lookup must accept plain ids")

        val candy = registry.recipe("mighty_candy_l")
        assertNotNull(candy)
        assertTrue(candy!!.shaped)
        assertEquals(Identifier("cobblemon", "mighty_candy"), candy.result)

        val potion = registry.recipe("potion_in_campfire_pot")
        assertNotNull(potion)
        assertTrue(!potion!!.shaped)
        assertEquals(2, potion.ingredients.size)
        val grid = listOf("cobblemon:medicinal_brew", "cobblemon:oran_berry")
        assertEquals("potion_in_campfire_pot", registry.recipeForShapeless(grid)?.id)
        assertNull(registry.recipeForShapeless(listOf("cobblemon:medicinal_brew", "minecraft:egg")))
    }

    @Test
    fun `shaped and shapeless recipes match the grid`() {
        val grid = listOf(
            "cobblemon:kelpsy_berry", "minecraft:honeycomb", "cobblemon:kelpsy_berry",
            "minecraft:honeycomb", "cobblemon:exp_candy_l", "minecraft:honeycomb",
            "cobblemon:kelpsy_berry", "minecraft:honeycomb", "cobblemon:kelpsy_berry",
        )
        assertEquals("mighty_candy_l", registry.recipeFor(grid)?.id)
        val wrong = grid.toMutableList().also { it[4] = "minecraft:dirt" }
        assertNull(registry.recipeFor(wrong))

        val synthetic = CookingRecipe(
            id = "test-2x2",
            shaped = true,
            pattern = listOf("AB", "CD"),
            key = mapOf(
                'A' to IngredientSpec.Item(com.cobblemon.paper.engine.core.Identifier.cobblemon("pikachu")),
                'B' to IngredientSpec.Tag("#cobblemon:berries"),
                'C' to IngredientSpec.Item(com.cobblemon.paper.engine.core.Identifier("minecraft", "egg")),
                'D' to IngredientSpec.Item(com.cobblemon.paper.engine.core.Identifier.cobblemon("pikachu")),
            ),
            result = com.cobblemon.paper.engine.core.Identifier.cobblemon("poke_snack"),
            processors = listOf("flavour"),
        )
        val shifted = listOf(
            null, null, null,
            null, "cobblemon:pikachu", "cobblemon:cheri_berry",
            null, "minecraft:egg", "cobblemon:pikachu",
        )
        assertTrue(synthetic.matchesGrid(shifted))
        val outside = listOf(
            "minecraft:egg", "minecraft:egg", null,
            "minecraft:egg", "cobblemon:pikachu", "cobblemon:cheri_berry",
            null, "minecraft:egg", "cobblemon:pikachu",
        )
        assertTrue(!synthetic.matchesGrid(outside), "Cells outside the pattern must be empty")
    }

    @Test
    fun `seasoning processors produce cooked results`() {
        val aprijuice = registry.recipe("red_aprijuice")!!
        assertEquals(listOf("ride_boosts"), aprijuice.processors)
        val cooked = registry.cook(aprijuice, listOf("cobblemon:cheri_berry", "cobblemon:cheri_berry"))
        // 20 SPICY reaches the 15 threshold for 1 ACCELERATION point; RED apricorn adds
        // 2 ACCELERATION and takes 1 STAMINA.
        assertEquals(mapOf("ACCELERATION" to 3, "STAMINA" to -1), cooked.rideBoosts)
        assertEquals("LOW", registry.quality(cooked))
        assertEquals(cooked, CookedResult.fromJson(cooked.toJson()), "Cooked result JSON round trip")

        val foodRecipe = CookingRecipe(
            id = "test-food", shaped = false,
            ingredients = listOf(
                IngredientSpec.Item(com.cobblemon.paper.engine.core.Identifier("minecraft", "egg")),
                IngredientSpec.Item(com.cobblemon.paper.engine.core.Identifier("minecraft", "egg")),
            ),
            result = com.cobblemon.paper.engine.core.Identifier.cobblemon("poke_snack"),
            processors = listOf("food", "mob_effects", "food_colour", "ingredient"),
        )
        val eggCooked = registry.cook(foodRecipe, listOf("minecraft:egg", "minecraft:egg"))
        assertEquals(FoodData(4, 1.92f), eggCooked.food)
        assertEquals(listOf("white", "white"), eggCooked.colours)
        assertEquals(2, eggCooked.ingredients.size)

        val effectRecipe = foodRecipe.copy(processors = listOf("mob_effects"))
        val healing = registry.cook(effectRecipe, listOf("minecraft:dandelion", "minecraft:dandelion"))
        assertEquals(1, healing.mobEffects.size)
        assertEquals("minecraft:saturation", healing.mobEffects.single().effect.toString())
        assertEquals(13, healing.mobEffects.single().duration)

        val flavourRecipe = foodRecipe.copy(processors = listOf("flavour"))
        val flavoured = registry.cook(flavourRecipe, listOf("cobblemon:cheri_berry", "minecraft:egg"))
        assertEquals(mapOf(Flavour.SPICY to 10), flavoured.flavours)
    }
}
