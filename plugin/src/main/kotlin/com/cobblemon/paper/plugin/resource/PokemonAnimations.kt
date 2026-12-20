package com.cobblemon.paper.plugin.resource

import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.visual.AnimationClip
import com.cobblemon.paper.engine.visual.BedrockAnimation
import com.cobblemon.paper.engine.visual.BedrockPoser
import com.google.gson.JsonParser
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Loads the original Cobblemon animation clips and posers packaged in the JAR
 * at build time. Files are read from `data/cobblemon/animation-assets/...`
 * (indexed by `META-INF/cobblemon/paper/pokemon-animation-files.txt`) and
 * cached per species, form, gender and shininess.
 */
object PokemonAnimations {
    private const val INDEX_PATH = "META-INF/cobblemon/paper/pokemon-animation-files.txt"
    private const val RESOURCE_ROOT = "data/cobblemon/animation-assets/"
    private const val POSERS_PREFIX = "assets/cobblemon/bedrock/pokemon/posers/"
    private const val ANIMATIONS_PREFIX = "assets/cobblemon/bedrock/pokemon/animations/"

    class Loaded(
        val poser: BedrockPoser,
        val clips: Map<String, AnimationClip>,
    )

    private class Entry(val path: String, val dir: String, val base: String)

    private val genericTokens = setOf(
        "normal", "form", "bias", "region", "customized", "official", "default", "base",
        "standard", "male", "female", "genderless", "cobblemon", "gen1", "gen2", "gen3",
        "gen4", "gen5", "gen6", "gen7", "gen8", "gen9",
    )

    private val entries: List<String> by lazy {
        val stream = PokemonAnimations::class.java.classLoader.getResourceAsStream(INDEX_PATH)
            ?: return@lazy emptyList()
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.map { it.trim() }.filter { it.isNotEmpty() }.sorted().toList()
        }
    }

    private val posersByDir: Map<String, List<Entry>> by lazy {
        entries.mapNotNull { path ->
            if (!path.startsWith(POSERS_PREFIX) || !path.endsWith(".json")) return@mapNotNull null
            val rest = path.removePrefix(POSERS_PREFIX)
            val dir = rest.substringBefore('/')
            if (dir.isBlank() || dir == rest) return@mapNotNull null
            val base = rest.substringAfterLast('/').removeSuffix(".json").lowercase(Locale.ROOT)
            Entry(path, dir, base)
        }.groupBy { it.dir }
    }

    private val animationsByDir: Map<String, Map<String, Entry>> by lazy {
        val map = linkedMapOf<String, MutableMap<String, Entry>>()
        for (path in entries) {
            if (!path.startsWith(ANIMATIONS_PREFIX) || !path.endsWith(".animation.json")) continue
            val rest = path.removePrefix(ANIMATIONS_PREFIX)
            val dir = rest.substringBefore('/')
            if (dir.isBlank() || dir == rest) continue
            val base = rest.substringAfterLast('/').removeSuffix(".animation.json")
                .lowercase(Locale.ROOT)
            map.getOrPut(dir) { linkedMapOf() }.putIfAbsent(base, Entry(path, dir, base))
        }
        map
    }

    private val dirBySpecies: Map<String, String> by lazy {
        val map = linkedMapOf<String, String>()
        val dirs = (posersByDir.keys + animationsByDir.keys).sorted()
        for (dir in dirs) {
            val species = dir.substringAfter('_', dir).lowercase(Locale.ROOT)
            map.putIfAbsent(species, dir)
        }
        map
    }

    private val cache = ConcurrentHashMap<String, Loaded>()
    private val missing = ConcurrentHashMap.newKeySet<String>()

    fun indexSize(): Int = entries.size

    fun animationFileCount(): Int = entries.count { it.startsWith(ANIMATIONS_PREFIX) }

    fun poserFileCount(): Int = entries.count { it.startsWith(POSERS_PREFIX) }

    /**
     * Loads the original poser and all animation clips it references for a
     * Pokémon selection. Returns null when no original poser/animation exists.
     */
    fun load(
        speciesId: String,
        formName: String = "Normal",
        aspects: Set<String> = emptySet(),
        gender: Gender = Gender.GENDERLESS,
        shiny: Boolean = false,
    ): Loaded? {
        val species = speciesId.trim().lowercase(Locale.ROOT).substringAfter(':')
        val dir = dirBySpecies[species] ?: return null
        val wanted = formTokens(formName, aspects, gender, shiny)
        val poserKey = "$dir|${wanted.sorted().joinToString(",")}"
        cache[poserKey]?.let { return it }
        if (poserKey in missing) return null
        val poserEntry = selectPoser(dir, wanted)
        if (poserEntry == null) {
            missing.add(poserKey)
            return null
        }
        val poserJson = readJson(poserEntry.path) ?: run {
            missing.add(poserKey)
            return null
        }
        val poser = try {
            BedrockPoser.parse(poserJson)
        } catch (_: RuntimeException) {
            missing.add(poserKey)
            return null
        }
        val groups = linkedSetOf<String>()
        for (clipId in poser.allClipIds()) {
            if (!clipId.startsWith("animation.")) continue
            val group = clipId.removePrefix("animation.").substringBefore('.')
            if (group.isNotBlank()) groups.add(group)
        }
        val files = animationsByDir[dir].orEmpty()
        val selectedFiles = linkedSetOf<Entry>()
        for (group in groups) {
            files[group]?.let(selectedFiles::add)
        }
        if (selectedFiles.isEmpty()) {
            // Some posers reference clips whose group differs from the file
            // base (or have no poses): include the base and matching form files.
            files[species]?.let(selectedFiles::add)
            for ((base, entry) in files) {
                val relative = relativeTokens(base, species)
                if (relative.isEmpty() || relative.any { it in wanted }) selectedFiles.add(entry)
            }
        }
        val clips = linkedMapOf<String, AnimationClip>()
        for (entry in selectedFiles) {
            val json = readJson(entry.path) ?: continue
            try {
                clips.putAll(BedrockAnimation.parse(json))
            } catch (_: RuntimeException) {
                // One malformed animation file must not hide the other clips.
            }
        }
        if (clips.isEmpty()) {
            missing.add(poserKey)
            return null
        }
        return Loaded(poser, clips).also { cache[poserKey] = it }
    }

    private fun selectPoser(dir: String, wanted: Set<String>): Entry? {
        val candidates = posersByDir[dir].orEmpty()
        if (candidates.isEmpty()) return null
        var best: Entry? = null
        var bestScore = Int.MIN_VALUE
        for (entry in candidates) {
            val tokens = relativeTokens(entry.base, dir.substringAfter('_', dir))
            val wantedGender = wanted.any { it == "male" || it == "female" }
            var score = 0
            for (token in tokens) {
                when {
                    token in wanted -> score += 10
                    token == "male" || token == "female" -> if (!wantedGender) score -= 6 else score -= 1
                    else -> score -= 2
                }
            }
            if (wanted.isEmpty() && tokens.isEmpty()) score += 5
            if (tokens.isEmpty() && wanted.isNotEmpty()) score -= 1
            val current = best
            if (score > bestScore || (score == bestScore && current != null &&
                    (entry.base.length < current.base.length ||
                        (entry.base.length == current.base.length && entry.base < current.base)))
            ) {
                best = entry
                bestScore = score
            }
        }
        return best
    }

    private fun formTokens(
        formName: String,
        aspects: Set<String>,
        gender: Gender,
        shiny: Boolean,
    ): Set<String> {
        val result = linkedSetOf<String>()
        for (source in listOf(formName) + aspects) {
            for (token in normalTokens(source)) {
                if (token in genericTokens) continue
                result.add(alias(token))
            }
        }
        when (gender) {
            Gender.MALE -> result.add("male")
            Gender.FEMALE -> result.add("female")
            Gender.GENDERLESS -> {}
        }
        if (shiny) result.add("shiny")
        return result
    }

    private fun relativeTokens(base: String, species: String): List<String> {
        val parts = normalTokens(base)
        val speciesParts = normalTokens(species)
        val relative = if (parts.size >= speciesParts.size &&
            parts.subList(0, speciesParts.size) == speciesParts
        ) {
            parts.drop(speciesParts.size)
        } else {
            parts
        }
        return relative.map(::alias)
    }

    private fun normalTokens(value: String): List<String> =
        value.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .split('_')
            .filter { it.isNotEmpty() }

    private fun alias(token: String): String = when (token) {
        "alolan" -> "alola"
        "galarian" -> "galar"
        "hisuian" -> "hisui"
        "paldean" -> "paldea"
        "gigantamax" -> "gmax"
        else -> token
    }

    private fun readJson(path: String): com.google.gson.JsonObject? {
        val stream = PokemonAnimations::class.java.classLoader
            .getResourceAsStream(RESOURCE_ROOT + path) ?: return null
        return try {
            stream.bufferedReader(Charsets.UTF_8).use { reader ->
                JsonParser.parseReader(reader).asJsonObject
            }
        } catch (_: RuntimeException) {
            null
        }
    }
}
