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
val generatedSpeciesDir = layout.buildDirectory.dir("generated/original-species").get().asFile
val generatedIndexDir = layout.buildDirectory.dir("generated/species-index").get().asFile

require(originalSpecies.isDirectory) {
    "Cobblemon source resources not found at ${originalSpecies.absolutePath}. " +
        "Run the build from a workspace that contains cobblemon-main as a sibling of cobblemon-paper."
}

val copyOriginalSpecies by tasks.registering(Sync::class) {
    from(originalSpecies) {
        into("data/cobblemon/species")
    }
    into(generatedSpeciesDir)
}

val generateSpeciesIndex by tasks.registering {
    group = "cobblemon"
    description = "Generates the classpath index for original Cobblemon species JSON files."
    inputs.dir(originalSpecies)
    val indexFile = File(generatedIndexDir, "META-INF/cobblemon/paper/species-files.txt")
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

sourceSets {
    main {
        resources.srcDir(generatedSpeciesDir)
        resources.srcDir(generatedIndexDir)
    }
}

tasks.processResources {
    dependsOn(copyOriginalSpecies, generateSpeciesIndex)
}
