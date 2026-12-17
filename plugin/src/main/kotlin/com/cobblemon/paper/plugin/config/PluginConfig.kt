package com.cobblemon.paper.plugin.config

import com.cobblemon.paper.storage.mysql.MysqlConfig
import org.bukkit.plugin.java.JavaPlugin

class ConfigException(message: String) : RuntimeException(message)

sealed class ReloadResult {
    data class Success(val saveIntervalSeconds: Int) : ReloadResult()
    data class Failure(val reason: String) : ReloadResult()
}

data class PluginConfig(
    val database: MysqlConfig,
    val saveIntervalSeconds: Int,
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

            return PluginConfig(database, saveIntervalSeconds)
        }

        private fun env(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }
    }
}
