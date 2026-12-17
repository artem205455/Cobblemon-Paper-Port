import org.gradle.api.tasks.Sync
import java.io.File

plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.gson)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

val originalResources = rootProject.file("../cobblemon-main/common/src/main/resources")
val originalSpecies = originalResources.resolve("data/cobblemon/species")
val originalDexes = originalResources.resolve("data/cobblemon/dexes")
val originalSpawnPools = originalResources.resolve("data/cobblemon/spawn_pool_world")
val originalSpawnRules = originalResources.resolve("data/cobblemon/spawn_rules")
val generatedSpeciesDir = layout.buildDirectory.dir("generated/original-species").get().asFile
val generatedDexesDir = layout.buildDirectory.dir("generated/original-dexes").get().asFile
val generatedSpawnPoolsDir = layout.buildDirectory.dir("generated/original-spawn-pools").get().asFile
val generatedSpawnRulesDir = layout.buildDirectory.dir("generated/original-spawn-rules").get().asFile
val generatedIndexDir = layout.buildDirectory.dir("generated/species-index").get().asFile

require(originalSpecies.isDirectory) {
    "Cobblemon source resources not found at ${originalSpecies.absolutePath}. " +
        "Run the build from a workspace that contains cobblemon-main as a sibling of cobblemon-paper."
}
require(originalDexes.isDirectory) {
    "Cobblemon dex resources not found at ${originalDexes.absolutePath}."
}
require(originalSpawnPools.isDirectory) {
    "Cobblemon spawn pool resources not found at ${originalSpawnPools.absolutePath}."
}
require(originalSpawnRules.isDirectory) {
    "Cobblemon spawn rule resources not found at ${originalSpawnRules.absolutePath}."
}

fun registerCopyAndIndex(
    name: String,
    source: File,
    resourceRoot: String,
    targetDir: File,
    indexFileName: String,
) {
    val copy = tasks.register<Sync>("copy$name") {
        from(source) {
            into(resourceRoot)
        }
        into(targetDir)
    }
    val indexFile = File(generatedIndexDir, "META-INF/cobblemon/paper/$indexFileName")
    tasks.register("generate${name}Index") {
        group = "cobblemon"
        description = "Generates the classpath index for original Cobblemon $name JSON files."
        inputs.dir(source)
        outputs.file(indexFile)
        doLast {
            val root = source.toPath()
            val entries = source.walkTopDown()
                .filter { it.isFile && it.extension == "json" }
                .map { root.relativize(it.toPath()).toString().replace(File.separatorChar, '/') }
                .sorted()
                .toList()
            indexFile.parentFile.mkdirs()
            indexFile.writeText(entries.joinToString("\n"))
        }
    }
    tasks.named("processResources") {
        dependsOn(copy, "generate${name}Index")
    }
}

registerCopyAndIndex("OriginalSpecies", originalSpecies, "data/cobblemon/species", generatedSpeciesDir, "species-files.txt")
registerCopyAndIndex("OriginalDexes", originalDexes, "data/cobblemon/dexes", generatedDexesDir, "dex-files.txt")
registerCopyAndIndex("OriginalSpawnPools", originalSpawnPools, "data/cobblemon/spawn_pool_world", generatedSpawnPoolsDir, "spawn-pool-files.txt")
registerCopyAndIndex("OriginalSpawnRules", originalSpawnRules, "data/cobblemon/spawn_rules", generatedSpawnRulesDir, "spawn-rule-files.txt")

sourceSets {
    main {
        resources.srcDir(generatedSpeciesDir)
        resources.srcDir(generatedDexesDir)
        resources.srcDir(generatedSpawnPoolsDir)
        resources.srcDir(generatedSpawnRulesDir)
        resources.srcDir(generatedIndexDir)
    }
}
