package com.cobblemon.paper.plugin.config

import com.cobblemon.paper.storage.mysql.MysqlConfig
import org.bukkit.configuration.file.FileConfiguration
import org.bukkit.plugin.java.JavaPlugin
import java.io.File
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.Paths

class ConfigException(message: String) : RuntimeException(message)

enum class StorageType {
    AUTO,
    MYSQL,
    FILE,
}

data class StorageSettings(
    val type: StorageType = StorageType.AUTO,
    val directory: Path = Paths.get("playerdata"),
)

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

data class ResourcePackHostSettings(
    val enabled: Boolean = false,
    val bind: String = "127.0.0.1",
    val port: Int = 8123,
    val publicUrl: String = "",
)

data class ResourcePackSettings(
    val modernUrl: String = "",
    val modernHash: String = "",
    val viaUrl: String = "",
    val viaHash: String = "",
    val legacyUrl: String = "",
    val legacyHash: String = "",
    val host: ResourcePackHostSettings = ResourcePackHostSettings(),
) {
    fun hasAnyUrl(): Boolean =
        modernUrl.isNotBlank() || viaUrl.isNotBlank() || legacyUrl.isNotBlank()
}

data class MigrationSettings(
    val autoWorldDirectory: String = "",
    val autoDatabaseDirectory: String = "",
    val autoDatabasePlayer: String = "",
)

data class PluginConfig(
    val database: MysqlConfig,
    val saveIntervalSeconds: Int,
    val spawner: SpawnerSettings,
    val resourcePack: ResourcePackSettings = ResourcePackSettings(),
    val visualTier: String = "auto",
    val migration: MigrationSettings = MigrationSettings(),
    val storage: StorageSettings = StorageSettings(),
) {
    fun toMysqlConfig(): MysqlConfig = database

    companion object {
        fun load(plugin: JavaPlugin): PluginConfig {
            val bukkitConfig = try {
                plugin.config
            } catch (e: Exception) {
                plugin.logger.warning(
                    "plugins/Cobblemon/config.yml cannot be parsed as YAML " +
                        "(${rootMessage(e)}); reading it in tolerant mode. " +
                        "Fix its indentation and quotes to remove this warning."
                )
                null
            }
            val flat = if (bukkitConfig == null) parseLenientConfig(plugin) else emptyMap()
            if (bukkitConfig == null && flat.isEmpty()) {
                plugin.logger.warning(
                    "plugins/Cobblemon/config.yml was not readable; using defaults."
                )
            }
            val config = ConfigValues(bukkitConfig, flat)

            val storageTypeText = (env("COBBLEMON_STORAGE_TYPE")
                ?: config.getString("storage.type")
                ?: "auto").trim().lowercase()
            val storageType = when (storageTypeText) {
                "auto" -> StorageType.AUTO
                "mysql" -> StorageType.MYSQL
                "file" -> StorageType.FILE
                else -> throw ConfigException(
                    "storage.type must be auto, mysql or file, got '$storageTypeText'"
                )
            }
            val storageDirectoryText = (env("COBBLEMON_STORAGE_DIR")
                ?: config.getString("storage.directory")?.trim()?.ifBlank { "playerdata" }
                ?: "playerdata")
            val baseDirectory = plugin.dataFolder.toPath().toAbsolutePath().normalize()
            val storageDirectory = try {
                val candidate = Paths.get(storageDirectoryText)
                if (candidate.isAbsolute) candidate.normalize() else baseDirectory.resolve(candidate).normalize()
            } catch (e: InvalidPathException) {
                throw ConfigException("storage.directory is invalid: ${e.message}")
            }
            if (!storageDirectory.startsWith(baseDirectory)) {
                throw ConfigException("storage.directory must stay inside plugins/Cobblemon")
            }

            val rawHost = env("COBBLEMON_DB_HOST")
                ?: config.getString("database.host")?.trim()?.takeIf { it.isNotEmpty() }
                ?: "127.0.0.1"
            val configuredPort = env("COBBLEMON_DB_PORT")?.let { value ->
                value.toIntOrNull()
                    ?: throw ConfigException("COBBLEMON_DB_PORT must be a number, got '$value'")
            } ?: config.getInt("database.port", 3306)
            val (host, port) = try {
                MysqlConfig.splitHostAndPort(rawHost, configuredPort)
            } catch (e: IllegalArgumentException) {
                throw ConfigException(e.message ?: "Invalid database host configuration")
            }
            val name = env("COBBLEMON_DB_NAME")
                ?: config.getString("database.name")?.trim()?.takeIf { it.isNotEmpty() }
                ?: "cobblemon"
            val username = env("COBBLEMON_DB_USER")
                ?: config.getString("database.username")?.trim()?.takeIf { it.isNotEmpty() }
                ?: "cobblemon"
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
                host = ResourcePackHostSettings(
                    enabled = config.getBoolean("resourcePack.host.enabled", false),
                    bind = config.getString("resourcePack.host.bind")?.trim()
                        ?.ifBlank { "127.0.0.1" } ?: "127.0.0.1",
                    port = config.getInt("resourcePack.host.port", 8123).also {
                        if (it !in 1..65535) {
                            throw ConfigException("resourcePack.host.port must be in 1..65535, got $it")
                        }
                    },
                    publicUrl = config.getString("resourcePack.host.publicUrl")?.trim().orEmpty(),
                ),
            )
            val visualTier = config.getString("visual.tier")?.trim()?.lowercase().orEmpty()
                .ifBlank { "auto" }
            val migration = MigrationSettings(
                autoWorldDirectory = config.getString("migration.autoWorldDirectory")?.trim().orEmpty(),
                autoDatabaseDirectory = config.getString("migration.autoDatabaseDirectory")?.trim().orEmpty(),
                autoDatabasePlayer = config.getString("migration.autoDatabasePlayer")?.trim().orEmpty(),
            )

            return PluginConfig(
                database = database,
                saveIntervalSeconds = saveIntervalSeconds,
                spawner = spawner,
                resourcePack = resourcePack,
                visualTier = visualTier,
                migration = migration,
                storage = StorageSettings(type = storageType, directory = storageDirectory),
            )
        }

        private fun env(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }

        private fun rootMessage(error: Throwable): String {
            var current = error
            var guard = 0
            while (current.cause != null && current.cause !== current && guard < 32) {
                current = current.cause!!
                guard++
            }
            return current.message ?: current.javaClass.simpleName
        }

        /**
         * Reads top-level `section.key` values from config.yml without
         * SnakeYAML, so a single bad indentation or quote in another part of
         * the file does not stop the plugin from starting.
         */
        private fun parseLenientConfig(plugin: JavaPlugin): Map<String, String> {
            val file = File(plugin.dataFolder, "config.yml")
            if (!file.isFile) {
                return emptyMap()
            }
            val values = linkedMapOf<String, String>()
            val sections = ArrayDeque<Pair<Int, String>>()
            val lines = try {
                file.readLines(Charsets.UTF_8)
            } catch (_: Exception) {
                return emptyMap()
            }
            for (rawLine in lines) {
                val line = rawLine.replace("\t", "    ")
                val content = line.trim()
                if (content.isEmpty() || content.startsWith("#") || content == "---") {
                    continue
                }
                val indent = line.length - line.trimStart().length
                val colon = findSeparator(content)
                if (colon <= 0) {
                    continue
                }
                val key = content.substring(0, colon).trim().trim('"', '\'')
                if (key.isEmpty()) {
                    continue
                }
                val valuePart = content.substring(colon + 1).trim()
                while (sections.isNotEmpty() && sections.last().first >= indent) {
                    sections.removeLast()
                }
                val path = (sections.map { it.second } + key).joinToString(".")
                if (valuePart.isEmpty() || valuePart.startsWith("#")) {
                    sections.addLast(indent to key)
                } else {
                    values[path] = scalar(valuePart)
                }
            }
            return values
        }

        private fun findSeparator(content: String): Int {
            var quote: Char? = null
            var index = 0
            while (index < content.length) {
                val ch = content[index]
                if (quote != null) {
                    if (ch == '\\' && quote == '"') {
                        index += 2
                        continue
                    }
                    if (ch == quote) {
                        quote = null
                    }
                } else if (ch == '"' || ch == '\'') {
                    quote = ch
                } else if (ch == ':') {
                    return index
                }
                index++
            }
            return -1
        }

        private fun scalar(text: String): String {
            if (text.isEmpty()) {
                return text
            }
            val first = text[0]
            if (first == '"' || first == '\'') {
                var end = -1
                var index = 1
                while (index < text.length) {
                    val ch = text[index]
                    if (ch == '\\' && first == '"') {
                        index += 2
                        continue
                    }
                    if (ch == first) {
                        end = index
                        break
                    }
                    index++
                }
                if (end > 0) {
                    val raw = text.substring(1, end)
                    return if (first == '"') unescapeDoubleQuoted(raw) else raw.replace("''", "'")
                }
                return text.substring(1).trim()
            }
            val comment = Regex("\\s+#").find(text)
            return (if (comment != null) text.substring(0, comment.range.first) else text).trim()
        }

        private fun unescapeDoubleQuoted(text: String): String {
            val builder = StringBuilder(text.length)
            var index = 0
            while (index < text.length) {
                val ch = text[index]
                if (ch == '\\' && index + 1 < text.length) {
                    when (val next = text[index + 1]) {
                        'n' -> builder.append('\n')
                        'r' -> builder.append('\r')
                        't' -> builder.append('\t')
                        '"' -> builder.append('"')
                        '\\' -> builder.append('\\')
                        else -> builder.append(next)
                    }
                    index += 2
                } else {
                    builder.append(ch)
                    index++
                }
            }
            return builder.toString()
        }

        private class ConfigValues(
            private val bukkit: FileConfiguration?,
            private val flat: Map<String, String>,
        ) {
            fun getString(path: String): String? =
                bukkit?.getString(path) ?: flat[path]

            fun getInt(path: String, default: Int): Int {
                if (bukkit != null) {
                    return bukkit.getInt(path, default)
                }
                return flat[path]?.trim()?.toIntOrNull() ?: default
            }

            fun getLong(path: String, default: Long): Long {
                if (bukkit != null) {
                    return bukkit.getLong(path, default)
                }
                return flat[path]?.trim()?.toLongOrNull() ?: default
            }

            fun getBoolean(path: String, default: Boolean): Boolean {
                if (bukkit != null) {
                    return bukkit.getBoolean(path, default)
                }
                return when (flat[path]?.trim()?.lowercase()) {
                    "true", "yes", "on" -> true
                    "false", "no", "off" -> false
                    else -> default
                }
            }
        }
    }
}
