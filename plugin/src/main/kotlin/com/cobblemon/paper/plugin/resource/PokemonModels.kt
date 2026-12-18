package com.cobblemon.paper.plugin.resource

import com.cobblemon.paper.engine.pokemon.Gender
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min

/**
 * Converts the original Cobblemon bedrock Pokémon geometry into vanilla Java
 * item models. Bedrock box UVs and per-face UVs are translated into Java face
 * UVs and the original Pokémon textures are referenced from the generated pack,
 * so a vanilla Paper client renders Pokémon without the Cobblemon mod.
 */
object PokemonModels {
    const val NAMESPACE = GeneratedResourcePack.NAMESPACE
    const val DISPLAY_TAG = "cobblemonpaper_pokemon"
    private const val MODELS_PREFIX = "assets/cobblemon/bedrock/pokemon/models/"
    private const val TEXTURES_PREFIX = "assets/cobblemon/textures/pokemon/"
    private const val ORIGINAL_RESOURCE_ROOT = "data/cobblemon/port-assets/"
    private val FACES = listOf("north", "south", "east", "west", "up", "down")

    data class Model(
        /** Item model definition key used by ItemMeta#setItemModel. */
        val definitionKey: String,
        /** Item model path (without namespace). */
        val modelPath: String,
        /** Height of the converted geometry in model units (1/16 block). */
        val height: Double,
    )

    private class RawCube(
        val origin: DoubleArray,
        val size: DoubleArray,
        val uv: JsonElement?,
    )

    private class Cube(
        val from: DoubleArray,
        val to: DoubleArray,
        val faceUvs: Map<String, DoubleArray>,
    )

    private class Geometry(
        val cubes: List<Cube>,
        val height: Double,
    )

    private val entries: List<String> = GeneratedResourcePack.originalAssetEntries()
    private val entrySet: Set<String> = entries.toSet()
    private val modelEntries: List<String> = GeneratedResourcePack.pokemonModelEntries()
    private val modelEntrySet: Set<String> = modelEntries.toSet()

    private val dirsBySpecies: Map<String, String> by lazy {
        val map = linkedMapOf<String, String>()
        val dirs = linkedSetOf<String>()
        for (entry in modelEntries) {
            if (!entry.startsWith(MODELS_PREFIX) || !entry.endsWith(".geo.json")) continue
            val rest = entry.removePrefix(MODELS_PREFIX)
            val dir = rest.substringBefore('/')
            if (dir.isBlank() || dir == rest) continue
            dirs.add(dir)
        }
        for (dir in dirs.sorted()) {
            val species = dir.substringAfter('_', dir).lowercase(Locale.ROOT)
            map.putIfAbsent(species, dir)
        }
        map
    }

    private val geometryCache = ConcurrentHashMap<String, Geometry>()

    private fun geometry(entry: String): Geometry? {
        geometryCache[entry]?.let { return it }
        val parsed = try {
            parseGeometry(entry)
        } catch (_: RuntimeException) {
            null
        } ?: return null
        geometryCache[entry] = parsed
        return parsed
    }

    private class VariantFiles(
        val male: String?,
        val female: String?,
        val neutral: String?,
    )

    private fun modelEntry(dir: String, fileName: String): String? {
        val entry = "$MODELS_PREFIX$dir/$fileName"
        return entry.takeIf { it in modelEntrySet }
    }

    private fun filesFor(dir: String): VariantFiles {
        val base = dir.substringAfter('_', dir)
        val neutral = listOf(
            "$base.geo.json",
            "${base}_male_female.geo.json",
            "${base}_female_male.geo.json",
        ).firstNotNullOfOrNull { modelEntry(dir, it) }
        return VariantFiles(
            male = modelEntry(dir, "${base}_male.geo.json"),
            female = modelEntry(dir, "${base}_female.geo.json"),
            neutral = neutral,
        )
    }

    private fun textureEntry(dir: String, species: String, shiny: Boolean): String? {
        val prefix = "$TEXTURES_PREFIX$dir/"
        val exact = prefix + species + (if (shiny) "_shiny.png" else ".png")
        if (exact in entrySet) return exact
        val pngs = entries.filter {
            it.startsWith(prefix) && it.endsWith(".png") &&
                !it.contains("_emissive") && !it.contains("gigantamax")
        }
        return if (shiny) {
            pngs.firstOrNull { it.endsWith("_shiny.png") }
        } else {
            pngs.firstOrNull { !it.endsWith("_shiny.png") && !it.endsWith("_alpha.png") }
        }
    }

    private fun textureId(entry: String): String =
        "cobblemon:" + entry.removePrefix("assets/cobblemon/textures/").removeSuffix(".png")

    /**
     * The item model for a Pokémon species, gender and shininess. Returns null
     * when no original geometry and texture exist for the species.
     */
    fun modelFor(speciesId: String, gender: Gender, shiny: Boolean): Model? {
        val species = speciesId.trim().lowercase(Locale.ROOT).substringAfter(':')
        val dir = dirsBySpecies[species] ?: return null
        val files = filesFor(dir)
        val variant = when (gender) {
            Gender.FEMALE -> when {
                files.female != null -> "female" to files.female
                files.neutral != null -> "neutral" to files.neutral
                files.male != null -> "male" to files.male
                else -> return null
            }
            Gender.MALE -> when {
                files.male != null -> "male" to files.male
                files.neutral != null -> "neutral" to files.neutral
                files.female != null -> "female" to files.female
                else -> return null
            }
            Gender.GENDERLESS -> when {
                files.neutral != null -> "neutral" to files.neutral
                files.male != null -> "male" to files.male
                files.female != null -> "female" to files.female
                else -> return null
            }
        }
        val key = "${species}_${variant.first}"
        val baseTexture = textureEntry(dir, species, false)
        val shinyTexture = if (shiny) textureEntry(dir, species, true) else null
        if (baseTexture == null && shinyTexture == null) return null
        val chosenTexture = shinyTexture ?: baseTexture ?: return null
        val shinyModel = shinyTexture != null && shinyTexture != baseTexture
        val geometry = geometry(variant.second)
        if (geometry == null || geometry.cubes.isEmpty()) return null
        val suffix = if (shinyModel) "_shiny" else ""
        return Model(
            definitionKey = "poke_$key$suffix",
            modelPath = "poke/$key$suffix",
            height = geometry.height,
        )
    }

    /** Emits the converted models of every original Pokémon species through [emit]. */
    fun generateModels(emit: (String, ByteArray) -> Unit) {
        for ((species, dir) in dirsBySpecies) {
            val filesInfo = filesFor(dir)
            val variants = linkedMapOf(
                "male" to filesInfo.male,
                "female" to filesInfo.female,
                "neutral" to filesInfo.neutral,
            )
            val baseTexture = textureEntry(dir, species, false)
            val shinyTexture = textureEntry(dir, species, true)
            for ((variant, entry) in variants) {
                if (entry == null) continue
                // Do not cache during pack generation: geometry for every species
                // would otherwise stay in memory for the whole build.
                val geometry = try {
                    parseGeometry(entry)
                } catch (_: RuntimeException) {
                    null
                } ?: continue
                if (geometry.cubes.isEmpty()) continue
                val key = "${species}_$variant"
                val modelPath = "poke/$key"
                val texture = baseTexture ?: shinyTexture ?: continue
                val model = buildModelJson(geometry, textureId(texture))
                emit(
                    "assets/$NAMESPACE/models/$modelPath.json",
                    model.toString().toByteArray(Charsets.UTF_8),
                )
                emit(
                    "assets/$NAMESPACE/items/poke_$key.json",
                    """{"model":{"type":"minecraft:model","model":"$NAMESPACE:$modelPath"}}"""
                        .toByteArray(Charsets.UTF_8),
                )
                if (shinyTexture != null && shinyTexture != baseTexture) {
                    val shinyModel = JsonObject().apply {
                        addProperty("parent", "$NAMESPACE:$modelPath")
                        add("textures", JsonObject().apply {
                            addProperty("layer0", textureId(shinyTexture))
                            addProperty("particle", textureId(shinyTexture))
                        })
                    }
                    emit(
                        "assets/$NAMESPACE/models/poke/${key}_shiny.json",
                        shinyModel.toString().toByteArray(Charsets.UTF_8),
                    )
                    emit(
                        "assets/$NAMESPACE/items/poke_${key}_shiny.json",
                        """{"model":{"type":"minecraft:model","model":"$NAMESPACE:poke/${key}_shiny"}}"""
                            .toByteArray(Charsets.UTF_8),
                    )
                }
            }
        }
    }

    private fun parseGeometry(entry: String): Geometry? {
        val stream = PokemonModels::class.java.classLoader
            .getResourceAsStream(ORIGINAL_RESOURCE_ROOT + entry) ?: return null
        val json = try {
            stream.bufferedReader(Charsets.UTF_8).use { JsonParser.parseReader(it).asJsonObject }
        } catch (_: RuntimeException) {
            return null
        }
        val geometry = findGeometry(json) ?: return null
        val description = geometry.get("description")?.takeIf { it.isJsonObject }?.asJsonObject
        val texW = description?.int("texture_width") ?: 64
        val texH = description?.int("texture_height") ?: 64
        if (texW <= 0 || texH <= 0) return null
        val rawCubes = mutableListOf<RawCube>()
        val bones = geometry.getAsJsonArray("bones") ?: return null
        for (bone in bones) {
            if (!bone.isJsonObject) continue
            val cubes = bone.asJsonObject.getAsJsonArray("cubes") ?: continue
            for (cube in cubes) {
                if (!cube.isJsonObject) continue
                val obj = cube.asJsonObject
                val origin = obj.doubleArray("origin") ?: continue
                val size = obj.doubleArray("size") ?: continue
                if (origin.size < 3 || size.size < 3) continue
                rawCubes.add(RawCube(origin, size.map { it.coerceAtLeast(0.0) }.toDoubleArray(), obj.get("uv")))
            }
        }
        if (rawCubes.isEmpty()) return null

        var minX = Double.POSITIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var minZ = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        var maxZ = Double.NEGATIVE_INFINITY
        for (cube in rawCubes) {
            for (axis in 0..2) {
                val start = cube.origin[axis]
                val end = start + cube.size[axis]
                val low = min(start, end)
                val high = max(start, end)
                when (axis) {
                    0 -> { minX = min(minX, low); maxX = max(maxX, high) }
                    1 -> { minY = min(minY, low); maxY = max(maxY, high) }
                    2 -> { minZ = min(minZ, low); maxZ = max(maxZ, high) }
                }
            }
        }
        val widthX = max(maxX - minX, 1e-6)
        val heightY = max(maxY - minY, 1e-6)
        val depthZ = max(maxZ - minZ, 1e-6)
        // Java models accept coordinates in [-16, 32]: center X/Z and put feet
        // on y = 0, scaling oversized models down to fit.
        val scale = min(1.0, min(32.0 / heightY, min(32.0 / widthX, 32.0 / depthZ)))
        val centerX = (minX + maxX) / 2.0
        val centerZ = (minZ + maxZ) / 2.0
        val cubes = rawCubes.mapNotNull { cube ->
            val from = doubleArrayOf(
                (min(cube.origin[0], cube.origin[0] + cube.size[0]) - centerX) * scale,
                (min(cube.origin[1], cube.origin[1] + cube.size[1]) - minY) * scale,
                (min(cube.origin[2], cube.origin[2] + cube.size[2]) - centerZ) * scale,
            )
            val to = doubleArrayOf(
                (max(cube.origin[0], cube.origin[0] + cube.size[0]) - centerX) * scale,
                (max(cube.origin[1], cube.origin[1] + cube.size[1]) - minY) * scale,
                (max(cube.origin[2], cube.origin[2] + cube.size[2]) - centerZ) * scale,
            )
            if (from[0] == to[0] && from[1] == to[1] && from[2] == to[2]) return@mapNotNull null
            val faceUvs = faceUvs(cube, texW, texH)
            if (faceUvs.isEmpty()) return@mapNotNull null
            Cube(from, to, faceUvs)
        }
        return Geometry(cubes, heightY * scale)
    }

    private fun findGeometry(json: JsonObject): JsonObject? {
        val array = json.get("minecraft:geometry")?.takeIf { it.isJsonArray }?.asJsonArray
        if (array != null) {
            return array.firstOrNull { it.isJsonObject }?.asJsonObject
        }
        for ((_, value) in json.entrySet()) {
            if (value.isJsonObject && value.asJsonObject.has("bones")) return value.asJsonObject
        }
        return null
    }

    private fun faceUvs(cube: RawCube, texW: Int, texH: Int): Map<String, DoubleArray> {
        val result = linkedMapOf<String, DoubleArray>()
        val uv = cube.uv
        if (uv != null && uv.isJsonObject) {
            val obj = uv.asJsonObject
            for (face in FACES) {
                val faceObj = obj.get(face)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val uvArray = faceObj.get("uv")?.takeIf { it.isJsonArray }?.asJsonArray ?: continue
                val sizeArray = faceObj.get("uv_size")?.takeIf { it.isJsonArray }?.asJsonArray ?: continue
                if (uvArray.size() < 2 || sizeArray.size() < 2) continue
                val u = uvArray[0].asDouble
                val v = uvArray[1].asDouble
                val w = sizeArray[0].asDouble
                val h = sizeArray[1].asDouble
                result[face] = normalizeRect(u, v, u + w, v + h, texW, texH)
            }
            return result
        }
        if (uv == null || !uv.isJsonArray) return result
        val array = uv.asJsonArray
        if (array.size() < 2) return result
        val u = array[0].asDouble
        val v = array[1].asDouble
        val w = cube.size[0]
        val h = cube.size[1]
        val d = cube.size[2]
        // Original Minecraft box-UV layout shared by bedrock and Java models.
        val rects = mapOf(
            "up" to doubleArrayOf(u + d, v, u + d + w, v + d),
            "down" to doubleArrayOf(u + d + w, v, u + d + w + w, v + d),
            "north" to doubleArrayOf(u + d, v + d, u + d + w, v + d + h),
            "east" to doubleArrayOf(u + d + w, v + d, u + d + w + d, v + d + h),
            "south" to doubleArrayOf(u + d + w + d, v + d, u + d + w + d + w, v + d + h),
            "west" to doubleArrayOf(u, v + d, u + d, v + d + h),
        )
        for ((face, rect) in rects) {
            result[face] = normalizeRect(rect[0], rect[1], rect[2], rect[3], texW, texH)
        }
        return result
    }

    private fun normalizeRect(
        x1: Double,
        y1: Double,
        x2: Double,
        y2: Double,
        texW: Int,
        texH: Int,
    ): DoubleArray {
        val lowX = min(x1, x2)
        val lowY = min(y1, y2)
        val highX = max(x1, x2)
        val highY = max(y1, y2)
        return doubleArrayOf(
            lowX * 16.0 / texW,
            lowY * 16.0 / texH,
            highX * 16.0 / texW,
            highY * 16.0 / texH,
        )
    }

    private fun buildModelJson(geometry: Geometry, texture: String): JsonObject {
        val root = JsonObject()
        root.add("textures", JsonObject().apply {
            addProperty("layer0", texture)
            addProperty("particle", texture)
        })
        val elements = JsonArray()
        for (cube in geometry.cubes) {
            val element = JsonObject()
            element.add("from", numberArray(cube.from))
            element.add("to", numberArray(cube.to))
            val faces = JsonObject()
            for (face in FACES) {
                val uv = cube.faceUvs[face] ?: continue
                faces.add(face, JsonObject().apply {
                    addProperty("texture", "#layer0")
                    add("uv", numberArray(uv))
                })
            }
            if (faces.size() == 0) continue
            element.add("faces", faces)
            elements.add(element)
        }
        root.add("elements", elements)
        return root
    }

    private fun numberArray(values: DoubleArray): JsonArray = JsonArray().apply {
        for (value in values) add(round(value))
    }

    private fun round(value: Double): Double =
        Math.round(value * 1000.0) / 1000.0

    private fun JsonObject.doubleArray(key: String): DoubleArray? {
        val array = get(key)?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        if (array.size() < 3) return null
        val result = DoubleArray(array.size())
        for (i in 0 until array.size()) {
            val element = array[i]
            if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) return null
            result[i] = element.asDouble
        }
        return result
    }

    private fun JsonObject.int(key: String): Int? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
}
