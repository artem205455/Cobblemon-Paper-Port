package com.cobblemon.paper.plugin.resource

import com.cobblemon.paper.engine.visual.SnowstormParticles
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Generates flat billboard item models for the original Snowstorm particle
 * textures. Every UV frame or random/age-dependent static UV region used by an
 * original particle effect gets a model with the original texture and UV
 * rectangle. The generated item definition uses `custom_model_data` color tints
 * so the server can send per-particle tint colours through the vanilla client.
 */
object ParticlePackModels {
    private const val NAMESPACE = GeneratedResourcePack.NAMESPACE
    private const val INDEX_PATH = "META-INF/cobblemon/paper/pokemon-particle-files.txt"
    private const val PARTICLE_ROOT = "data/cobblemon/particle-assets/"
    private const val ASSET_PREFIX = "assets/cobblemon/"
    private const val QUAD_HALF_SIZE = 8.0

    data class RegionModel(
        val key: String,
        val textureId: String,
        val region: SnowstormParticles.FrameRegion,
        val modelJson: String,
        val definitionJson: String,
    )

    private val entries: List<String> by lazy {
        val stream = ParticlePackModels::class.java.classLoader.getResourceAsStream(INDEX_PATH)
            ?: return@lazy emptyList()
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.map { it.trim() }.filter { it.isNotEmpty() }.sorted().toList()
        }
    }

    private val assetEntries: Set<String> by lazy {
        GeneratedResourcePack.originalAssetEntries().toSet()
    }

    private val textureCache = ConcurrentHashMap<String, String>()

    /** Resolved Resource Pack texture id for an original particle texture reference. */
    fun textureId(rawTexture: String): String = textureCache.computeIfAbsent(rawTexture) {
        SnowstormParticles.textureResource(it) { path -> (ASSET_PREFIX + path) in assetEntries }
    }

    fun hasOriginalAsset(relativePath: String): Boolean = (ASSET_PREFIX + relativePath) in assetEntries

    private val regionModels: List<RegionModel> by lazy {
        val models = linkedMapOf<String, RegionModel>()
        for (entry in entries) {
            val stream = ParticlePackModels::class.java.classLoader
                .getResourceAsStream(PARTICLE_ROOT + entry) ?: continue
            val json = try {
                stream.bufferedReader(Charsets.UTF_8).use { reader ->
                    JsonParser.parseReader(reader).asJsonObject
                }
            } catch (_: RuntimeException) {
                continue
            }
            val effect = try {
                SnowstormParticles.parse(json)
            } catch (_: RuntimeException) {
                null
            } ?: continue
            val texture = textureId(effect.particle.texture)
            for (region in SnowstormParticles.possibleFrameRegions(effect, texture)) {
                val key = SnowstormParticles.modelKey(region)
                if (key in models) continue
                models[key] = buildRegionModel(key, region)
            }
        }
        models.values.toList()
    }

    private val regionKeys: Set<String> by lazy { regionModels.map { it.key }.toSet() }
    private val modelsByTexture: Map<String, List<RegionModel>> by lazy {
        regionModels.groupBy { it.textureId }
    }

    /** Number of generated particle region models. */
    fun modelCount(): Int = regionModels.size

    /** All generated region models, for pack generation. */
    fun generate(emit: (String, ByteArray) -> Unit) {
        for (model in regionModels) {
            emit(
                "assets/$NAMESPACE/models/${model.key}.json",
                model.modelJson.toByteArray(Charsets.UTF_8),
            )
            emit(
                "assets/$NAMESPACE/items/${model.key}.json",
                model.definitionJson.toByteArray(Charsets.UTF_8),
            )
        }
    }

    /**
     * Returns the model key for an evaluated region. A generated exact region is
     * preferred; otherwise the closest generated region of the same texture is
     * used so custom MoLang variables still select a valid original frame.
     */
    fun modelKeyFor(region: SnowstormParticles.FrameRegion): String? {
        val exact = SnowstormParticles.modelKey(region)
        if (exact in regionKeys) return exact
        val candidates = modelsByTexture[region.textureId] ?: return null
        return candidates.minByOrNull { candidate ->
            abs(candidate.region.u - region.u) +
                abs(candidate.region.v - region.v) +
                abs(candidate.region.width - region.width) +
                abs(candidate.region.height - region.height)
        }?.key
    }

    private fun buildRegionModel(key: String, region: SnowstormParticles.FrameRegion): RegionModel {
        val root = JsonObject()
        root.add("textures", JsonObject().apply {
            addProperty("layer0", region.textureId)
            addProperty("particle", region.textureId)
        })
        val element = JsonObject()
        element.add("from", numberArray(-QUAD_HALF_SIZE, -QUAD_HALF_SIZE, -0.05))
        element.add("to", numberArray(QUAD_HALF_SIZE, QUAD_HALF_SIZE, 0.05))
        val uv = numberArray(round(region.u0), round(region.v0), round(region.u1), round(region.v1))
        val faces = JsonObject()
        for (face in listOf("north", "south")) {
            faces.add(face, JsonObject().apply {
                addProperty("texture", "#layer0")
                add("uv", uv.deepCopy())
                addProperty("tintindex", 0)
            })
        }
        element.add("faces", faces)
        root.add("elements", JsonArray().apply { add(element) })
        val definition = """{"model":{"type":"minecraft:model","model":"$NAMESPACE:$key","tints":[{"type":"minecraft:custom_model_data","index":0,"default":16777215}]}}"""
        return RegionModel(
            key = key,
            textureId = region.textureId,
            region = region,
            modelJson = root.toString(),
            definitionJson = definition,
        )
    }

    private fun numberArray(vararg values: Double): JsonArray = JsonArray().apply {
        for (value in values) add(round(value))
    }

    private fun round(value: Double): Double = Math.round(value * 1000.0) / 1000.0

    fun safeId(value: String): String =
        value.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9/._-]"), "_")
}
