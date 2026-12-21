package com.cobblemon.paper.engine.visual

import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Random

class SnowstormParticlesTest {
    private fun resource(path: String): String? =
        SnowstormParticlesTest::class.java.classLoader.getResourceAsStream(path)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }

    private val particleRoot = "data/cobblemon/particle-assets/"
    private val particleIndex = "META-INF/cobblemon/paper/pokemon-particle-files.txt"
    private val actionIndex = "META-INF/cobblemon/paper/action-effect-files.txt"
    private val actionRoot = "data/cobblemon/action_effects/"
    private val originalAssetIndex = "META-INF/cobblemon/paper/original-asset-files.txt"

    private fun parseParticle(entry: String): SnowstormParticles.Effect? {
        val text = resource(particleRoot + entry) ?: return null
        return SnowstormParticles.parse(JsonParser.parseString(text).asJsonObject)
    }

    @Test
    fun `original protect block snowstorm effect keeps components emitters and tint`() {
        val effect = parseParticle(
            "assets/cobblemon/bedrock/particles/activates/protect/protect-block.particle.json",
        )
        assertNotNull(effect)
        effect!!
        assertEquals("cobblemon:protect-block", effect.id)
        assertEquals(SnowstormParticles.Material.ADD, effect.material)
        assertEquals(SnowstormParticles.RateMode.INSTANT, effect.emitter.rate.mode)
        assertEquals("1", effect.emitter.rate.amount)
        assertEquals(SnowstormParticles.LifetimeMode.ONCE, effect.emitter.lifetime.mode)
        assertEquals("1", effect.emitter.lifetime.activeTime)
        assertEquals(SnowstormParticles.ShapeType.POINT, effect.emitter.shape.type)
        assertEquals("0", effect.emitter.shape.offset.x)
        assertEquals("1-(math.clamp(q.entity_height*0.33,0,1))", effect.emitter.shape.offset.y)
        assertEquals("-0.621", effect.emitter.shape.offset.z)
        assertEquals(SnowstormParticles.DirectionMode.OUTWARDS, effect.emitter.shape.direction.mode)
        assertEquals("0.15", effect.particle.maxAge)
        assertEquals("1.25", effect.particle.sizeX)
        assertEquals("1.25", effect.particle.sizeY)
        assertEquals(SnowstormParticles.CameraMode.ROTATE_XYZ, effect.particle.cameraMode)
        val uv = effect.particle.uv as SnowstormParticles.UV.Animated
        assertEquals(160, uv.value.textureWidth)
        assertEquals(20, uv.value.textureHeight)
        assertEquals("0", uv.value.startU)
        assertEquals("20", uv.value.uSize)
        assertEquals("6", uv.value.maxFrame)
        assertEquals("10", uv.value.fps)
        assertEquals(SnowstormParticles.TintMode.GRADIENT, effect.particle.tinting.mode)
        assertEquals(3, effect.particle.tinting.stops.size)
        assertEquals(1.0, effect.particle.tinting.stops.last().second[0], 1e-9)
        assertEquals(1.0, effect.particle.tinting.stops.last().second[1], 1e-9)
        assertEquals(1.0, effect.particle.tinting.stops.last().second[2], 1e-9)
        assertEquals(0x70 / 255.0, effect.particle.tinting.stops.last().second[3], 1e-9)
        assertTrue("event" in effect.emitter.creationEvents)
        val event = effect.events["event"]
        assertNotNull(event?.particle)
        assertEquals("cobblemon:protect-blockchip", event!!.particle!!.effect)
        assertEquals("emitter", event.particle!!.type)
    }

    @Test
    fun `original present target keeps steady rate sphere motion collision and flipbook`() {
        val effect = parseParticle(
            "assets/cobblemon/bedrock/particles/moves/present/present_target.particle.json",
        )
        assertNotNull(effect)
        effect!!
        assertEquals("cobblemon:present_target", effect.id)
        assertEquals(SnowstormParticles.RateMode.STEADY, effect.emitter.rate.mode)
        assertEquals("320", effect.emitter.rate.rate)
        assertEquals("1000", effect.emitter.rate.maximum)
        assertEquals(SnowstormParticles.ShapeType.SPHERE, effect.emitter.shape.type)
        assertEquals("0.3", effect.emitter.shape.radius)
        assertTrue(effect.emitter.shape.surfaceOnly)
        assertEquals(SnowstormParticles.DirectionMode.OUTWARDS, effect.emitter.shape.direction.mode)
        val motion = effect.particle.motion as SnowstormParticles.Motion.Dynamic
        assertEquals("v.particle_random_2*2.5 + 0.5", motion.acceleration.y)
        assertEquals("2.5", motion.drag)
        assertEquals("math.random(0.6,1.8)", effect.particle.maxAge)
        assertEquals("((v.particle_random_4*0.75)+0.25)*5.5", effect.particle.initialSpeed)
        assertTrue(effect.particle.collision.expiresOnContact.not())
        assertEquals("0.1", effect.particle.collision.radius)
        assertEquals("0.8", effect.particle.collision.bounciness)
        assertEquals("10", effect.particle.collision.friction)
        assertTrue(effect.particle.environmentLighting)
        val uv = effect.particle.uv as SnowstormParticles.UV.Animated
        assertEquals("56", uv.value.startU)
        assertEquals("8", uv.value.uSize)
        assertEquals("-8", uv.value.stepU)
        assertEquals("8", uv.value.maxFrame)
        assertTrue(uv.value.stretchToLifetime)
        assertTrue(effect.emitter.creationEvents.containsAll(listOf("dots", "confet")))
    }

    @Test
    fun `all original snowstorm effects parse and resolve their textures`() {
        val entries = resource(particleIndex)?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }
        assertNotNull(entries, "particle index must be packaged")
        val index = entries!!
        assertTrue(index.size >= 1000, "original particle count: ${index.size}")
        val assets = resource(originalAssetIndex)?.lines()?.map { it.trim() }?.toSet()
        assertNotNull(assets, "original asset index must be packaged")
        val assetSet = assets!!
        val identifiers = linkedSetOf<String>()
        val textures = linkedSetOf<String>()
        var fallbacks = 0
        for (entry in index) {
            val effect = parseParticle(entry)
            assertNotNull(effect, "failed to parse $entry")
            effect!!
            assertTrue(effect.id.startsWith("cobblemon:"), "missing namespace in $entry")
            identifiers.add(effect.id)
            val texture = SnowstormParticles.textureResource(effect.particle.texture) { path ->
                "assets/cobblemon/$path" in assetSet
            }
            if (texture == SnowstormParticles.FALLBACK_TEXTURE &&
                !effect.particle.texture.contains("vanilla/generic")
            ) {
                fallbacks++
            }
            textures.add(texture)
            val regions = SnowstormParticles.possibleFrameRegions(effect, texture)
            assertTrue(regions.isNotEmpty(), "no UV regions for $entry")
            for (region in regions) {
                assertTrue(region.textureWidth > 0 && region.textureHeight > 0)
                assertTrue(region.width > 0 && region.height > 0)
            }
        }
        assertTrue(identifiers.size >= 1000, "unique particle identifiers: ${identifiers.size}")
        assertTrue(textures.size >= 100, "unique resolved particle textures: ${textures.size}")
        assertTrue(fallbacks <= 20, "too many particle texture fallbacks: $fallbacks")
    }

    @Test
    fun `all original action effects parse and reference packaged particle effects`() {
        val particleEntries = resource(particleIndex)?.lines()
            ?.map { it.trim() }?.filter { it.isNotEmpty() } ?: error("missing particle index")
        val particleIds = linkedSetOf<String>()
        for (entry in particleEntries) {
            val effect = parseParticle(entry) ?: error("failed to parse $entry")
            particleIds.add(effect.id)
        }
        val actionEntries = resource(actionIndex)?.lines()
            ?.map { it.trim() }?.filter { it.isNotEmpty() }
        assertNotNull(actionEntries, "action effect index must be packaged")
        val actions = actionEntries!!
        assertTrue(actions.size >= 150, "action effect count: ${actions.size}")
        val unresolved = mutableListOf<String>()
        // These identifiers are referenced by the original action effect JSON but
        // have no particle JSON in the original pinned Cobblemon data. The
        // original client resolves them to nothing, so the port does the same.
        val knownMissingIdentifiers = setOf(
            "cobblemon:intestation_targetsmallhits",
            "cobblemon:bubble_target",
            "cobblemon:anger",
            "cobblemon:anger_steaming",
            "cobblemon:leechlife_targetdrain",
        )
        for (entry in actions) {
            val text = resource(actionRoot + entry) ?: error("missing action effect $entry")
            val timeline = BedrockActionEffects.parse(JsonParser.parseString(text).asJsonObject)
                ?: error("failed to parse action effect $entry")
            for (step in timeline.entityParticleEffects()) {
                val raw = step.effect.trim()
                if (raw.isEmpty() || raw == "0" || raw.contains('(') || raw.contains(' ')) continue
                if (raw.toDoubleOrNull() != null) continue
                val id = SnowstormParticles.normalizeIdentifier(raw)
                if (id !in particleIds && id !in knownMissingIdentifiers) {
                    unresolved.add("$entry -> $id")
                }
            }
        }
        assertTrue(
            unresolved.isEmpty(),
            "unresolved action effect particle references: ${unresolved.take(10)}",
        )
        val emberText = resource(actionRoot + "moves/ember.json")
        assertNotNull(emberText)
        val ember = BedrockActionEffects.parse(JsonParser.parseString(emberText!!).asJsonObject)
        assertNotNull(ember)
        val effects = ember!!.entityParticleEffects().map { it.effect }
        assertEquals(listOf("cobblemon:ember_actor", "cobblemon:ember_target"), effects)
        val animation = ember.steps.filterIsInstance<BedrockActionEffects.Step.Animation>().first()
        assertEquals("1.25", animation.delay)
    }

    @Test
    fun `molang evaluates random values and particle assignment statements`() {
        val random = Random(7)
        val value = Molang.eval("math.random(2,5)", random = random)
        assertTrue(value >= 2.0 && value <= 5.0, "random value: $value")
        val integer = Molang.eval("math.random_integer(1,3)", random = random)
        assertTrue(integer >= 1.0 && integer <= 3.0, "random integer: $integer")
        val frame = Molang.eval("math.random_integer(0,3)*90", random = random)
        assertTrue(frame in setOf(0.0, 90.0, 180.0, 270.0), "random flipbook frame: $frame")
        val variables = mutableMapOf<String, Double>("v.particle_age" to 1.5)
        Molang.execute("v.a = v.particle_age * 2; v.b = v.a + 1; variable.radius = 0.6;", variables, random)
        assertEquals(3.0, variables.getValue("v.a"), 1e-9)
        assertEquals(4.0, variables.getValue("v.b"), 1e-9)
        assertEquals(0.6, variables.getValue("variable.radius"), 1e-9)
        assertEquals(0.6, Molang.eval("v.radius", variables), 1e-9)
        assertEquals(3.6, Molang.eval("v.a + v.radius", variables), 1e-9)
    }

    @Test
    fun `frame regions cover animated flipbooks static UV and random age expressions`() {
        val protect = parseParticle(
            "assets/cobblemon/bedrock/particles/activates/protect/protect-block.particle.json",
        )!!
        val protectRegions = SnowstormParticles.frameRegions(
            protect, "cobblemon:particle/moves/protect_block",
        )
        assertEquals(6, protectRegions.size)
        assertEquals(0.0, protectRegions.first().u)
        assertEquals(100.0, protectRegions.last().u)
        assertEquals(20.0, protectRegions.last().width)
        assertEquals(0.0, protectRegions.first().v0, 1e-9)
        assertEquals(2.0, (protectRegions.first().u1 - protectRegions.first().u0), 1e-9)
        assertEquals(16.0, (protectRegions.first().v1 - protectRegions.first().v0), 1e-9)

        val dots = parseParticle(
            "assets/cobblemon/bedrock/particles/moves/present/present_targetdots.particle.json",
        )!!
        val dotRegions = SnowstormParticles.frameRegions(
            dots, "cobblemon:particle/generic/orb/xsfadeorb",
        )
        assertEquals(6, dotRegions.size)
        assertEquals(15.0, dotRegions.first().u)
        assertEquals(40.0, dotRegions.last().u)

        val confetti = parseParticle(
            "assets/cobblemon/bedrock/particles/moves/present/present_targetconfetti.particle.json",
        )!!
        val confettiRegions = SnowstormParticles.frameRegions(
            confetti, "cobblemon:particle/generic/confetti",
        )
        assertEquals(1, confettiRegions.size)
        assertEquals(4.0, confettiRegions.first().u)
        assertEquals(4.0, confettiRegions.first().v)
        assertEquals(1.0, confettiRegions.first().width)

        val cotton = parseParticle(
            "assets/cobblemon/bedrock/particles/moves/cottonguard/cottonguard.particle.json",
        )!!
        val cottonRegions = SnowstormParticles.possibleFrameRegions(
            cotton, "cobblemon:particle/generic/cotton",
        )
        assertTrue(cottonRegions.size >= 10, "cotton UV regions: ${cottonRegions.size}")
        assertTrue(cottonRegions.any { it.u > 0.0 })
        assertTrue(cottonRegions.any { it.v > 0.0 })
        assertEquals(
            cottonRegions.size,
            cottonRegions.map { SnowstormParticles.modelKey(it) }.toSet().size,
        )
    }
}
