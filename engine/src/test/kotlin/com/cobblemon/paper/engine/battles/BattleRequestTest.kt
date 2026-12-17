package com.cobblemon.paper.engine.battles

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.pokemon.MoveSlot
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.stats.Natures
import com.cobblemon.paper.engine.stats.Stats
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.random.Random

class BattleRequestTest {
    companion object {
        private lateinit var species: SpeciesRegistry

        @JvmStatic
        @BeforeAll
        fun loadSpecies() {
            species = SpeciesRegistry.loadFromClasspath()
        }
    }

    private fun json(text: String) = JsonParser.parseString(text).asJsonObject

    @Test
    fun `request json parses active moves and side state`() {
        val request = BattleRequest.parse(
            json(
                """
                {"active":[{"moves":[
                    {"move":"Thunderbolt","id":"thunderbolt","pp":15,"maxpp":15,"disabled":false,"target":"normal"},
                    {"move":"Quick Attack","id":"quickattack","pp":0,"maxpp":30,"disabled":true,"target":"normal"}
                ],"trapped":false}],
                "side":{"name":"Ash","id":"p1","pokemon":[
                    {"ident":"p1a: Pikachu","details":"Pikachu, L50","condition":"120/120","active":true,
                     "item":"Light Ball","ability":"static","teraType":"Electric"},
                    {"ident":"p1: Bulbasaur","details":"Bulbasaur, L5","condition":"0 fnt","active":false,"reviving":false}
                ]},
                "rqid":7}
                """.trimIndent()
            )
        )
        assertTrue(request.needsChoice)
        assertEquals(1, request.slotsNeedingChoice)
        assertEquals(1, request.active!!.size)
        val moves = request.active!!.first().moves
        assertEquals("thunderbolt", moves[0].id)
        assertEquals(15, moves[0].pp)
        assertTrue(moves[0].canUse())
        assertFalse(moves[1].canUse())
        assertEquals("Ash", request.side!!.name)
        assertEquals(2, request.side!!.pokemon.size)
        val pikachu = request.side!!.pokemon[0]
        assertEquals("p1a: Pikachu", pikachu.ident)
        assertEquals(120, pikachu.condition.hp)
        assertNull(pikachu.condition.statusCode())
        assertEquals(120, pikachu.condition.maxHp)
        assertEquals("static", pikachu.ability)
        val bulbasaur = request.side!!.pokemon[1]
        assertTrue(bulbasaur.condition.fainted)
        assertEquals(0, bulbasaur.condition.hp)
        assertEquals(7L, request.rqid)

        val forced = BattleRequest.parse(json("""{"forceSwitch":[true],"side":{"pokemon":[]}}"""))
        assertTrue(forced.needsChoice)
        assertTrue(forced.forceSwitch.single())
        val waiting = BattleRequest.parse(json("""{"wait":true,"active":[{"moves":[]}]}"""))
        assertFalse(waiting.needsChoice)
    }

    @Test
    fun `condition strings parse health status and faints`() {
        val burned = BattleCondition.parse("50/100 brn")
        assertEquals(50, burned.hp)
        assertEquals(100, burned.maxHp)
        assertEquals("brn", burned.statusCode())
        assertFalse(burned.fainted)
        val fainted = BattleCondition.parse("0 fnt")
        assertTrue(fainted.fainted)
        assertEquals(0, fainted.hp)
        assertNull(fainted.statusCode())
        val healthy = BattleCondition.parse("42/42")
        assertEquals(42, healthy.hp)
        assertEquals(42, healthy.maxHp)
        assertNull(healthy.status)
        assertNull(healthy.statusCode())
    }

    @Test
    fun `packed team matches the cobblemon showdown format`() {
        val pikachu = species.require("pikachu")
        val pokemon = PokemonFactory.create(pikachu, level = 50, random = Random(1))
        pokemon.gender = Gender.FEMALE
        pokemon.nature = Natures.TIMID
        pokemon.shiny = true
        pokemon.status = "PARALYZED"
        pokemon.heldItem = Identifier.cobblemon("light_ball")
        pokemon.setAbility("static")
        pokemon.teraType = Identifier.cobblemon("electric")
        pokemon.moves.add(MoveSlot(Identifier.cobblemon("thunderbolt"), 10, 15))
        pokemon.moves.add(MoveSlot(Identifier.cobblemon("quick_attack"), 30, 30))
        for (stat in Stats.PERMANENT) {
            pokemon.ivs[stat] = 31
        }
        pokemon.evs[Stats.SPEED] = 252
        pokemon.evs[Stats.SPECIAL_ATTACK] = 252

        val packed = BattleTeamPacker.packPokemon(pokemon)
        val fields = packed.split("|")
        assertEquals(17, fields.size, "Packed team entry must have 17 fields: $packed")
        assertEquals("pikachu", fields[0])
        assertEquals("", fields[1])
        assertEquals(pokemon.uuid.toString(), fields[2])
        assertEquals(pokemon.currentHealth.toString(), fields[3])
        assertEquals("par", fields[4])
        assertEquals("-1", fields[5])
        assertEquals("lightball", fields[6])
        assertEquals("static", fields[7])
        assertEquals("thunderbolt,quickattack", fields[8])
        assertEquals("10/15,30/30", fields[9])
        assertEquals("timid", fields[10])
        assertEquals("0,0,0,252,0,252", fields[11])
        assertEquals("F", fields[12])
        assertEquals("31,31,31,31,31,31", fields[13])
        assertEquals("S", fields[14])
        assertEquals("50", fields[15])
        val misc = fields[16].split(",")
        assertEquals(6, misc.size, "Misc section must have 6 fields: ${fields[16]}")
        assertEquals(pokemon.friendship.toString(), misc[0])
        assertEquals("pokeball", misc[1])
        assertEquals("", misc[2])
        assertEquals("", misc[3])
        assertEquals("", misc[4])
        assertEquals("electric", misc[5])

        assertEquals(packed, BattleTeamPacker.pack(listOf(BattlePokemon(pokemon))))
        assertEquals("par", ShowdownNaming.statusCode("PARALYZED"))
        assertEquals("pikachualola", ShowdownNaming.showdownId(pikachu, pikachu.getFormOrThrow("Alola-Bias")))
        assertNotNull(ShowdownNaming.showdownId(pikachu, pikachu.standardForm))
    }
}
