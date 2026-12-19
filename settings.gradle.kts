pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

rootProject.name = "cobblemon-paper"

include("engine", "storage-mysql", "plugin", "duel-protocol", "velocity")
