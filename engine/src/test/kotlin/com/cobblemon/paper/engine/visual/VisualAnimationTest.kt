package com.cobblemon.paper.engine.visual

import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VisualAnimationTest {
    private fun resource(path: String): String? =
        VisualAnimationTest::class.java.classLoader.getResourceAsStream(path)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }

    private val animationRoot = "data/cobblemon/animation-assets/"

    @Test
    fun `molang evaluates arithmetic math functions and boolean conditions`() {
        assertEquals(7.0, Molang.eval("1+2*3"))
        assertEquals(1.0, Molang.eval("math.sin(90)"), 1e-9)
        assertEquals(0.0, Molang.eval("math.cos(90)"), 1e-9)
        assertEquals(2.0, Molang.eval("math.clamp(5, 0, 2)"))
        assertEquals(3.0, Molang.eval("q.anim_time*2+1", mapOf("q.anim_time" to 1.0)))
        assertEquals(1.0, Molang.eval("!q.in_air && q.is_sprinting", mapOf(
            "q.in_air" to 0.0,
            "q.is_sprinting" to 1.0,
        )))
        assertEquals(10.0, Molang.eval("q.is_sprinting ? 10 : 0", mapOf("q.is_sprinting" to 1.0)))
        assertTrue(Molang.boolean("q.anim_time > 0.5", mapOf("q.anim_time" to 1.0)))
        assertFalse(Molang.boolean("q.in_air && !q.is_on_ground", mapOf(
            "q.in_air" to 0.0,
            "q.is_on_ground" to 1.0,
        )))
    }

    @Test
    fun `original slowpoke animation is parsed and sampled`() {
        val text = resource(
            animationRoot +
                "assets/cobblemon/bedrock/pokemon/animations/0079_slowpoke/slowpoke.animation.json",
        )
        assertTrue(text != null, "original slowpoke animation must be packaged")
        val clips = BedrockAnimation.parse(JsonParser.parseString(text!!).asJsonObject)
        val idle = clips["animation.slowpoke.ground_idle"]
        assertTrue(idle != null)
        assertTrue(idle!!.loop)
        assertTrue("tail" in idle.bones)
        assertTrue("head" in idle.bones)
        val first = BedrockAnimation.sample(idle, 0.0)
        val later = BedrockAnimation.sample(idle, 0.5)
        val tailFirst = first.getValue("tail").rotation[0]
        val tailLater = later.getValue("tail").rotation[0]
        assertTrue(tailFirst != tailLater, "tail animation must move with anim_time")
        assertTrue(clips.containsKey("animation.slowpoke.ground_walk"))
        assertTrue(clips.containsKey("animation.slowpoke.sleep"))
    }

    @Test
    fun `original poser selects idle walking sleep and battle clips`() {
        val slowpokeText = resource(
            animationRoot + "assets/cobblemon/bedrock/pokemon/posers/0079_slowpoke/slowpoke.json",
        )
        assertTrue(slowpokeText != null)
        val slowpoke = BedrockPoser.parse(JsonParser.parseString(slowpokeText!!).asJsonObject)
        assertEquals("slowpoke", slowpoke.rootBone)
        assertTrue("animation.slowpoke.ground_idle" in slowpoke.clipsFor(PoseState.IDLE))
        assertTrue("animation.slowpoke.ground_walk" in slowpoke.clipsFor(PoseState.WALK))
        assertTrue("animation.slowpoke.sleep" in slowpoke.clipsFor(PoseState.SLEEP))
        assertTrue("animation.slowpoke.ground_walk" in slowpoke.clipsFor(PoseState.RUN))
        assertTrue("head" in slowpoke.selectionFor(PoseState.IDLE).lookBones)
        assertTrue(
            "animation.slowpoke.blink" in slowpoke.selectionFor(PoseState.IDLE).quirkClips,
            "original Slowpoke blink quirk must be selected from the poser",
        )

        val slakingText = resource(
            animationRoot + "assets/cobblemon/bedrock/pokemon/posers/0289_slaking/slaking.json",
        )
        assertTrue(slakingText != null)
        val slaking = BedrockPoser.parse(JsonParser.parseString(slakingText!!).asJsonObject)
        assertTrue("animation.slaking.physical" in slaking.clipsFor(PoseState.ATTACK))
        assertTrue("animation.slaking.physical" in slaking.selectionFor(PoseState.ATTACK).clips)
        assertTrue(BedrockPoser.resolveExpression(
            "q.bedrock_primary('slaking', 'physical', q.curve('symmetrical_wide'))",
        ).contains("animation.slaking.physical"))

        val bulbasaurText = resource(
            animationRoot + "assets/cobblemon/bedrock/pokemon/posers/0001_bulbasaur/bulbasaur.json",
        )
        assertTrue(bulbasaurText != null)
        val bulbasaur = BedrockPoser.parse(JsonParser.parseString(bulbasaurText!!).asJsonObject)
        assertTrue("animation.bulbasaur.faint" in bulbasaur.clipsFor(PoseState.FAINT))

        val pikachuText = resource(
            animationRoot + "assets/cobblemon/bedrock/pokemon/posers/0025_pikachu/pikachu.json",
        )
        assertTrue(pikachuText != null)
        val pikachu = BedrockPoser.parse(JsonParser.parseString(pikachuText!!).asJsonObject)
        assertTrue("animation.pikachu.ground_idle" in pikachu.clipsFor(PoseState.IDLE))
        assertTrue("animation.pikachu.surfacewater_idle" in pikachu.clipsFor(PoseState.FLOAT))
        assertTrue("animation.pikachu.surfacewater_swim" in pikachu.clipsFor(PoseState.SWIM))
        assertTrue("animation.pikachu.surfacewater_swim" in pikachu.clipsFor(
            PoseState.WALK,
            mapOf("q.is_touching_water" to 1.0),
        ))
        val battleIdle = pikachu.selectionFor(PoseState.IDLE, mapOf("q.is_battle" to 1.0))
        assertTrue("animation.pikachu.battle_idle" in battleIdle.clips)
        assertTrue(
            battleIdle.namedAnimations["cry"]?.contains("animation.pikachu.battle_cry") == true,
            "battle pose named cry override must be parsed: ${battleIdle.namedAnimations}",
        )
    }

    @Test
    fun `sampleEach composes simultaneous rotation position and scale channels`() {
        val first = JsonParser.parseString(
            """
            {
              "animations": {
                "animation.test.base": {
                  "animation_length": 1.0,
                  "bones": {
                    "head": {
                      "rotation": [10, 0, 0],
                      "position": [1, 0, 0],
                      "scale": [2, 1, 1]
                    }
                  }
                }
              }
            }
            """.trimIndent(),
        ).asJsonObject
        val second = JsonParser.parseString(
            """
            {
              "animations": {
                "animation.test.layered": {
                  "animation_length": 1.0,
                  "bones": {
                    "head": {
                      "rotation": [0, 20, 0],
                      "position": [0, 2, 0],
                      "scale": [1, 3, 1]
                    }
                  }
                }
              }
            }
            """.trimIndent(),
        ).asJsonObject
        val base = BedrockAnimation.parse(first).getValue("animation.test.base")
        val layered = BedrockAnimation.parse(second).getValue("animation.test.layered")
        val combined = BedrockAnimation.sampleEach(listOf(base to 0.5, layered to 0.25))
            .getValue("head")
        assertEquals(10.0, combined.rotation[0], 1e-9)
        assertEquals(20.0, combined.rotation[1], 1e-9)
        assertEquals(1.0, combined.position[0], 1e-9)
        assertEquals(2.0, combined.position[1], 1e-9)
        assertEquals(2.0, combined.scale[0], 1e-9)
        assertEquals(3.0, combined.scale[1], 1e-9)
    }

    @Test
    fun `keyframe channels interpolate pre and post values`() {
        val json = JsonParser.parseString(
            """
            {
              "animations": {
                "animation.test.move": {
                  "animation_length": 1.0,
                  "bones": {
                    "head": {
                      "rotation": {
                        "0.0": [0, 0, 0],
                        "1.0": {"pre": [45, 0, 0], "post": [45, 0, 0]}
                      }
                    }
                  }
                }
              }
            }
            """.trimIndent()
        ).asJsonObject
        val clip = BedrockAnimation.parse(json).getValue("animation.test.move")
        assertEquals(0.0, BedrockAnimation.sample(clip, 0.0).getValue("head").rotation[0], 1e-9)
        assertEquals(22.5, BedrockAnimation.sample(clip, 0.5).getValue("head").rotation[0], 1e-9)
        assertEquals(45.0, BedrockAnimation.sample(clip, 2.0).getValue("head").rotation[0], 1e-9)
    }

    @Test
    fun `all original animation clips and posers are indexed and parseable for sample species`() {
        val index = resource("META-INF/cobblemon/paper/pokemon-animation-files.txt")
        assertTrue(index != null, "animation index must be packaged")
        val entries = index!!.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val clips = entries.filter { "/animations/" in it && it.endsWith(".animation.json") }
        val posers = entries.filter { "/posers/" in it && it.endsWith(".json") }
        assertTrue(clips.size >= 1000, "animation clip count: ${clips.size}")
        assertTrue(posers.size >= 750, "poser count: ${posers.size}")
        assertEquals(entries.size, entries.toSet().size)

        for (species in listOf("0025_pikachu", "0079_slowpoke", "0445_garchomp")) {
            val animation = entries.firstOrNull { "/animations/" in it && "/$species/" in it }
            assertTrue(animation != null, "missing animation for $species")
            val text = resource(animationRoot + animation)
            assertTrue(text != null, "missing resource $animation")
            val parsed = BedrockAnimation.parse(JsonParser.parseString(text!!).asJsonObject)
            assertTrue(parsed.isNotEmpty(), "no clips parsed for $species")
            val poser = entries.firstOrNull { "/posers/" in it && "/$species/" in it }
            assertTrue(poser != null, "missing poser for $species")
            val poserText = resource(animationRoot + poser)
            assertTrue(poserText != null)
            val parsedPoser = BedrockPoser.parse(JsonParser.parseString(poserText!!).asJsonObject)
            assertTrue(parsedPoser.allClipIds().isNotEmpty(), "no poser clips for $species")
        }
    }
}
