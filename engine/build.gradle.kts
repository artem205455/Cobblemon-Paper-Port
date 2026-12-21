import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.TaskProvider
import java.io.File

plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.gson)
    // GraalJS is compiled against in the isolated runtime class, loaded at
    // runtime from the plugin's plugins/Cobblemon/graaljs folder (or the test
    // classpath in unit tests) by GraalVmRuntimeLoader.
    compileOnly(libs.graal.polyglot)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.graal.polyglot)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.graal.js.language)
    testRuntimeOnly(libs.graal.truffle.runtime)
    testRuntimeOnly(libs.graal.regex)
    testRuntimeOnly(libs.graal.icu4j)
}

val originalResources = rootProject.file("../cobblemon-main/common/src/main/resources")
val originalData = originalResources.resolve("data/cobblemon")
val originalAssets = originalResources.resolve("assets/cobblemon")
val generatedGameDataDir = layout.buildDirectory.dir("generated/original-game-data").get().asFile
val generatedIndexDir = layout.buildDirectory.dir("generated/game-data-index").get().asFile
val originalSpecies = originalData.resolve("species")
val generatedSpeciesIndexDir = layout.buildDirectory.dir("generated/species-index").get().asFile
val generatedOriginalAssetIndexDir = layout.buildDirectory.dir("generated/original-asset-index").get().asFile
val generatedPokemonModelIndexDir = layout.buildDirectory.dir("generated/pokemon-model-index").get().asFile
val generatedPokemonParticleIndexDir = layout.buildDirectory.dir("generated/pokemon-particle-index").get().asFile

require(originalSpecies.isDirectory) {
    "Cobblemon source resources not found at ${originalSpecies.absolutePath}. " +
        "Run the build from a workspace that contains cobblemon-main as a sibling of cobblemon-paper."
}

val copiedAssetDirectories = listOf(
    "models/item",
    "models/block",
    "textures/item",
    "textures/block",
    "sounds",
    "textures/pokemon",
    "textures/npcs",
    "textures/particle",
    "textures/gui/pc/wallpaper",
)
// Original Snowstorm particle JSON is copied into the JAR for server-side
// parsing; the textures are streamed into the Resource Pack.
val copiedParticleDirectories = listOf("bedrock/particles")
// Server-side original animation data (animation clips and posers/controllers).
// These are read from the JAR to animate the converted models; they are not
// streamed into the client resource pack verbatim.
val copiedAnimationDirectories = listOf(
    "bedrock/pokemon/animations",
    "bedrock/pokemon/posers",
)
// Bedrock geometry is copied into the JAR for conversion to Java models, but is
// not placed in the resource pack itself.
val convertedAssetDirectories = listOf("bedrock/pokemon/models", "bedrock/npcs/models")
val copiedAssetFiles = listOf("sounds.json")

val copiedDataDirectories = listOf(
    "species" to "data/cobblemon/species",
    "dexes" to "data/cobblemon/dexes",
    "dex_entries" to "data/cobblemon/dex_entries",
    "spawn_pool_world" to "data/cobblemon/spawn_pool_world",
    "spawn_detail_presets" to "data/cobblemon/spawn_detail_presets",
    "spawning" to "data/cobblemon/spawning",
    "tms" to "data/cobblemon/tms",
    "berries" to "data/cobblemon/berries",
    "fossils" to "data/cobblemon/fossils",
    "pokerods" to "data/cobblemon/pokerods",
    "mechanics" to "data/cobblemon/mechanics",
    "npcs" to "data/cobblemon/npcs",
    "npc_presets" to "data/cobblemon/npc_presets",
    "tags" to "data/cobblemon/tags",
    "ride_settings" to "data/cobblemon/ride_settings",
    "seasonings" to "data/cobblemon/seasonings",
    "recipe/campfire_pot" to "data/cobblemon/recipe/campfire_pot",
    "action_effects" to "data/cobblemon/action_effects",
    "behaviours" to "data/cobblemon/behaviours",
    "molang" to "data/cobblemon/molang",
    "species_features" to "data/cobblemon/species_features",
    "species_feature_assignments" to "data/cobblemon/species_feature_assignments",
    "global_species_features" to "data/cobblemon/global_species_features",
)
val copiedDataFiles = listOf("showdown.zip", "showdown.json")

copiedDataDirectories.map { it.first }.forEach { directory ->
    require(originalData.resolve(directory).isDirectory) {
        "Original Cobblemon data directory '$directory' not found at " +
            "${originalData.resolve(directory).absolutePath}. " +
            "Fetch the game data at the pinned commit before building."
    }
}
copiedDataFiles.forEach { file ->
    require(originalData.resolve(file).isFile) {
        "Original Cobblemon data file '$file' not found at " +
            "${originalData.resolve(file).absolutePath}. " +
            "Fetch the game data at the pinned commit before building."
    }
}
copiedAssetDirectories.forEach { directory ->
    require(originalAssets.resolve(directory).isDirectory) {
        "Original Cobblemon asset directory '$directory' not found at " +
            "${originalAssets.resolve(directory).absolutePath}. " +
            "Fetch the original assets at the pinned commit before building."
    }
}
copiedAssetFiles.forEach { file ->
    require(originalAssets.resolve(file).isFile) {
        "Original Cobblemon asset file '$file' not found at " +
            "${originalAssets.resolve(file).absolutePath}. " +
            "Fetch the original assets at the pinned commit before building."
    }
}
copiedAnimationDirectories.forEach { directory ->
    require(originalAssets.resolve(directory).isDirectory) {
        "Original Cobblemon animation directory '$directory' not found at " +
            "${originalAssets.resolve(directory).absolutePath}. " +
            "Fetch the original assets at the pinned commit before building."
    }
}
copiedParticleDirectories.forEach { directory ->
    require(originalAssets.resolve(directory).isDirectory) {
        "Original Cobblemon particle directory '$directory' not found at " +
            "${originalAssets.resolve(directory).absolutePath}. " +
            "Fetch the original assets at the pinned commit before building."
    }
}
convertedAssetDirectories.forEach { directory ->
    require(originalAssets.resolve(directory).isDirectory) {
        "Original Cobblemon asset directory '$directory' not found at " +
            "${originalAssets.resolve(directory).absolutePath}. " +
            "Fetch the original assets at the pinned commit before building."
    }
}

val copyOriginalGameData by tasks.registering(Sync::class) {
    group = "cobblemon"
    description = "Copies the original Cobblemon game data into the generated resources."
    copiedDataDirectories.forEach { (source, destination) ->
        from(originalData.resolve(source)) {
            into(destination)
        }
    }
    copiedDataFiles.forEach { file ->
        from(originalData.resolve(file)) {
            into("data/cobblemon")
        }
    }
    copiedAssetDirectories.forEach { directory ->
        from(originalAssets.resolve(directory)) {
            into("data/cobblemon/port-assets/assets/cobblemon/$directory")
        }
    }
    copiedAssetFiles.forEach { file ->
        from(originalAssets.resolve(file)) {
            into("data/cobblemon/port-assets/assets/cobblemon")
        }
    }
    convertedAssetDirectories.forEach { directory ->
        from(originalAssets.resolve(directory)) {
            into("data/cobblemon/port-assets/assets/cobblemon/$directory")
        }
    }
    copiedAnimationDirectories.forEach { directory ->
        from(originalAssets.resolve(directory)) {
            into("data/cobblemon/animation-assets/assets/cobblemon/$directory")
        }
    }
    copiedParticleDirectories.forEach { directory ->
        from(originalAssets.resolve(directory)) {
            into("data/cobblemon/particle-assets/assets/cobblemon/$directory")
        }
    }
    into(generatedGameDataDir)
}

val generatedAnimationIndexDir = layout.buildDirectory
    .dir("generated/pokemon-animation-index").get().asFile

val generatePokemonAnimationIndex by tasks.registering {
    group = "cobblemon"
    description = "Generates the classpath index for the original Pokémon animations and posers."
    copiedAnimationDirectories.forEach { directory ->
        inputs.dir(originalAssets.resolve(directory))
    }
    val indexFile = File(
        generatedAnimationIndexDir,
        "META-INF/cobblemon/paper/pokemon-animation-files.txt",
    )
    outputs.file(indexFile)

    doLast {
        val root = originalAssets.toPath()
        val entries = mutableListOf<String>()
        copiedAnimationDirectories.forEach { directory ->
            originalAssets.resolve(directory).walkTopDown()
                .filter { it.isFile && it.extension == "json" }
                .map { "assets/cobblemon/" + root.relativize(it.toPath()).toString().replace(File.separatorChar, '/') }
                .forEach { entries.add(it) }
        }
        indexFile.parentFile.mkdirs()
        indexFile.writeText(entries.sorted().joinToString("\n"))
    }
}

fun registerIndexTask(
    taskName: String,
    directories: List<Pair<String, String>>,
    files: List<Pair<String, String>>,
): TaskProvider<*> = tasks.register(taskName) {
    group = "cobblemon"
    description = "Generates classpath indexes for original Cobblemon game data."
    directories.forEach { (source, _) -> inputs.dir(originalData.resolve(source)) }
    files.forEach { (source, _) -> inputs.file(originalData.resolve(source)) }
    outputs.dir(generatedIndexDir)

    doLast {
        directories.forEach { (source, indexName) ->
            val root = originalData.resolve(source).toPath()
            val entries = originalData.resolve(source).walkTopDown()
                .filter { it.isFile && (it.extension == "json" || it.extension == "molang") }
                .map { root.relativize(it.toPath()).toString().replace(File.separatorChar, '/') }
                .sorted()
                .toList()
            val indexFile = File(generatedIndexDir, "META-INF/cobblemon/paper/$indexName")
            indexFile.parentFile.mkdirs()
            indexFile.writeText(entries.joinToString("\n"))
        }
        files.forEach { (source, indexName) ->
            val indexFile = File(generatedIndexDir, "META-INF/cobblemon/paper/$indexName")
            indexFile.parentFile.mkdirs()
            indexFile.writeText(source)
        }
    }
}

val generateOriginalAssetIndex by tasks.registering {
    group = "cobblemon"
    description = "Generates the classpath index for the original Cobblemon models, textures and sounds."
    copiedAssetDirectories.forEach { directory -> inputs.dir(originalAssets.resolve(directory)) }
    copiedAssetFiles.forEach { file -> inputs.file(originalAssets.resolve(file)) }
    val indexFile = File(generatedOriginalAssetIndexDir, "META-INF/cobblemon/paper/original-asset-files.txt")
    outputs.file(indexFile)

    doLast {
        val root = originalAssets.toPath()
        val entries = mutableListOf<String>()
        copiedAssetDirectories.forEach { directory ->
            val dir = originalAssets.resolve(directory)
            dir.walkTopDown()
                .filter { it.isFile }
                .map { "assets/cobblemon/" + root.relativize(it.toPath()).toString().replace(File.separatorChar, '/') }
                .forEach { entries.add(it) }
        }
        copiedAssetFiles.forEach { file ->
            entries.add("assets/cobblemon/$file")
        }
        indexFile.parentFile.mkdirs()
        indexFile.writeText(entries.sorted().joinToString("\n"))
    }
}

val generatePokemonModelIndex by tasks.registering {
    group = "cobblemon"
    description = "Generates the classpath index for the original Cobblemon Pokémon geometry."
    convertedAssetDirectories.forEach { directory -> inputs.dir(originalAssets.resolve(directory)) }
    val indexFile = File(generatedPokemonModelIndexDir, "META-INF/cobblemon/paper/pokemon-model-files.txt")
    outputs.file(indexFile)

    doLast {
        val root = originalAssets.toPath()
        val entries = mutableListOf<String>()
        convertedAssetDirectories.forEach { directory ->
            originalAssets.resolve(directory).walkTopDown()
                .filter { it.isFile }
                .map { "assets/cobblemon/" + root.relativize(it.toPath()).toString().replace(File.separatorChar, '/') }
                .forEach { entries.add(it) }
        }
        indexFile.parentFile.mkdirs()
        indexFile.writeText(entries.sorted().joinToString("\n"))
    }
}

val generatePokemonParticleIndex by tasks.registering {
    group = "cobblemon"
    description = "Generates the classpath index for the original Cobblemon Snowstorm particle effects."
    copiedParticleDirectories.forEach { directory -> inputs.dir(originalAssets.resolve(directory)) }
    val indexFile = File(generatedPokemonParticleIndexDir, "META-INF/cobblemon/paper/pokemon-particle-files.txt")
    outputs.file(indexFile)

    doLast {
        val root = originalAssets.toPath()
        val entries = mutableListOf<String>()
        copiedParticleDirectories.forEach { directory ->
            originalAssets.resolve(directory).walkTopDown()
                .filter { it.isFile }
                .map { "assets/cobblemon/" + root.relativize(it.toPath()).toString().replace(File.separatorChar, '/') }
                .forEach { entries.add(it) }
        }
        indexFile.parentFile.mkdirs()
        indexFile.writeText(entries.sorted().joinToString("\n"))
    }
}

val generateSpeciesIndex by tasks.registering {
    group = "cobblemon"
    description = "Generates the classpath index for original Cobblemon species JSON files."
    inputs.dir(originalSpecies)
    val indexFile = File(generatedSpeciesIndexDir, "META-INF/cobblemon/paper/species-files.txt")
    outputs.file(indexFile)

    doLast {
        val root = originalSpecies.toPath()
        val entries = originalSpecies.walkTopDown()
            .filter { it.isFile && it.extension == "json" }
            .map { root.relativize(it.toPath()).toString().replace(File.separatorChar, '/') }
            .sorted()
            .toList()
        indexFile.parentFile.mkdirs()
        indexFile.writeText(entries.joinToString("\n"))
    }
}

val generateGameDataIndexes = registerIndexTask(
    taskName = "generateGameDataIndexes",
    directories = listOf(
        "dexes" to "dex-files.txt",
        "dex_entries" to "dex-entry-files.txt",
        "spawn_pool_world" to "spawn-pool-files.txt",
        "spawn_detail_presets" to "spawn-preset-files.txt",
        "tms" to "tm-files.txt",
        "berries" to "berry-files.txt",
        "fossils" to "fossil-files.txt",
        "pokerods" to "poke-rod-files.txt",
        "mechanics" to "mechanics-files.txt",
        "npcs" to "npc-files.txt",
        "npc_presets" to "npc-preset-files.txt",
        "tags" to "tag-files.txt",
        "recipe/campfire_pot" to "cooking-recipe-files.txt",
        "ride_settings" to "ride-settings-files.txt",
        "seasonings" to "seasoning-files.txt",
        "action_effects" to "action-effect-files.txt",
        "behaviours" to "behaviour-files.txt",
        "molang" to "molang-files.txt",
        "species_features" to "species-feature-files.txt",
        "species_feature_assignments" to "species-feature-assignment-files.txt",
        "global_species_features" to "global-species-feature-files.txt",
    ),
    files = listOf(
        "showdown.zip" to "showdown-zip.txt",
    ),
)

sourceSets {
    main {
        resources.srcDir(generatedGameDataDir)
        resources.srcDir(generatedSpeciesIndexDir)
        resources.srcDir(generatedIndexDir)
        resources.srcDir(generatedOriginalAssetIndexDir)
        resources.srcDir(generatedPokemonModelIndexDir)
        resources.srcDir(generatedAnimationIndexDir)
        resources.srcDir(generatedPokemonParticleIndexDir)
    }
}

tasks.processResources {
    dependsOn(
        copyOriginalGameData,
        generateSpeciesIndex,
        generateGameDataIndexes,
        generateOriginalAssetIndex,
        generatePokemonModelIndex,
        generatePokemonAnimationIndex,
        generatePokemonParticleIndex,
    )
}
