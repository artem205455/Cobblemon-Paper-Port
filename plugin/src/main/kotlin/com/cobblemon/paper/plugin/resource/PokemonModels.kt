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
 * Converts the original Cobblemon bedrock geometry (Pokémon and NPC models)
 * into vanilla Java item models. Bedrock box UVs and per-face UVs are
 * translated into Java face UVs and the original textures are referenced from
 * the generated pack, so a vanilla Paper client renders Pokémon, forms, shiny
 * variants, NPCs and machine blocks without the Cobblemon mod.
 */
object PokemonModels {
    const val NAMESPACE = GeneratedResourcePack.NAMESPACE
    const val DISPLAY_TAG = "cobblemonpaper_pokemon"
    const val NPC_DISPLAY_TAG = "cobblemonpaper_npc"
    private const val MODELS_PREFIX = "assets/cobblemon/bedrock/pokemon/models/"
    private const val TEXTURES_PREFIX = "assets/cobblemon/textures/pokemon/"
    private const val NPC_MODELS_PREFIX = "assets/cobblemon/bedrock/npcs/models/"
    private const val NPC_TEXTURES_PREFIX = "assets/cobblemon/textures/npcs/"
    private const val ORIGINAL_RESOURCE_ROOT = "data/cobblemon/port-assets/"
    private val FACES = listOf("north", "south", "east", "west", "up", "down")
    private val GENERIC_FORM_TOKENS = setOf(
        "normal", "form", "bias", "region", "customized", "official", "default", "base",
        "standard", "male", "female", "genderless", "cobblemon", "gen1", "gen2", "gen3",
        "gen4", "gen5", "gen6", "gen7", "gen8", "gen9",
    )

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

    private class GeoFile(
        val entry: String,
        val base: String,
        val tokens: Set<String>,
    )

    private class TextureSet(
        val baseName: String,
        val baseEntry: String,
        val shinyEntry: String?,
        val tokens: Set<String>,
    ) {
        val hasShiny: Boolean get() = shinyEntry != null && shinyEntry != baseEntry
    }

    private class SpeciesAssets(
        val dir: String,
        val geometries: List<GeoFile>,
        val textures: List<TextureSet>,
    )

    private val entries: List<String> = GeneratedResourcePack.originalAssetEntries()
    private val modelEntries: List<String> = GeneratedResourcePack.pokemonModelEntries()
    private val entrySet: Set<String> = entries.toSet()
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

    private val assetsBySpecies: Map<String, SpeciesAssets> by lazy {
        val geosByDir = linkedMapOf<String, MutableList<String>>()
        for (entry in modelEntries) {
            if (!entry.startsWith(MODELS_PREFIX) || !entry.endsWith(".geo.json")) continue
            val rest = entry.removePrefix(MODELS_PREFIX)
            val dir = rest.substringBefore('/')
            if (dir.isBlank() || dir == rest) continue
            geosByDir.getOrPut(dir) { mutableListOf() }.add(entry)
        }
        val texturesByDir = linkedMapOf<String, MutableList<String>>()
        for (entry in entries) {
            if (!entry.startsWith(TEXTURES_PREFIX) || !entry.endsWith(".png")) continue
            val rest = entry.removePrefix(TEXTURES_PREFIX)
            val dir = rest.substringBefore('/')
            if (dir.isBlank() || dir == rest) continue
            val file = rest.substringAfter('/')
            if (file.contains("_alpha") || file.contains("_flame") || file.contains("_emissive")) continue
            texturesByDir.getOrPut(dir) { mutableListOf() }.add(entry)
        }
        val result = linkedMapOf<String, SpeciesAssets>()
        for ((species, dir) in dirsBySpecies) {
            val geos = geosByDir[dir].orEmpty().sorted().mapNotNull { entry ->
                val base = entry.substringAfterLast('/').removeSuffix(".geo.json").lowercase(Locale.ROOT)
                if (base.isBlank()) null else GeoFile(entry, safeId(base), tokensFor(base, species))
            }
            val byBase = linkedMapOf<String, Pair<String?, String?>>()
            for (entry in texturesByDir[dir].orEmpty().sorted()) {
                val fileName = entry.substringAfterLast('/').removeSuffix(".png").lowercase(Locale.ROOT)
                if (fileName.isBlank()) continue
                val shiny = fileName.endsWith("_shiny")
                val base = if (shiny) fileName.removeSuffix("_shiny") else fileName
                if (base.isBlank()) continue
                val previous = byBase[base] ?: (null to null)
                byBase[base] = if (shiny) previous.first to entry else entry to previous.second
            }
            val textures = byBase.mapNotNull { (base, pair) ->
                val baseEntry = pair.first ?: pair.second ?: return@mapNotNull null
                val shinyEntry = pair.second?.takeIf { pair.first != null }
                TextureSet(base, baseEntry, shinyEntry, tokensFor(base, species))
            }.sortedBy { it.baseName }
            if (geos.isNotEmpty() && textures.isNotEmpty()) {
                result[species] = SpeciesAssets(dir, geos, textures)
            }
        }
        result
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

    private fun normalTokens(value: String): List<String> {
        val normalized = value.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
        return normalized.split('_').filter { it.isNotEmpty() }
    }

    private fun aliasToken(token: String): String = when (token) {
        "alolan" -> "alola"
        "galarian" -> "galar"
        "hisuian" -> "hisui"
        "paldean" -> "paldea"
        "gigantamax" -> "gmax"
        else -> token
    }

    private fun tokensFor(value: String, species: String): Set<String> {
        val parts = normalTokens(value)
        val speciesParts = normalTokens(species)
        val relative = if (parts.size >= speciesParts.size &&
            parts.subList(0, speciesParts.size) == speciesParts
        ) {
            parts.drop(speciesParts.size)
        } else {
            parts
        }
        return relative.map(::aliasToken).toSet()
    }

    private fun formTokens(formName: String, aspects: Set<String>): Set<String> {
        val result = linkedSetOf<String>()
        for (source in listOf(formName) + aspects) {
            for (token in normalTokens(source)) {
                if (token in GENERIC_FORM_TOKENS) continue
                result.add(aliasToken(token))
            }
        }
        return result
    }

    private fun geometryScore(geo: GeoFile, gender: Gender, forms: Set<String>): Int {
        var score = 0
        val tokens = geo.tokens
        val hasMale = "male" in tokens
        val hasFemale = "female" in tokens
        when (gender) {
            Gender.MALE -> when {
                hasMale && !hasFemale -> score += 6
                hasMale -> score += 2
                hasFemale -> score -= 8
            }
            Gender.FEMALE -> when {
                hasFemale && !hasMale -> score += 6
                hasFemale -> score += 2
                hasMale -> score -= 8
            }
            Gender.GENDERLESS -> when {
                hasMale && hasFemale -> score += 4
                !hasMale && !hasFemale -> score += 2
                else -> score -= 2
            }
        }
        score += tokens.count { it in forms } * 10
        score -= tokens.count { it !in forms && it != "male" && it != "female" }
        return score
    }

    private fun textureScore(texture: TextureSet, forms: Set<String>): Int {
        var score = texture.tokens.count { it in forms } * 10
        score -= texture.tokens.count { it !in forms }
        if (forms.isEmpty() && texture.tokens.isEmpty()) score += 5
        return score
    }

    private fun textureSuffix(baseName: String, species: String): String {
        val base = baseName.lowercase(Locale.ROOT)
        val normalizedSpecies = species.lowercase(Locale.ROOT)
        return when {
            base == normalizedSpecies -> ""
            base.startsWith("${normalizedSpecies}_") ->
                safeId(base.removePrefix("${normalizedSpecies}_"))
            else -> safeId(base)
        }
    }

    private fun textureId(entry: String): String =
        "cobblemon:" + entry.removePrefix("assets/cobblemon/textures/").removeSuffix(".png")

    private fun definitionJson(model: String): String =
        """{"model":{"type":"minecraft:model","model":"$model"}}"""

    private fun childModel(parent: String, texture: String): JsonObject = JsonObject().apply {
        addProperty("parent", parent)
        add("textures", JsonObject().apply {
            addProperty("layer0", texture)
            addProperty("particle", texture)
        })
    }

    private fun bestGeometry(assets: SpeciesAssets, gender: Gender, forms: Set<String>): GeoFile? =
        assets.geometries.sortedWith(
            compareByDescending<GeoFile> { geometryScore(it, gender, forms) }
                .thenBy { it.base.length }
                .thenBy { it.base },
        ).firstOrNull()

    private fun bestTexture(
        textures: List<TextureSet>,
        forms: Set<String>,
        requireShiny: Boolean,
    ): TextureSet? = textures.asSequence()
        .filter { !requireShiny || it.hasShiny }
        .sortedWith(
            compareByDescending<TextureSet> { textureScore(it, forms) }
                .thenBy { it.baseName.length }
                .thenBy { it.baseName },
        ).firstOrNull()

    /**
     * The item model for a Pokémon species, form, gender and shininess. Returns
     * null when no original geometry and texture exist for the species.
     */
    fun modelFor(
        speciesId: String,
        formName: String = "Normal",
        aspects: Set<String> = emptySet(),
        gender: Gender = Gender.GENDERLESS,
        shiny: Boolean = false,
    ): Model? {
        val species = speciesId.trim().lowercase(Locale.ROOT).substringAfter(':')
        val assets = assetsBySpecies[species] ?: return null
        val forms = formTokens(formName, aspects)
        val geo = bestGeometry(assets, gender, forms) ?: return null
        val selected = bestTexture(assets.textures, forms, requireShiny = false) ?: return null
        var texture = selected
        var shinyUsed = false
        if (shiny && selected.hasShiny) {
            shinyUsed = true
        } else if (shiny) {
            val shinySet = bestTexture(assets.textures, forms, requireShiny = true)
            if (shinySet != null && textureScore(shinySet, forms) >= textureScore(selected, forms)) {
                texture = shinySet
                shinyUsed = true
            }
        }
        val suffix = textureSuffix(texture.baseName, species)
        val keyBase = if (suffix.isEmpty()) geo.base else "${geo.base}__$suffix"
        val modelPath = if (shinyUsed) "${keyBase}__shiny" else keyBase
        val geometry = geometry(geo.entry) ?: return null
        if (geometry.cubes.isEmpty()) return null
        return Model("poke_$modelPath", "poke/$modelPath", geometry.height)
    }

    /** Emits the converted models of every original Pokémon species through [emit]. */
    fun generateModels(emit: (String, ByteArray) -> Unit) {
        for ((species, assets) in assetsBySpecies) {
            val baseTexture = assets.textures.firstOrNull { it.tokens.isEmpty() }
                ?: assets.textures.firstOrNull() ?: continue
            val defaultTextureId = textureId(baseTexture.baseEntry)
            val geometryBases = linkedSetOf<String>()
            for (geo in assets.geometries) {
                val geometry = try {
                    parseGeometry(geo.entry)
                } catch (_: RuntimeException) {
                    null
                } ?: continue
                if (geometry.cubes.isEmpty()) continue
                geometryBases.add(geo.base)
                val model = buildModelJson(geometry, defaultTextureId)
                emit(
                    "assets/$NAMESPACE/models/poke/${geo.base}.json",
                    model.toString().toByteArray(Charsets.UTF_8),
                )
            }
            val genderTokens = setOf("male", "female")
            for (geo in assets.geometries) {
                if (geo.base !in geometryBases) continue
                for (texture in assets.textures) {
                    // Only generate pairs the resolver can select: the standard
                    // gender geometry with any texture, any geometry with the
                    // base texture, or geometry/texture sharing a form token.
                    val standardGeometry = geo.tokens.all { it in genderTokens }
                    if (!standardGeometry && texture.tokens.isNotEmpty() &&
                        geo.tokens.none { it in texture.tokens }
                    ) {
                        continue
                    }
                    val suffix = textureSuffix(texture.baseName, species)
                    val keyBase = if (suffix.isEmpty()) geo.base else "${geo.base}__$suffix"
                    if (suffix.isNotEmpty()) {
                        emit(
                            "assets/$NAMESPACE/models/poke/$keyBase.json",
                            childModel("$NAMESPACE:poke/${geo.base}", textureId(texture.baseEntry))
                                .toString().toByteArray(Charsets.UTF_8),
                        )
                    }
                    emit(
                        "assets/$NAMESPACE/items/poke_$keyBase.json",
                        definitionJson("$NAMESPACE:poke/$keyBase").toByteArray(Charsets.UTF_8),
                    )
                    if (texture.hasShiny) {
                        val shinyKey = "${keyBase}__shiny"
                        emit(
                            "assets/$NAMESPACE/models/poke/$shinyKey.json",
                            childModel("$NAMESPACE:poke/$keyBase", textureId(texture.shinyEntry!!))
                                .toString().toByteArray(Charsets.UTF_8),
                        )
                        emit(
                            "assets/$NAMESPACE/items/poke_$shinyKey.json",
                            definitionJson("$NAMESPACE:poke/$shinyKey").toByteArray(Charsets.UTF_8),
                        )
                    }
                }
            }
        }
    }

    /** Emits converted original NPC models (trainer/alex/steve/sacchi) through [emit]. */
    fun generateNpcModels(emit: (String, ByteArray) -> Unit) {
        val npcGeometries = modelEntries.filter {
            it.startsWith(NPC_MODELS_PREFIX) && it.endsWith(".geo.json")
        }.sorted()
        for (entry in npcGeometries) {
            val name = safeId(entry.substringAfterLast('/').removeSuffix(".geo.json").lowercase(Locale.ROOT))
            if (name.isBlank()) continue
            val geometry = try {
                parseGeometry(entry)
            } catch (_: RuntimeException) {
                null
            } ?: continue
            if (geometry.cubes.isEmpty()) continue
            val texture = npcTexture(name) ?: continue
            emit(
                "assets/$NAMESPACE/models/npc/$name.json",
                buildModelJson(geometry, textureId(texture)).toString().toByteArray(Charsets.UTF_8),
            )
            emit(
                "assets/$NAMESPACE/items/npc_$name.json",
                definitionJson("$NAMESPACE:npc/$name").toByteArray(Charsets.UTF_8),
            )
        }
    }

    private fun npcTexture(name: String): String? {
        val preferred = when (name) {
            "trainer" -> "assets/cobblemon/textures/npcs/standard/trainer.png"
            "sacchi" -> "assets/cobblemon/textures/npcs/sacchi/sacchi.png"
            else -> null
        }
        if (preferred != null && preferred in entrySet) return preferred
        val candidates = entries.filter {
            it.startsWith(NPC_TEXTURES_PREFIX) && it.endsWith(".png") && !it.contains("_emissive")
        }.sorted()
        return candidates.firstOrNull { it.endsWith("/$name.png") }
            ?: candidates.firstOrNull { it == "assets/cobblemon/textures/npcs/default.png" }
            ?: candidates.firstOrNull()
    }

    /** Item model definition key for a world NPC id, or null when assets are absent. */
    fun npcDefinitionKey(npcId: String): String? {
        val normalized = npcId.trim().lowercase(Locale.ROOT).substringAfter(':')
        for (candidate in listOf(normalized, normalized.substringBefore('_'))) {
            val entry = "$NPC_MODELS_PREFIX$candidate.geo.json"
            if (entry in modelEntrySet) return "npc_${safeId(candidate)}"
        }
        return if ("${NPC_MODELS_PREFIX}trainer.geo.json" in modelEntrySet) "npc_trainer" else null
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

    private fun safeId(value: String): String = GeneratedResourcePack.safeId(value)

    private fun JsonObject.int(key: String): Int? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
}
