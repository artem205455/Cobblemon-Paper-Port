package com.cobblemon.paper.plugin.resource

import com.cobblemon.paper.engine.data.SpeciesRegistry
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

    /**
     * One original geometry cube in the local space of its bone: coordinates
     * are normalized model units relative to the bone pivot and keep the
     * original Bedrock cube rotation/pivot.
     */
    data class RigCube(
        val from: DoubleArray,
        val to: DoubleArray,
        val faceUvs: Map<String, DoubleArray>,
        val rotation: DoubleArray,
        val pivot: DoubleArray,
        val mirror: Boolean = false,
    )

    /**
     * A cube whose Bedrock rotation cannot be expressed by one Java model
     * element (multiple axes or more than 45 degrees). Its geometry is emitted
     * as a separate model relative to the cube pivot and rendered by its own
     * ItemDisplay, with the full cube rotation composed on the server.
     */
    data class RigExtraCube(
        val index: Int,
        val itemKey: String,
        val from: DoubleArray,
        val to: DoubleArray,
        val faceUvs: Map<String, DoubleArray>,
        val rotation: DoubleArray,
        val pivot: DoubleArray,
        val mirror: Boolean = false,
    )

    data class RigBone(
        val name: String,
        val parent: String?,
        /** Normalized bone pivot in model units from the model origin. */
        val pivot: DoubleArray,
        /** Bind rotation in degrees. */
        val rotation: DoubleArray,
        val cubes: List<RigCube>,
        /** Per-bone item model definition key, or null when the bone has only separate cubes. */
        val itemKey: String?,
        /** Extra per-cube displays for non-representable cube rotations. */
        val extraCubes: List<RigExtraCube> = emptyList(),
    )

    data class RigLocator(
        val name: String,
        /** Local position relative to the owning bone pivot in normalized model units. */
        val position: DoubleArray,
        /** Name of the animated bone this locator is attached to. */
        val bone: String,
    )

    data class Rig(
        val keyBase: String,
        /** Full static item model definition for inventory/GUI/fallback use. */
        val staticItemKey: String,
        /** Normalized model height in model units (1/16 block). */
        val height: Double,
        /** Normalization scale from original model units to model units. */
        val fit: Double,
        val bones: List<RigBone>,
        val species: String,
        /** Original geometry locators (for example `target`, `top`, `middle`). */
        val locators: List<RigLocator> = emptyList(),
    )

    private class RawCube(
        val origin: DoubleArray,
        val size: DoubleArray,
        val uv: JsonElement?,
        val rotation: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0),
        val pivot: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0),
        val mirror: Boolean = false,
        val inflate: Double = 0.0,
    )

    private class Cube(
        val from: DoubleArray,
        val to: DoubleArray,
        val faceUvs: Map<String, DoubleArray>,
        val rotation: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0),
        val pivot: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0),
        val mirror: Boolean = false,
    )

    private class RawLocator(
        val name: String,
        val position: DoubleArray,
    )

    private class Bone(
        val name: String,
        val parent: String?,
        val pivot: DoubleArray,
        val rotation: DoubleArray,
        val cubes: List<RawCube>,
        val locators: List<RawLocator> = emptyList(),
    )

    private class Geometry(
        val cubes: List<Cube>,
        val height: Double,
        val bones: List<Bone> = emptyList(),
        val textureWidth: Int = 64,
        val textureHeight: Int = 64,
        val centerX: Double = 0.0,
        val minY: Double = 0.0,
        val centerZ: Double = 0.0,
        val fit: Double = 1.0,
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

    /**
     * Every model path the runtime resolver can select for an original species
     * form, gender and shininess. Only these paths need per-bone rig models;
     * emitting them for every geometry/texture pair would multiply the pack
     * by unused form combinations.
     */
    private val selectableModelPaths: Set<String> by lazy {
        val result = linkedSetOf<String>()
        val registry = try {
            SpeciesRegistry.loadFromClasspath()
        } catch (_: RuntimeException) {
            return@lazy result
        }
        val genders = arrayOf(Gender.MALE, Gender.FEMALE, Gender.GENDERLESS)
        for (species in registry.all()) {
            val speciesId = species.id.path
            val forms = linkedSetOf(species.standardForm)
            forms.addAll(species.forms)
            for (form in forms) {
                for (gender in genders) {
                    for (shiny in booleanArrayOf(false, true)) {
                        try {
                            selection(speciesId, form.name, form.aspects, gender, shiny)
                                ?.let { result.add(it.bareModelPath) }
                        } catch (_: RuntimeException) {
                            // One malformed form must not hide the other forms.
                        }
                    }
                }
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
        val selected = selection(speciesId, formName, aspects, gender, shiny) ?: return null
        return Model(selected.definitionKey, selected.modelPath, selected.geometry.height)
    }

    private class Selection(
        val species: String,
        val assets: SpeciesAssets,
        val geo: GeoFile,
        val texture: TextureSet,
        val textureEntry: String,
        val keyBase: String,
        /** Model path including the `poke/` folder, e.g. `poke/pikachu_male`. */
        val modelPath: String,
        /** Model path without the `poke/` folder, used for per-bone keys. */
        val bareModelPath: String,
        val definitionKey: String,
        val geometry: Geometry,
    )

    private fun selection(
        speciesId: String,
        formName: String,
        aspects: Set<String>,
        gender: Gender,
        shiny: Boolean,
    ): Selection? {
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
        val bareModelPath = if (shinyUsed) "${keyBase}__shiny" else keyBase
        val geometry = geometry(geo.entry) ?: return null
        if (geometry.cubes.isEmpty()) return null
        val textureEntry = if (shinyUsed) texture.shinyEntry ?: texture.baseEntry else texture.baseEntry
        return Selection(
            species = species,
            assets = assets,
            geo = geo,
            texture = texture,
            textureEntry = textureEntry,
            keyBase = keyBase,
            modelPath = "poke/$bareModelPath",
            bareModelPath = bareModelPath,
            definitionKey = "poke_$bareModelPath",
            geometry = geometry,
        )
    }

    /**
     * The animated rig for a Pokémon: per-bone item model keys plus the bone
     * hierarchy, bind pivots/rotations and the model scale. Boots not present
     * in the original geometry stay in their parent transforms and have no
     * model key.
     */
    fun rigFor(
        speciesId: String,
        formName: String = "Normal",
        aspects: Set<String> = emptySet(),
        gender: Gender = Gender.GENDERLESS,
        shiny: Boolean = false,
    ): Rig? {
        val selected = selection(speciesId, formName, aspects, gender, shiny) ?: return null
        val fit = selected.geometry.fit
        val centerX = selected.geometry.centerX
        val minY = selected.geometry.minY
        val centerZ = selected.geometry.centerZ
        val bones = selected.geometry.bones.map { bone ->
            val pivot = doubleArrayOf(
                (bone.pivot[0] - centerX) * fit,
                (bone.pivot[1] - minY) * fit,
                (bone.pivot[2] - centerZ) * fit,
            )
            val boneSlug = safeId(bone.name)
            var hasRepresentableCube = false
            val cubes = mutableListOf<RigCube>()
            val extraCubes = mutableListOf<RigExtraCube>()
            bone.cubes.forEachIndexed { cubeIndex, cube ->
                val minX = min(cube.origin[0], cube.origin[0] + cube.size[0]) - cube.inflate
                val minYc = min(cube.origin[1], cube.origin[1] + cube.size[1]) - cube.inflate
                val minZ = min(cube.origin[2], cube.origin[2] + cube.size[2]) - cube.inflate
                val maxX = max(cube.origin[0], cube.origin[0] + cube.size[0]) + cube.inflate
                val maxY = max(cube.origin[1], cube.origin[1] + cube.size[1]) + cube.inflate
                val maxZ = max(cube.origin[2], cube.origin[2] + cube.size[2]) + cube.inflate
                if (maxX - minX <= 1e-9 && maxY - minYc <= 1e-9 && maxZ - minZ <= 1e-9) {
                    return@forEachIndexed
                }
                val faceUvs = faceUvs(cube, selected.geometry.textureWidth, selected.geometry.textureHeight)
                if (faceUvs.isEmpty()) return@forEachIndexed
                val localPivot = doubleArrayOf(
                    (cube.pivot[0] - bone.pivot[0]) * fit,
                    (cube.pivot[1] - bone.pivot[1]) * fit,
                    (cube.pivot[2] - bone.pivot[2]) * fit,
                )
                val from = doubleArrayOf(
                    (minX - centerX) * fit - pivot[0],
                    (minYc - minY) * fit - pivot[1],
                    (minZ - centerZ) * fit - pivot[2],
                )
                val to = doubleArrayOf(
                    (maxX - centerX) * fit - pivot[0],
                    (maxY - minY) * fit - pivot[1],
                    (maxZ - centerZ) * fit - pivot[2],
                )
                cubes.add(
                    RigCube(
                        from = from,
                        to = to,
                        faceUvs = faceUvs,
                        rotation = cube.rotation.copyOf(),
                        pivot = localPivot,
                        mirror = cube.mirror,
                    ),
                )
                if (needsSeparateCube(cube)) {
                    val cubeFrom = doubleArrayOf(
                        from[0] - localPivot[0],
                        from[1] - localPivot[1],
                        from[2] - localPivot[2],
                    )
                    val cubeTo = doubleArrayOf(
                        to[0] - localPivot[0],
                        to[1] - localPivot[1],
                        to[2] - localPivot[2],
                    )
                    extraCubes.add(
                        RigExtraCube(
                            index = cubeIndex,
                            itemKey = "poke_${selected.bareModelPath}__cube_${boneSlug}_$cubeIndex",
                            from = cubeFrom,
                            to = cubeTo,
                            faceUvs = faceUvs,
                            rotation = cube.rotation.copyOf(),
                            pivot = localPivot.copyOf(),
                            mirror = cube.mirror,
                        ),
                    )
                } else {
                    hasRepresentableCube = true
                }
            }
            RigBone(
                name = bone.name,
                parent = bone.parent,
                pivot = pivot,
                rotation = bone.rotation.copyOf(),
                cubes = cubes,
                itemKey = if (hasRepresentableCube) {
                    "poke_${selected.bareModelPath}__bone_$boneSlug"
                } else {
                    null
                },
                extraCubes = extraCubes,
            )
        }
        if (bones.none { it.itemKey != null || it.extraCubes.isNotEmpty() }) return null
        val locators = mutableListOf<RigLocator>()
        for (bone in selected.geometry.bones) {
            if (bone.locators.isEmpty()) continue
            val bonePivot = doubleArrayOf(
                (bone.pivot[0] - centerX) * fit,
                (bone.pivot[1] - minY) * fit,
                (bone.pivot[2] - centerZ) * fit,
            )
            for (locator in bone.locators) {
                val absolute = doubleArrayOf(
                    (locator.position[0] - centerX) * fit,
                    (locator.position[1] - minY) * fit,
                    (locator.position[2] - centerZ) * fit,
                )
                locators.add(
                    RigLocator(
                        name = locator.name,
                        position = doubleArrayOf(
                            absolute[0] - bonePivot[0],
                            absolute[1] - bonePivot[1],
                            absolute[2] - bonePivot[2],
                        ),
                        bone = bone.name,
                    ),
                )
            }
        }
        return Rig(
            keyBase = selected.bareModelPath,
            staticItemKey = selected.definitionKey,
            height = selected.geometry.height,
            fit = fit,
            bones = bones,
            species = selected.species,
            locators = locators,
        )
    }

    /** Emits the converted models of every original Pokémon species through [emit]. */
    fun generateModels(emit: (String, ByteArray) -> Unit) {
        val neededRigs = selectableModelPaths
        for ((species, assets) in assetsBySpecies) {
            val baseTexture = assets.textures.firstOrNull { it.tokens.isEmpty() }
                ?: assets.textures.firstOrNull() ?: continue
            val defaultTextureId = textureId(baseTexture.baseEntry)
            val geometryBases = linkedSetOf<String>()
            val parsedGeometries = linkedMapOf<String, Geometry>()
            for (geo in assets.geometries) {
                val geometry = try {
                    parseGeometry(geo.entry)
                } catch (_: RuntimeException) {
                    null
                } ?: continue
                if (geometry.cubes.isEmpty()) continue
                geometryBases.add(geo.base)
                parsedGeometries[geo.base] = geometry
                val model = buildModelJson(geometry, defaultTextureId)
                emit(
                    "assets/$NAMESPACE/models/poke/${geo.base}.json",
                    model.toString().toByteArray(Charsets.UTF_8),
                )
            }
            val genderTokens = setOf("male", "female")
            val emittedBones = linkedSetOf<String>()
            for (geo in assets.geometries) {
                if (geo.base !in geometryBases) continue
                val geometry = parsedGeometries[geo.base] ?: continue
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
                    emitRigBones(
                        keyBase,
                        geometry,
                        textureId(texture.baseEntry),
                        emit,
                        emittedBones,
                        neededRigs.isEmpty() || keyBase in neededRigs,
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
                        emitRigBones(
                            shinyKey,
                            geometry,
                            textureId(texture.shinyEntry),
                            emit,
                            emittedBones,
                            neededRigs.isEmpty() || shinyKey in neededRigs,
                        )
                    }
                }
            }
        }
    }

    /**
     * Emits the per-bone item models and definitions used by the server-side
     * rig. Every cube-bearing bone of the original geometry becomes an item
     * model whose elements are the original cubes in bone-local space; the
     * client applies the animated bone transform sent by the server.
     *
     * Cubes whose rotation cannot be represented by one Java model element
     * (multiple rotation axes or more than 45 degrees) are emitted as separate
     * per-cube models and rendered by extra ItemDisplays with the full cube
     * rotation composed on the server.
     */
    private fun emitRigBones(
        keyBase: String,
        geometry: Geometry,
        textureId: String,
        emit: (String, ByteArray) -> Unit,
        emitted: MutableSet<String>,
        needed: Boolean = true,
    ) {
        if (!needed) return
        for (bone in geometry.bones) {
            if (bone.cubes.isEmpty()) continue
            val slug = safeId(bone.name)
            if (slug.isBlank()) continue
            var hasBoneModel = false
            bone.cubes.forEachIndexed { cubeIndex, cube ->
                val minX = min(cube.origin[0], cube.origin[0] + cube.size[0]) - cube.inflate
                val minY = min(cube.origin[1], cube.origin[1] + cube.size[1]) - cube.inflate
                val minZ = min(cube.origin[2], cube.origin[2] + cube.size[2]) - cube.inflate
                val maxX = max(cube.origin[0], cube.origin[0] + cube.size[0]) + cube.inflate
                val maxY = max(cube.origin[1], cube.origin[1] + cube.size[1]) + cube.inflate
                val maxZ = max(cube.origin[2], cube.origin[2] + cube.size[2]) + cube.inflate
                if (maxX - minX <= 1e-9 && maxY - minY <= 1e-9 && maxZ - minZ <= 1e-9) {
                    return@forEachIndexed
                }
                val faceUvs = faceUvs(cube, geometry.textureWidth, geometry.textureHeight)
                if (faceUvs.isEmpty()) return@forEachIndexed
                if (!needsSeparateCube(cube)) {
                    hasBoneModel = true
                    return@forEachIndexed
                }
                val path = "${keyBase}__cube_${slug}_$cubeIndex"
                if (!emitted.add(path)) return@forEachIndexed
                val model = buildExtraCubeModelJson(geometry, bone, cube, textureId)
                emit(
                    "assets/$NAMESPACE/models/poke/$path.json",
                    model.toString().toByteArray(Charsets.UTF_8),
                )
                emit(
                    "assets/$NAMESPACE/items/poke_$path.json",
                    definitionJson("$NAMESPACE:poke/$path").toByteArray(Charsets.UTF_8),
                )
            }
            if (!hasBoneModel) continue
            val path = "${keyBase}__bone_$slug"
            if (!emitted.add(path)) continue
            val model = buildBoneModelJson(geometry, bone, textureId)
            emit(
                "assets/$NAMESPACE/models/poke/$path.json",
                model.toString().toByteArray(Charsets.UTF_8),
            )
            emit(
                "assets/$NAMESPACE/items/poke_$path.json",
                definitionJson("$NAMESPACE:poke/$path").toByteArray(Charsets.UTF_8),
            )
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
        val bones = mutableListOf<Bone>()
        val bonesArray = geometry.getAsJsonArray("bones") ?: return null
        for (bone in bonesArray) {
            if (!bone.isJsonObject) continue
            val boneObj = bone.asJsonObject
            val boneName = boneObj.string("name") ?: "bone_${bones.size}"
            val parent = boneObj.string("parent")?.takeIf { it.isNotBlank() }
            val pivot = boneObj.doubleArray("pivot") ?: doubleArrayOf(0.0, 0.0, 0.0)
            val rotation = boneObj.doubleArray("rotation") ?: doubleArrayOf(0.0, 0.0, 0.0)
            val boneCubes = mutableListOf<RawCube>()
            val cubes = boneObj.getAsJsonArray("cubes")
            if (cubes != null) {
                for (cube in cubes) {
                    if (!cube.isJsonObject) continue
                    val obj = cube.asJsonObject
                    val origin = obj.doubleArray("origin") ?: continue
                    val size = obj.doubleArray("size") ?: continue
                    if (origin.size < 3 || size.size < 3) continue
                    val cubePivot = obj.doubleArray("pivot") ?: pivot.copyOf()
                    val cubeRotation = obj.doubleArray("rotation") ?: doubleArrayOf(0.0, 0.0, 0.0)
                    val raw = RawCube(
                        origin = origin,
                        size = size.map { it.coerceAtLeast(0.0) }.toDoubleArray(),
                        uv = obj.get("uv"),
                        rotation = cubeRotation,
                        pivot = cubePivot,
                        mirror = obj.bool("mirror") ?: false,
                        inflate = obj.double("inflate") ?: 0.0,
                    )
                    boneCubes.add(raw)
                    rawCubes.add(raw)
                }
            }
            val boneLocators = mutableListOf<RawLocator>()
            val locatorsJson = boneObj.get("locators")?.takeIf { it.isJsonObject }?.asJsonObject
            if (locatorsJson != null) {
                for ((locatorName, value) in locatorsJson.entrySet()) {
                    val position = when {
                        value.isJsonArray -> value.asJsonArray.takeIf { it.size() >= 3 }?.let { array ->
                            try {
                                doubleArrayOf(
                                    array[0].asDouble,
                                    array[1].asDouble,
                                    array[2].asDouble,
                                )
                            } catch (_: RuntimeException) {
                                null
                            }
                        }
                        value.isJsonObject -> value.asJsonObject.doubleArray("offset")
                        else -> null
                    } ?: continue
                    if (position.size >= 3) {
                        boneLocators.add(RawLocator(locatorName, position.copyOf(3)))
                    }
                }
            }
            bones.add(Bone(boneName, parent, pivot, rotation, boneCubes, boneLocators))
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
            val pivot = doubleArrayOf(
                (cube.pivot[0] - centerX) * scale,
                (cube.pivot[1] - minY) * scale,
                (cube.pivot[2] - centerZ) * scale,
            )
            Cube(from, to, faceUvs, cube.rotation.copyOf(), pivot, cube.mirror)
        }
        return Geometry(
            cubes = cubes,
            height = heightY * scale,
            bones = bones,
            textureWidth = texW,
            textureHeight = texH,
            centerX = centerX,
            minY = minY,
            centerZ = centerZ,
            fit = scale,
        )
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

    /** True when a Bedrock cube rotation cannot be represented by one Java element. */
    private fun needsSeparateCube(cube: RawCube): Boolean {
        var axes = 0
        var angle = 0.0
        for (axis in 0..2) {
            if (kotlin.math.abs(cube.rotation[axis]) > 1e-6) {
                axes++
                angle = cube.rotation[axis]
            }
        }
        if (axes > 1) return true
        return axes == 1 && kotlin.math.abs(angle) > 45.0 + 1e-6
    }

    /** Mirrors Bedrock/Javacube face UVs across the cube's X plane. */
    private fun mirroredFaceUvs(faceUvs: Map<String, DoubleArray>): Map<String, DoubleArray> {
        val result = linkedMapOf<String, DoubleArray>()
        for ((face, uv) in faceUvs) {
            when (face) {
                "east" -> result["east"] = (faceUvs["west"] ?: uv).copyOf()
                "west" -> result["west"] = (faceUvs["east"] ?: uv).copyOf()
                else -> result[face] = doubleArrayOf(uv[2], uv[1], uv[0], uv[3])
            }
        }
        return result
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
            val from = cube.from.copyOf()
            val to = cube.to.copyOf()
            var faceUvs = cube.faceUvs
            if (cube.mirror) {
                val pivotX = cube.pivot[0]
                val mirroredFrom = 2.0 * pivotX - to[0]
                val mirroredTo = 2.0 * pivotX - from[0]
                from[0] = mirroredFrom
                to[0] = mirroredTo
                faceUvs = mirroredFaceUvs(faceUvs)
            }
            val rotation = cube.rotation.copyOf()
            bakeQuarterTurns(from, to, cube.pivot, rotation)
            val element = JsonObject()
            element.add("from", numberArray(from))
            element.add("to", numberArray(to))
            addElementRotation(element, rotation, cube.pivot)
            val faces = JsonObject()
            for (face in FACES) {
                val uv = faceUvs[face] ?: continue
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

    /**
     * Java item model elements can only rotate around one axis by at most 45
     * degrees. Exact quarter-turn rotations are baked into the element bounds
     * (which stays axis aligned), the remaining non-representable static
     * rotations are approximated by the dominant axis clamped to the Java
     * limit. Rigged Pokémon render non-representable cube rotations exactly
     * through separate ItemDisplays instead.
     */
    private fun addElementRotation(element: JsonObject, rotation: DoubleArray, pivot: DoubleArray) {
        var axisIndex = -1
        var axisCount = 0
        var angle = 0.0
        for (axis in 0..2) {
            if (kotlin.math.abs(rotation[axis]) > 1e-6) {
                axisCount++
                axisIndex = axis
                if (kotlin.math.abs(rotation[axis]) > kotlin.math.abs(angle)) {
                    angle = rotation[axis]
                }
            }
        }
        if (axisCount == 0 || axisIndex < 0) return
        element.add("rotation", JsonObject().apply {
            add("origin", numberArray(pivot))
            addProperty("axis", listOf("x", "y", "z")[axisIndex])
            addProperty("angle", round(angle.coerceIn(-45.0, 45.0)))
        })
    }

    /**
     * Bakes rotations whose components are all multiples of 90 degrees into
     * the cube bounds. Such rotations keep the cuboid axis aligned, so the
     * result is exact and avoids the Java element rotation limit.
     */
    private fun bakeQuarterTurns(from: DoubleArray, to: DoubleArray, pivot: DoubleArray, rotation: DoubleArray) {
        var any = false
        for (axis in 0..2) {
            val angle = rotation[axis]
            if (kotlin.math.abs(angle) < 1e-6) continue
            val quarter = angle / 90.0
            if (kotlin.math.abs(quarter - Math.round(quarter)) > 1e-6) return
            any = true
        }
        if (!any) return
        val rx = rotation[0]
        val ry = rotation[1]
        val rz = rotation[2]
        val lower = doubleArrayOf(
            Double.POSITIVE_INFINITY,
            Double.POSITIVE_INFINITY,
            Double.POSITIVE_INFINITY,
        )
        val upper = doubleArrayOf(
            Double.NEGATIVE_INFINITY,
            Double.NEGATIVE_INFINITY,
            Double.NEGATIVE_INFINITY,
        )
        for (corner in 0 until 8) {
            val x = if ((corner and 1) == 0) from[0] else to[0]
            val y = if ((corner and 2) == 0) from[1] else to[1]
            val z = if ((corner and 4) == 0) from[2] else to[2]
            var vector = doubleArrayOf(x - pivot[0], y - pivot[1], z - pivot[2])
            vector = rotateQuarterTurn(vector, 0, rx)
            vector = rotateQuarterTurn(vector, 1, ry)
            vector = rotateQuarterTurn(vector, 2, rz)
            val wx = vector[0] + pivot[0]
            val wy = vector[1] + pivot[1]
            val wz = vector[2] + pivot[2]
            lower[0] = min(lower[0], wx)
            lower[1] = min(lower[1], wy)
            lower[2] = min(lower[2], wz)
            upper[0] = max(upper[0], wx)
            upper[1] = max(upper[1], wy)
            upper[2] = max(upper[2], wz)
        }
        for (axis in 0..2) {
            from[axis] = lower[axis]
            to[axis] = upper[axis]
            rotation[axis] = 0.0
        }
    }

    /** Rotates a vector around an axis by a multiple of 90 degrees (X then Y then Z). */
    private fun rotateQuarterTurn(vector: DoubleArray, axis: Int, degrees: Double): DoubleArray {
        val quarter = (((Math.round(degrees / 90.0) % 4L) + 4L) % 4L).toInt()
        if (quarter == 0) return vector
        val x = vector[0]
        val y = vector[1]
        val z = vector[2]
        return when (axis) {
            0 -> when (quarter) {
                1 -> doubleArrayOf(x, -z, y)
                2 -> doubleArrayOf(x, -y, -z)
                else -> doubleArrayOf(x, z, -y)
            }
            1 -> when (quarter) {
                1 -> doubleArrayOf(z, y, -x)
                2 -> doubleArrayOf(-x, y, -z)
                else -> doubleArrayOf(-z, y, x)
            }
            else -> when (quarter) {
                1 -> doubleArrayOf(-y, x, z)
                2 -> doubleArrayOf(-x, -y, z)
                else -> doubleArrayOf(y, -x, z)
            }
        }
    }

    /**
     * Per-bone item model: cubes are stored relative to the bone pivot in
     * normalized model units and keep their original per-cube rotation when it
     * can be represented by a Java model element (one axis, at most 45 degrees).
     * Mirrored cubes use mirrored geometry and UVs. Non-representable cubes
     * are emitted separately by [buildExtraCubeModelJson] and rendered by the
     * server-side rig with the full rotation matrix. Bone bind rotations and
     * animation transforms are applied by the server through the ItemDisplay
     * transformation.
     */
    private fun buildBoneModelJson(geometry: Geometry, bone: Bone, texture: String): JsonObject {
        val root = JsonObject()
        root.add("textures", JsonObject().apply {
            addProperty("layer0", texture)
            addProperty("particle", texture)
        })
        val fit = geometry.fit
        val pivot = doubleArrayOf(
            (bone.pivot[0] - geometry.centerX) * fit,
            (bone.pivot[1] - geometry.minY) * fit,
            (bone.pivot[2] - geometry.centerZ) * fit,
        )
        val elements = JsonArray()
        for (cube in bone.cubes) {
            if (needsSeparateCube(cube)) continue
            val minX = min(cube.origin[0], cube.origin[0] + cube.size[0]) - cube.inflate
            val minY = min(cube.origin[1], cube.origin[1] + cube.size[1]) - cube.inflate
            val minZ = min(cube.origin[2], cube.origin[2] + cube.size[2]) - cube.inflate
            val maxX = max(cube.origin[0], cube.origin[0] + cube.size[0]) + cube.inflate
            val maxY = max(cube.origin[1], cube.origin[1] + cube.size[1]) + cube.inflate
            val maxZ = max(cube.origin[2], cube.origin[2] + cube.size[2]) + cube.inflate
            val from = doubleArrayOf(
                (minX - geometry.centerX) * fit - pivot[0],
                (minY - geometry.minY) * fit - pivot[1],
                (minZ - geometry.centerZ) * fit - pivot[2],
            )
            val to = doubleArrayOf(
                (maxX - geometry.centerX) * fit - pivot[0],
                (maxY - geometry.minY) * fit - pivot[1],
                (maxZ - geometry.centerZ) * fit - pivot[2],
            )
            val localPivot = doubleArrayOf(
                (cube.pivot[0] - bone.pivot[0]) * fit,
                (cube.pivot[1] - bone.pivot[1]) * fit,
                (cube.pivot[2] - bone.pivot[2]) * fit,
            )
            var faceUvs = faceUvs(cube, geometry.textureWidth, geometry.textureHeight)
            if (faceUvs.isEmpty()) continue
            if (cube.mirror) {
                val pivotX = localPivot[0]
                val mirroredFrom = 2.0 * pivotX - to[0]
                val mirroredTo = 2.0 * pivotX - from[0]
                from[0] = mirroredFrom
                to[0] = mirroredTo
                faceUvs = mirroredFaceUvs(faceUvs)
            }
            val element = JsonObject()
            element.add("from", numberArray(from))
            element.add("to", numberArray(to))
            addElementRotation(element, cube.rotation, localPivot)
            val faces = JsonObject()
            for (face in FACES) {
                val uv = faceUvs[face] ?: continue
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

    /**
     * Per-cube model for a cube with a non-representable rotation. Geometry is
     * relative to the cube pivot; the server composes the cube pivot
     * translation and full three-axis cube rotation with the animated bone
     * matrix before sending the ItemDisplay transformation matrix.
     */
    private fun buildExtraCubeModelJson(
        geometry: Geometry,
        bone: Bone,
        cube: RawCube,
        texture: String,
    ): JsonObject {
        val root = JsonObject()
        root.add("textures", JsonObject().apply {
            addProperty("layer0", texture)
            addProperty("particle", texture)
        })
        val fit = geometry.fit
        val minX = min(cube.origin[0], cube.origin[0] + cube.size[0]) - cube.inflate
        val minY = min(cube.origin[1], cube.origin[1] + cube.size[1]) - cube.inflate
        val minZ = min(cube.origin[2], cube.origin[2] + cube.size[2]) - cube.inflate
        val maxX = max(cube.origin[0], cube.origin[0] + cube.size[0]) + cube.inflate
        val maxY = max(cube.origin[1], cube.origin[1] + cube.size[1]) + cube.inflate
        val maxZ = max(cube.origin[2], cube.origin[2] + cube.size[2]) + cube.inflate
        val cubePivot = doubleArrayOf(
            (cube.pivot[0] - geometry.centerX) * fit,
            (cube.pivot[1] - geometry.minY) * fit,
            (cube.pivot[2] - geometry.centerZ) * fit,
        )
        val from = doubleArrayOf(
            (minX - geometry.centerX) * fit - cubePivot[0],
            (minY - geometry.minY) * fit - cubePivot[1],
            (minZ - geometry.centerZ) * fit - cubePivot[2],
        )
        val to = doubleArrayOf(
            (maxX - geometry.centerX) * fit - cubePivot[0],
            (maxY - geometry.minY) * fit - cubePivot[1],
            (maxZ - geometry.centerZ) * fit - cubePivot[2],
        )
        var faceUvs = faceUvs(cube, geometry.textureWidth, geometry.textureHeight)
        if (cube.mirror) {
            val mirroredFrom = -to[0]
            val mirroredTo = -from[0]
            from[0] = mirroredFrom
            to[0] = mirroredTo
            faceUvs = mirroredFaceUvs(faceUvs)
        }
        val element = JsonObject()
        element.add("from", numberArray(from))
        element.add("to", numberArray(to))
        val faces = JsonObject()
        for (face in FACES) {
            val uv = faceUvs[face] ?: continue
            faces.add(face, JsonObject().apply {
                addProperty("texture", "#layer0")
                add("uv", numberArray(uv))
            })
        }
        if (faces.size() > 0) {
            element.add("faces", faces)
            root.add("elements", JsonArray().apply { add(element) })
        } else {
            root.add("elements", JsonArray())
        }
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

    private fun JsonObject.double(key: String): Double? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble

    private fun JsonObject.string(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun JsonObject.bool(key: String): Boolean? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
}
