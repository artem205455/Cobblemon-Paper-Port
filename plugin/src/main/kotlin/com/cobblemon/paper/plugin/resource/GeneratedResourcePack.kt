package com.cobblemon.paper.plugin.resource

import com.cobblemon.paper.engine.cooking.CookingRegistry
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.items.GameItems
import com.cobblemon.paper.engine.pokemon.Species
import com.cobblemon.paper.plugin.game.PokeballItems
import org.bukkit.NamespacedKey
import java.awt.Color
import java.awt.Graphics2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO

data class GeneratedPack(
    val path: Path,
    val sha1: String,
    val fileCount: Int,
    val items: List<String>,
)

/**
 * Normalized, immutable inputs for one resource pack build. Preparing this data
 * is separate from model generation, archive packing and publication so the
 * background service can do all heavy work without touching the server thread.
 */
data class PreparedPack(
    val output: Path,
    val itemIds: List<String>,
    val blockIds: List<String>,
    val useOriginal: Boolean,
)

/**
 * Builds the Cobblemon Paper resource pack. Original models, textures and
 * sounds copied into the plugin JAR at build time from the pinned Cobblemon
 * commit are included verbatim, and item model definitions point at the
 * original item/block models when one exists. Items without an original model
 * fall back to a code-generated 16x16 PNG icon and model; no Cobblemon assets
 * are committed to this repository.
 */
object GeneratedResourcePack {
    const val NAMESPACE = "cobblemonpaper"
    const val PACK_VERSION = 4
    private const val ORIGINAL_NAMESPACE = "cobblemon"
    private const val PACK_FORMAT = 75
    private const val ORIGINAL_INDEX_PATH = "META-INF/cobblemon/paper/original-asset-files.txt"
    private const val POKEMON_MODEL_INDEX_PATH = "META-INF/cobblemon/paper/pokemon-model-files.txt"
    private const val ORIGINAL_RESOURCE_ROOT = "data/cobblemon/port-assets/"
    private const val ORIGINAL_COMMIT = "5aba9a9c58f657037e336151589ef5fed2e11421"

    /**
     * 1.21.11 loads item model sprites from the dedicated `minecraft:items`
     * atlas. The vanilla file is replaced by this pack, so all vanilla sources
     * are repeated here and the original Cobblemon Pokémon, NPC, GUI wallpaper
     * and particle texture directories are added.
     */
    private val ITEM_ATLAS_JSON: String = """
        {
          "sources": [
            {
              "type": "minecraft:directory",
              "prefix": "item/",
              "source": "item"
            },
            {
              "type": "minecraft:paletted_permutations",
              "palette_key": "minecraft:trims/color_palettes/trim_palette",
              "permutations": {
                "amethyst": "minecraft:trims/color_palettes/amethyst",
                "copper": "minecraft:trims/color_palettes/copper",
                "copper_darker": "minecraft:trims/color_palettes/copper_darker",
                "diamond": "minecraft:trims/color_palettes/diamond",
                "diamond_darker": "minecraft:trims/color_palettes/diamond_darker",
                "emerald": "minecraft:trims/color_palettes/emerald",
                "gold": "minecraft:trims/color_palettes/gold",
                "gold_darker": "minecraft:trims/color_palettes/gold_darker",
                "iron": "minecraft:trims/color_palettes/iron",
                "iron_darker": "minecraft:trims/color_palettes/iron_darker",
                "lapis": "minecraft:trims/color_palettes/lapis",
                "netherite": "minecraft:trims/color_palettes/netherite",
                "netherite_darker": "minecraft:trims/color_palettes/netherite_darker",
                "quartz": "minecraft:trims/color_palettes/quartz",
                "redstone": "minecraft:trims/color_palettes/redstone",
                "resin": "minecraft:trims/color_palettes/resin"
              },
              "textures": [
                "minecraft:trims/items/helmet_trim",
                "minecraft:trims/items/chestplate_trim",
                "minecraft:trims/items/leggings_trim",
                "minecraft:trims/items/boots_trim"
              ]
            },
            {
              "type": "minecraft:directory",
              "prefix": "pokemon/",
              "source": "pokemon"
            },
            {
              "type": "minecraft:directory",
              "prefix": "npcs/",
              "source": "npcs"
            },
            {
              "type": "minecraft:directory",
              "prefix": "gui/pc/wallpaper/",
              "source": "gui/pc/wallpaper"
            },
            {
              "type": "minecraft:directory",
              "prefix": "particle/",
              "source": "particle"
            }
          ]
        }
    """.trimIndent()

    /** Machine block item ids and the vanilla block model each one uses as a fallback. */
    val BLOCK_MODELS: Map<String, String> = linkedMapOf(
        "pc" to "minecraft:block/ender_chest",
        "healing_machine" to "minecraft:block/blast_furnace",
        "pasture" to "minecraft:block/barrel",
        "tm_machine" to "minecraft:block/furnace",
        "campfire_pot" to "minecraft:block/campfire_off",
        "saccharine_leaves" to "minecraft:block/cherry_leaves",
        "saccharine_log" to "minecraft:block/oak_log",
        "saccharine_log_horizontal" to "minecraft:block/oak_log",
        "saccharine_log_slathered" to "minecraft:block/oak_log",
        "saccharine_log_slathered_0" to "minecraft:block/oak_log",
        "saccharine_log_slathered_1" to "minecraft:block/oak_log",
        "saccharine_log_slathered_2" to "minecraft:block/oak_log",
        "saccharine_log_slathered_3" to "minecraft:block/oak_log",
        "saccharine_log_slathered_4" to "minecraft:block/oak_log",
        "saccharine_log_slathered_5" to "minecraft:block/oak_log",
    )

    private val originalEntries: List<String> by lazy {
        val stream = GeneratedResourcePack::class.java.classLoader
            .getResourceAsStream(ORIGINAL_INDEX_PATH) ?: return@lazy emptyList()
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.map { it.trim() }.filter { it.isNotEmpty() }.sorted().toList()
        }
    }

    private val originalItemModels: Set<String> by lazy {
        val prefix = "assets/cobblemon/models/item/"
        originalEntries.mapNotNull { entry ->
            if (!entry.startsWith(prefix) || !entry.endsWith(".json")) return@mapNotNull null
            "cobblemon:item/" + entry.removePrefix(prefix).removeSuffix(".json")
        }.toSet()
    }

    private val originalBlockModels: Set<String> by lazy {
        val prefix = "assets/cobblemon/models/block/"
        originalEntries.mapNotNull { entry ->
            if (!entry.startsWith(prefix) || !entry.endsWith(".json")) return@mapNotNull null
            "cobblemon:block/" + entry.removePrefix(prefix).removeSuffix(".json")
        }.toSet()
    }

    /** True when the original Cobblemon assets were copied into the JAR at build time. */
    fun hasOriginalAssets(): Boolean = originalEntries.isNotEmpty()

    /** Entries copied from the original Cobblemon assets into the generated pack. */
    fun originalAssetEntries(): List<String> = originalEntries

    /** Original bedrock Pokémon geometry files copied into the JAR for model conversion. */
    fun pokemonModelEntries(): List<String> {
        val stream = GeneratedResourcePack::class.java.classLoader
            .getResourceAsStream(POKEMON_MODEL_INDEX_PATH) ?: return emptyList()
        return stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.map { it.trim() }.filter { it.isNotEmpty() }.sorted().toList()
        }
    }

    fun safeId(normalized: String): String =
        normalized.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9/._-]"), "_")

    /**
     * Item model definition key used with Paper's ItemMeta.setItemModel API.
     * The matching definition is generated at assets/cobblemonpaper/items/<id>.json.
     */
    fun modelKey(normalized: String): NamespacedKey =
        NamespacedKey(NAMESPACE, safeId(normalized))

    fun blockModelKey(blockId: String): NamespacedKey =
        NamespacedKey(NAMESPACE, "block_${safeId(blockId)}")

    /** Stable numeric custom_model_data value kept on Paper items for legacy clients. */
    fun modelDataId(normalized: String): Int {
        val hash = normalized.trim().lowercase(Locale.ROOT).hashCode() and 0x7FFFFFFF
        return if (hash == 0) 1 else hash
    }

    fun blockModelDataId(blockId: String): Int = modelDataId("block_$blockId")

    private val MEDICINE_IDS = listOf(
        "potion", "super_potion", "hyper_potion", "max_potion", "full_restore",
        "antidote", "awakening", "burn_heal", "ice_heal", "paralyze_heal", "full_heal",
        "heal_powder", "revive", "max_revive", "revival_herb", "energy_root",
        "remedy", "fine_remedy", "superb_remedy", "ether", "max_ether", "elixir", "max_elixir",
        "rare_candy", "exp_candy_xs", "exp_candy_s", "exp_candy_m", "exp_candy_l", "exp_candy_xl",
        "hp_up", "protein", "iron", "calcium", "zinc", "carbos",
        "health_feather", "muscle_feather", "resist_feather", "genius_feather", "clever_feather", "swift_feather",
        "health_mochi", "muscle_mochi", "resist_mochi", "genius_mochi", "clever_mochi", "swift_mochi",
        "medicinal_brew", "medicinal_leek",
    )

    private val spawnEggs: List<Pair<Species, String>> by lazy {
        try {
            SpeciesRegistry.loadFromClasspath().all()
                .asSequence()
                .filter { it.implemented && it.nationalPokedexNumber > 0 }
                .sortedBy { it.nationalPokedexNumber }
                .map { species -> species to ("spawn_egg_" + safeId(species.id.path)) }
                .toList()
        } catch (_: RuntimeException) {
            emptyList()
        }
    }

    /** Item ids of every implemented Pokémon spawn egg in Pokédex order. */
    fun spawnEggItemIds(): List<String> = spawnEggs.map { it.second }

    /**
     * Generates the pack at [output] for all original TMs, berries, fossils,
     * poke rods and medicines. Returns the file hash and entry count so a
     * server owner can place it behind the URLs in [com.cobblemon.paper.plugin.config.ResourcePackSettings].
     */
    fun generate(output: Path, extraItems: Collection<String> = emptyList()): GeneratedPack =
        generateForItems(output, collectItemIds(extraItems), BLOCK_MODELS.keys)

    /** Prepares all normalized inputs for a pack build without touching the ZIP. */
    fun prepare(output: Path, extraItems: Collection<String> = emptyList()): PreparedPack =
        prepareForItems(output, collectItemIds(extraItems), BLOCK_MODELS.keys)

    fun prepareForItems(
        output: Path,
        itemIds: Collection<String>,
        blockIds: Collection<String> = emptyList(),
        includeOriginalAssets: Boolean = true,
    ): PreparedPack = PreparedPack(
        output = output,
        itemIds = itemIds.map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct(),
        blockIds = blockIds.map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct(),
        useOriginal = includeOriginalAssets && originalEntries.isNotEmpty(),
    )

    /** All generated item ids for the current original game data and [extraItems]. */
    fun collectItemIds(extraItems: Collection<String> = emptyList()): List<String> {
        val itemIds = linkedSetOf<String>()
        GameItems.tms.all().forEach { tm ->
            itemIds.add("tm_${tm.movePath}")
            // TM Machine crafting ingredients are handed out as Paper items too.
            tm.recipe.forEach { entry -> itemIds.add(entry.item.path) }
        }
        GameItems.berries.all().forEach { berry ->
            itemIds.add(berry.id.path)
        }
        GameItems.fossils.all().forEach { fossil ->
            itemIds.add(fossil.id.path)
        }
        GameItems.pokeRods.all().forEach { rod ->
            itemIds.add(rod.id.path)
        }
        itemIds.addAll(MEDICINE_IDS)
        itemIds.add("blank_tm")
        // Poké Ball item models/definitions: the original Cobblemon item models
        // and textures are copied into the pack, so vanilla clients resolve the
        // real Poké Ball models instead of missing model placeholders.
        itemIds.addAll(PokeballItems.BALLS.keys)
        try {
            CookingRegistry.loadFromClasspath(GameItems.berries.all()).recipes.forEach { recipe ->
                if (recipe.result.namespace == ORIGINAL_NAMESPACE) itemIds.add(recipe.result.path)
            }
        } catch (_: RuntimeException) {
            // The item list still covers the static game items when cooking data is absent.
        }
        itemIds.addAll(
            extraItems.map { it.trim().lowercase(Locale.ROOT).removePrefix("cobblemon:").replace(':', '_') },
        )
        itemIds.addAll(spawnEggItemIds())
        return itemIds.map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    /**
     * Identifies the pack contents so the built-in host can reuse an existing
     * ZIP across /pokemon reload and server restarts without regenerating it.
     */
    fun fingerprint(prepared: PreparedPack): String =
        fingerprintForItems(prepared.itemIds, prepared.blockIds)

    fun fingerprint(extraItems: Collection<String> = emptyList()): String =
        fingerprintForItems(collectItemIds(extraItems), BLOCK_MODELS.keys)

    private fun fingerprintForItems(
        itemIds: Collection<String>,
        blockIds: Collection<String>,
    ): String {
        val payload = "v$PACK_VERSION|$ORIGINAL_COMMIT|" +
            blockIds.sorted().joinToString(",") + "|" +
            itemIds.map { it.trim().lowercase(Locale.ROOT) }
                .filter { it.isNotEmpty() }
                .distinct()
                .sorted()
                .joinToString(",")
        val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun generateForItems(
        output: Path,
        itemIds: Collection<String>,
        blockIds: Collection<String> = emptyList(),
        includeOriginalAssets: Boolean = true,
        progress: ((Int) -> Unit)? = null,
        cancelled: (() -> Boolean)? = null,
    ): GeneratedPack = generatePrepared(
        prepareForItems(output, itemIds, blockIds, includeOriginalAssets),
        progress,
        cancelled,
    )

    fun generatePrepared(
        prepared: PreparedPack,
        progress: ((Int) -> Unit)? = null,
        cancelled: (() -> Boolean)? = null,
    ): GeneratedPack {
        val output = prepared.output
        val target = output.toAbsolutePath().normalize()
        val parent = target.parent
            ?: throw IllegalArgumentException("Resource pack output has no parent directory: $output")
        Files.createDirectories(parent)
        val temp = parent.resolve(".${target.fileName}.${UUID.randomUUID()}.tmp")
        val useOriginal = prepared.useOriginal
        var fileCount = 0
        var published = false

        fun checkCancelled() {
            if (cancelled?.invoke() == true) {
                throw CancellationException("Resource pack generation cancelled")
            }
        }

        try {
            checkCancelled()
            Files.newOutputStream(temp).use { stream ->
                ZipOutputStream(stream).use { zip ->
                    // PNGs are already compressed; fastest deflate keeps pack
                    // generation short while still compressing JSON.
                    zip.setLevel(java.util.zip.Deflater.BEST_SPEED)
                    fun report(files: Int) {
                        if (progress != null && (files == 0 || files % 4096 == 0)) progress(files)
                    }
                    fun put(name: String, bytes: ByteArray) {
                        checkCancelled()
                        zip.putNextEntry(ZipEntry(name).apply { time = 0L })
                        zip.write(bytes)
                        zip.closeEntry()
                        fileCount++
                        report(fileCount)
                    }
                    fun putResource(name: String) {
                        checkCancelled()
                        val resource = GeneratedResourcePack::class.java.classLoader
                            .getResourceAsStream(ORIGINAL_RESOURCE_ROOT + name) ?: return
                        zip.putNextEntry(ZipEntry(name).apply { time = 0L })
                        resource.use { input ->
                            val buffer = ByteArray(8192)
                            while (true) {
                                checkCancelled()
                                val read = input.read(buffer)
                                if (read < 0) break
                                zip.write(buffer, 0, read)
                            }
                        }
                        zip.closeEntry()
                        fileCount++
                        report(fileCount)
                    }
                    put(
                        "pack.mcmeta",
                        ("""{"pack":{"min_format":$PACK_FORMAT,"max_format":$PACK_FORMAT,""" +
                            """"description":"Cobblemon Paper Port generated item pack"}}"""
                            ).toByteArray(Charsets.UTF_8),
                    )
                    if (useOriginal) {
                        put(
                            "assets/minecraft/atlases/items.json",
                            ITEM_ATLAS_JSON.toByteArray(Charsets.UTF_8),
                        )
                    }
                    if (useOriginal) {
                        // Stream original assets straight from the JAR into the
                        // ZIP so the full 100+ MB pack never sits in memory twice.
                        for (entry in originalEntries) putResource(entry)
                        PokemonModels.generateModels { name, bytes -> put(name, bytes) }
                        PokemonModels.generateNpcModels { name, bytes -> put(name, bytes) }
                        ParticlePackModels.generate { name, bytes -> put(name, bytes) }
                        generateWallpaperModels { name, bytes -> put(name, bytes) }
                        put(
                            "COBBLEMON_PAPER_PORT_NOTICE.txt",
                            (
                                "Cobblemon Paper Port resource pack\n" +
                                    "Models, textures and sounds are copied at build time from the original\n" +
                                    "Cobblemon repository at commit $ORIGINAL_COMMIT\n" +
                                    "(https://gitlab.com/cable-mc/cobblemon/-/commit/$ORIGINAL_COMMIT).\n" +
                                    "Cobblemon code is licensed under MPL-2.0; individual model and animation\n" +
                                    "directories can carry their own license files (see THIRD_PARTY_NOTICES.md).\n"
                                ).toByteArray(Charsets.UTF_8),
                        )
                    }
                    for (item in prepared.itemIds) {
                        val safe = safeId(item)
                        val originalModel = if (useOriginal) originalModelForItem(item) else null
                        val modelId = originalModel ?: "$NAMESPACE:item/$safe"
                        // 1.21.4+ item model definition referenced by ItemMeta#setItemModel.
                        val definition = """{"model":{"type":"minecraft:model","model":"$modelId"}}"""
                        put("assets/$NAMESPACE/items/$safe.json", definition.toByteArray(Charsets.UTF_8))
                        if (originalModel == null) {
                            val model = """{"parent":"minecraft:item/generated","textures":{"layer0":"$NAMESPACE:item/$safe"}}"""
                            put("assets/$NAMESPACE/models/item/$safe.json", model.toByteArray(Charsets.UTF_8))
                            val texture = if (item.startsWith(SPAWN_EGG_PREFIX)) {
                                spawnEggPng(item.removePrefix(SPAWN_EGG_PREFIX))
                            } else {
                                png(icon(safe))
                            }
                            put("assets/$NAMESPACE/textures/item/$safe.png", texture)
                        }
                    }
                    for (block in prepared.blockIds) {
                        val safe = safeId(block)
                        val originalModel = if (useOriginal) originalModelForBlock(block) else null
                        val parentModel = BLOCK_MODELS[block]
                        if (originalModel == null && parentModel == null) continue
                        val modelId = originalModel ?: "$NAMESPACE:item/block_$safe"
                        put(
                            "assets/$NAMESPACE/items/block_$safe.json",
                            """{"model":{"type":"minecraft:model","model":"$modelId"}}""".toByteArray(Charsets.UTF_8),
                        )
                        if (originalModel == null && parentModel != null) {
                            put(
                                "assets/$NAMESPACE/models/item/block_$safe.json",
                                """{"parent":"$parentModel"}""".toByteArray(Charsets.UTF_8),
                            )
                        }
                    }
                }
            }
            checkCancelled()
            val digest = MessageDigest.getInstance("SHA-1")
            Files.newInputStream(temp).use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            val sha1 = digest.digest().joinToString("") { "%02x".format(it) }
            checkCancelled()
            // Publish the fully written ZIP atomically; a cancelled or failed
            // build never replaces the previous archive and never leaves a
            // partial file at the served path.
            moveResourcePackAtomically(temp, target)
            published = true
            progress?.invoke(fileCount)
            return GeneratedPack(output, sha1, fileCount, prepared.itemIds)
        } finally {
            if (!published) {
                try {
                    Files.deleteIfExists(temp)
                } catch (_: Exception) {
                    // Best effort cleanup of an unpublished staging file.
                }
            }
        }
    }

    private const val WALLPAPER_PREFIX = "assets/cobblemon/textures/gui/pc/wallpaper/"

    private fun generateWallpaperModels(emit: (String, ByteArray) -> Unit) {
        for (entry in originalEntries) {
            if (!entry.startsWith(WALLPAPER_PREFIX) || !entry.endsWith(".png")) continue
            val relative = entry.removePrefix(WALLPAPER_PREFIX).removeSuffix(".png")
            val key = "wallpaper_${safeId(relative.replace('/', '_'))}"
            val model = """{"parent":"minecraft:item/generated","textures":{"layer0":"cobblemon:gui/pc/wallpaper/$relative"}}"""
            emit("assets/$NAMESPACE/models/item/$key.json", model.toByteArray(Charsets.UTF_8))
            emit(
                "assets/$NAMESPACE/items/$key.json",
                """{"model":{"type":"minecraft:model","model":"$NAMESPACE:item/$key"}}"""
                    .toByteArray(Charsets.UTF_8),
            )
        }
    }

    /**
     * Item model definition key showing the original wallpaper texture for a
     * box wallpaper name, or null when no original texture matches.
     */
    fun wallpaperModelKey(wallpaper: String): String? {
        val tokens = wallpaper.lowercase(Locale.ROOT)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() }
            .map { when (it) {
                "water" -> "ocean"
                "default" -> "basic"
                else -> it
            } }
        val candidates = originalEntries.mapNotNull { entry ->
            if (!entry.startsWith(WALLPAPER_PREFIX) || !entry.endsWith(".png")) return@mapNotNull null
            val relative = entry.removePrefix(WALLPAPER_PREFIX).removeSuffix(".png")
            val key = "wallpaper_${safeId(relative.replace('/', '_'))}"
            val keyTokens = safeId(relative).split('_').toSet()
            val score = tokens.count { it in keyTokens } +
                if (wallpaper.equals("default", ignoreCase = true) &&
                    relative.endsWith("wallpaper_basic_01")
                ) 2 else 0
            if (score <= 0) null else Triple(score, relative.length, key)
        }
        return candidates.maxWithOrNull(
            compareBy<Triple<Int, Int, String>> { it.first }
                .thenBy { -it.second }
                .thenBy { it.third },
        )?.third
    }

    /** Original item model id for an item id, or null when no original model exists. */
    fun originalModelForItem(itemId: String): String? {
        if (originalItemModels.isEmpty()) return null
        if (itemId.startsWith("tm_")) {
            val movePath = itemId.removePrefix("tm_")
            val tm = GameItems.tms.all().firstOrNull { it.movePath == movePath }
            val candidates = buildList {
                if (tm != null) add("cobblemon:item/tm/${tm.type.path}_tm")
                add("cobblemon:item/tm/tm")
            }
            return candidates.firstOrNull { it in originalItemModels }
        }
        val direct = "cobblemon:item/${safeId(itemId)}"
        return direct.takeIf { it in originalItemModels }
    }

    /** Original block item model id for a machine block, or null when none exists. */
    fun originalModelForBlock(blockId: String): String? {
        if (originalBlockModels.isEmpty()) return null
        val candidates = when (blockId) {
            "pc" -> listOf("block/pc", "block/pc_bottom")
            "healing_machine" -> listOf("block/healing_machine_0", "block/healing_machine")
            "pasture" -> listOf("block/pasture", "block/pasture_bottom", "block/pasture_top_off")
            "tm_machine" -> listOf("block/tm_machine", "block/tm_machine_empty")
            "campfire_pot" -> listOf("block/campfire_pot")
            "saccharine_log" -> listOf("block/saccharine_log", "block/saccharine_log_horizontal")
            "saccharine_log_horizontal" -> listOf("block/saccharine_log_horizontal", "block/saccharine_log")
            "saccharine_log_slathered" -> listOf(
                "block/saccharine_log_slathered_0",
                "block/saccharine_log_slathered_1",
                "block/saccharine_log_slathered_2",
                "block/saccharine_log_slathered_3",
                "block/saccharine_log_slathered_4",
                "block/saccharine_log_slathered_5",
            )
            else -> listOf("block/${safeId(blockId)}")
        }
        return candidates.firstOrNull { "cobblemon:$it" in originalBlockModels }?.let { "cobblemon:$it" }
    }

    private const val SPAWN_EGG_PREFIX = "spawn_egg_"

    /**
     * Minimalist 16x16 Minecraft-style spawn egg: blocky egg/cube silhouette,
     * one primary type colour, a secondary type spot and a small highlight.
     * The original repository has no spawn egg textures, so these are drawn
     * deterministically from the original species types.
     */
    private fun spawnEggPng(speciesId: String): ByteArray {
        val species = spawnEggs.firstOrNull { it.second == "$SPAWN_EGG_PREFIX$speciesId" }?.first
        val base = typeColor(species?.primaryType?.path)
        val accent = species?.secondaryType?.let { typeColor(it.path) } ?: darken(base, 0.62F)
        val outline = darken(base, 0.38F)
        val highlight = lighten(base, 0.72F)
        val image = BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
        val g: Graphics2D = image.createGraphics()
        g.color = Color(0, 0, 0, 0)
        g.fillRect(0, 0, 16, 16)
        // Blocky egg/cube silhouette (16x16 pixels, no anti-aliasing).
        g.color = outline
        g.fillRect(5, 2, 6, 2)
        g.fillRect(4, 4, 8, 8)
        g.fillRect(5, 12, 6, 2)
        g.color = base
        g.fillRect(5, 3, 6, 1)
        g.fillRect(4, 4, 8, 7)
        g.fillRect(5, 11, 6, 2)
        // Simple secondary-type spots, like the original spawn-egg markings.
        g.color = accent
        g.fillRect(5, 6, 2, 2)
        g.fillRect(9, 9, 2, 2)
        g.fillRect(8, 4, 2, 1)
        g.color = highlight
        g.fillRect(6, 4, 2, 1)
        g.fillRect(5, 5, 1, 1)
        g.dispose()
        return png(image)
    }

    private fun typeColor(type: String?): Color = when (type?.lowercase(Locale.ROOT)) {
        "fire" -> Color(232, 86, 52)
        "water" -> Color(72, 140, 232)
        "electric" -> Color(238, 196, 48)
        "grass" -> Color(96, 178, 78)
        "ice" -> Color(128, 214, 224)
        "fighting" -> Color(196, 68, 52)
        "poison" -> Color(156, 72, 184)
        "ground" -> Color(204, 166, 96)
        "flying" -> Color(150, 166, 228)
        "psychic" -> Color(236, 96, 136)
        "bug" -> Color(158, 176, 56)
        "rock" -> Color(176, 152, 88)
        "ghost" -> Color(104, 88, 168)
        "dragon" -> Color(112, 72, 208)
        "dark" -> Color(96, 80, 72)
        "steel" -> Color(164, 172, 184)
        "fairy" -> Color(236, 156, 196)
        "stellar" -> Color(196, 144, 220)
        else -> Color(168, 168, 168)
    }

    private fun darken(color: Color, factor: Float): Color =
        Color(
            (color.red * factor).toInt().coerceIn(0, 255),
            (color.green * factor).toInt().coerceIn(0, 255),
            (color.blue * factor).toInt().coerceIn(0, 255),
        )

    private fun lighten(color: Color, factor: Float): Color =
        Color(
            (color.red + (255 - color.red) * factor).toInt().coerceIn(0, 255),
            (color.green + (255 - color.green) * factor).toInt().coerceIn(0, 255),
            (color.blue + (255 - color.blue) * factor).toInt().coerceIn(0, 255),
        )

    private fun png(image: BufferedImage): ByteArray {
        val buffer = ByteArrayOutputStream()
        ImageIO.write(image, "png", buffer)
        return buffer.toByteArray()
    }

    private enum class Category { BERRY, TM, FOSSIL, ROD, MEDICINE, OTHER }

    private fun categoryOf(id: String): Category = when {
        id.startsWith("tm_") -> Category.TM
        id.contains("berry") -> Category.BERRY
        id.contains("fossil") -> Category.FOSSIL
        id.contains("rod") -> Category.ROD
        id.contains("potion") || id.contains("heal") || id.contains("revive") ||
            id.contains("ether") || id.contains("elixir") || id.contains("candy") ||
            id.contains("mint") || id.contains("feather") || id.contains("mochi") ||
            id in setOf("hp_up", "protein", "iron", "calcium", "zinc", "carbos") -> Category.MEDICINE
        else -> Category.OTHER
    }

    private fun icon(id: String): BufferedImage {
        val image = BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
        val g: Graphics2D = image.createGraphics()
        val hash = id.hashCode()
        val hue = ((hash and 0x7FFFFFFF) % 360) / 360.0
        val base = Color.getHSBColor(hue.toFloat(), 0.62F, 0.86F)
        val dark = Color.getHSBColor(hue.toFloat(), 0.72F, 0.48F)
        val light = Color.getHSBColor(hue.toFloat(), 0.25F, 0.96F)
        g.color = Color(0, 0, 0, 0)
        g.fillRect(0, 0, 16, 16)
        when (categoryOf(id)) {
            Category.BERRY -> {
                g.color = dark
                g.fillOval(2, 3, 12, 12)
                g.color = base
                g.fillOval(3, 4, 10, 10)
                g.color = light
                g.fillRect(5, 5, 2, 2)
                g.color = Color(46, 120, 48)
                g.fillRect(7, 1, 2, 3)
            }
            Category.TM -> {
                g.color = Color(38, 46, 62)
                g.fillRoundRect(1, 2, 14, 12, 4, 4)
                g.color = base
                g.fillOval(4, 4, 8, 8)
                g.color = light
                g.fillRect(7, 5, 2, 6)
                g.fillRect(5, 7, 6, 2)
            }
            Category.FOSSIL -> {
                g.color = Color(120, 96, 64)
                g.fillRect(2, 4, 12, 9)
                g.color = Color(226, 206, 160)
                g.fillRect(3, 5, 10, 7)
                g.color = dark
                g.fillRect(5, 6, 6, 2)
                g.fillRect(5, 9, 4, 2)
                g.fillRect(10, 8, 2, 2)
            }
            Category.ROD -> {
                g.color = Color(88, 58, 32)
                g.fillRect(3, 10, 2, 4)
                g.fillRect(5, 8, 2, 2)
                g.fillRect(7, 6, 2, 2)
                g.fillRect(9, 4, 2, 2)
                g.fillRect(11, 2, 2, 2)
                g.color = base
                g.fillRect(12, 2, 2, 2)
                g.fillRect(8, 8, 2, 2)
            }
            Category.MEDICINE -> {
                g.color = Color(226, 232, 240)
                g.fillRect(6, 1, 4, 3)
                g.color = base
                g.fillRoundRect(4, 4, 8, 10, 3, 3)
                g.color = light
                g.fillRect(5, 5, 2, 3)
                g.color = dark
                g.fillRect(4, 11, 8, 1)
            }
            Category.OTHER -> {
                g.color = dark
                g.fillRect(2, 2, 12, 12)
                g.color = base
                g.fillRect(3, 3, 10, 10)
                g.color = light
                g.fillRect(5, 5, 2, 2)
            }
        }
        g.dispose()
        return image
    }
}

/** Replaces [target] only after [source] is completely written and closed. */
internal fun moveResourcePackAtomically(source: Path, target: Path) {
    try {
        Files.move(
            source,
            target,
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    } catch (_: AtomicMoveNotSupportedException) {
        Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
    }
}
