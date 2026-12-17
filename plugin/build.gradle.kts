plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.shadow)
}

kotlin {
    jvmToolchain(21)
}

repositories {
    maven(url = "https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    compileOnly(libs.paper.api)
    compileOnly(libs.graal.polyglot)

    implementation(project(":engine"))
    implementation(project(":storage-mysql"))
    implementation(libs.gson)

    // storage-mysql exposes these in its class metadata even though the plugin
    // only calls MysqlPokemonStoreRepository; they are provided at runtime by
    // the storage-mysql dependency (or by the Paper server for SLF4J).
    compileOnly(libs.hikari)
    compileOnly(libs.mysql.connector)
    compileOnly(libs.slf4j.api)

    // The plugin module has no tests yet, but the shared JUnit Platform task
    // configuration still resolves the launcher when Gradle prepares test.
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.processResources {
    filesMatching("plugin.yml") {
        expand("version" to project.version)
    }
}

tasks.shadowJar {
    archiveBaseName.set("CobblemonPaper")
    archiveClassifier.set("")
    mergeServiceFiles()

    // Keep server-provided libraries out of the plugin JAR.
    exclude("org/slf4j/**")
    exclude("META-INF/services/org.slf4j.*")

    relocate("com.google.gson", "com.cobblemon.paper.libs.gson")
    relocate("com.zaxxer.hikari", "com.cobblemon.paper.libs.hikari")
    relocate("com.mysql", "com.cobblemon.paper.libs.mysql")
}

tasks.build {
    dependsOn(tasks.shadowJar)
}
