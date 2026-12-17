package com.cobblemon.paper.plugin.config

import com.cobblemon.paper.storage.mysql.MysqlConfig
import org.bukkit.plugin.java.JavaPlugin

class ConfigException(message: String) : RuntimeException(message)

sealed class ReloadResult {
    data class Success(val saveIntervalSeconds: Int, val spawnerIntervalTicks: Int) : ReloadResult()
    data class Failure(val reason: String) : ReloadResult()
}

data class SpawnerSettings(
    val enabled: Boolean,
    val intervalTicks: Int,
    val radius: Int,
    val minDistance: Int,
    val maxWildPerPlayer: Int,
)

data class ResourcePackSettings(
    val modernUrl: String = "",
    val modernHash: String = "",
    val viaUrl: String = "",
    val viaHash: String = "",
    val legacyUrl: String = "",
    val legacyHash: String = "",
) {
    fun hasAnyUrl(): Boolean =
        modernUrl.isNotBlank() || viaUrl.isNotBlank() || legacyUrl.isNotBlank()
}

data class PluginConfig(
    val database: MysqlConfig,
    val saveIntervalSeconds: Int,
    val spawner: SpawnerSettings,
    val resourcePack: ResourcePackSettings = ResourcePackSettings(),
    val visualTier: String = "auto",
) {
    fun toMysqlConfig(): MysqlConfig = database

    companion object {
        fun load(plugin: JavaPlugin): PluginConfig {
            val config = plugin.config

            val host = env("COBBLEMON_DB_HOST")
                ?: config.getString("database.host")?.trim()
                ?: throw ConfigException("database.host is not set")
            val port = env("COBBLEMON_DB_PORT")?.let { value ->
                value.toIntOrNull()
                    ?: throw ConfigException("COBBLEMON_DB_PORT must be a number, got '$value'")
            } ?: config.getInt("database.port", 3306)
            val name = env("COBBLEMON_DB_NAME")
                ?: config.getString("database.name")?.trim()
                ?: throw ConfigException("database.name is not set")
            val username = env("COBBLEMON_DB_USER")
                ?: config.getString("database.username")?.trim()
                ?: throw ConfigException("database.username is not set")
            val password = env("COBBLEMON_DB_PASSWORD")
                ?: config.getString("database.password")
                ?: ""

            val maximumPoolSize = config.getInt("database.pool.maximumPoolSize", 10)
            val minimumIdle = config.getInt("database.pool.minimumIdle", 2)
            val connectionTimeout = config.getLong("database.pool.connectionTimeout", 10_000L)
            val saveIntervalSeconds = config.getInt("storage.saveIntervalSeconds", 300)
            val ioThreads = config.getInt("storage.ioThreads", 2)

            if (saveIntervalSeconds !in 0..86_400) {
                throw ConfigException(
                    "storage.saveIntervalSeconds must be in 0..86400, got $saveIntervalSeconds"
                )
            }
            val spawner = SpawnerSettings(
                enabled = config.getBoolean("spawner.enabled", true),
                intervalTicks = config.getInt("spawner.intervalTicks", 40).also {
                    if (it !in 1..72000) throw ConfigException("spawner.intervalTicks must be in 1..72000, got $it")
                },
                radius = config.getInt("spawner.radius", 32).also {
                    if (it !in 8..128) throw ConfigException("spawner.radius must be in 8..128, got $it")
                },
                minDistance = config.getInt("spawner.minDistance", 8).also {
                    if (it < 1) throw ConfigException("spawner.minDistance must be positive, got $it")
                },
                maxWildPerPlayer = config.getInt("spawner.maxWildPerPlayer", 6).also {
                    if (it !in 0..64) throw ConfigException("spawner.maxWildPerPlayer must be in 0..64, got $it")
                },
            )
            if (spawner.minDistance > spawner.radius) {
                throw ConfigException("spawner.minDistance must not exceed spawner.radius")
            }

            val database = try {
                MysqlConfig(
                    host = host,
                    port = port,
                    database = name,
                    username = username,
                    password = password,
                    maximumPoolSize = maximumPoolSize,
                    minimumIdle = minimumIdle,
                    connectionTimeoutMs = connectionTimeout,
                    ioThreads = ioThreads,
                )
            } catch (e: IllegalArgumentException) {
                throw ConfigException(e.message ?: "Invalid database configuration")
            }

            val resourcePack = ResourcePackSettings(
                modernUrl = config.getString("resourcePack.modernUrl")?.trim().orEmpty(),
                modernHash = config.getString("resourcePack.modernHash")?.trim().orEmpty(),
                viaUrl = config.getString("resourcePack.viaUrl")?.trim().orEmpty(),
                viaHash = config.getString("resourcePack.viaHash")?.trim().orEmpty(),
                legacyUrl = config.getString("resourcePack.legacyUrl")?.trim().orEmpty(),
                legacyHash = config.getString("resourcePack.legacyHash")?.trim().orEmpty(),
            )
            val visualTier = config.getString("visual.tier")?.trim()?.lowercase().orEmpty()
                .ifBlank { "auto" }

            return PluginConfig(
                database = database,
                saveIntervalSeconds = saveIntervalSeconds,
                spawner = spawner,
                resourcePack = resourcePack,
                visualTier = visualTier,
            )
        }

        private fun env(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }
    }
}
