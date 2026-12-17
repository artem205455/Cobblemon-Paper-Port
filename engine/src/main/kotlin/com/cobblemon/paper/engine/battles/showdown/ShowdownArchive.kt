/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.battles.showdown

import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipInputStream

/**
 * Installs the bundled Showdown runtime. The archive is the original
 * `data/cobblemon/showdown.zip` from Cobblemon at the pinned commit; the
 * bundled `showdown.json` carries its version and is written next to the
 * extracted files so a newer bundle replaces an older extraction.
 */
object ShowdownArchive {
    data class Metadata(val showdownVersion: Double)

    private val gson = GsonBuilder().disableHtmlEscaping().create()

    fun readMetadata(input: InputStream): Metadata {
        input.bufferedReader(StandardCharsets.UTF_8).use { reader ->
            val json = JsonParser.parseReader(reader).asJsonObject
            val version = json.get("showdownVersion")?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive?.asDouble
                ?: error("showdown.json is missing showdownVersion")
            return Metadata(version)
        }
    }

    /**
     * Extracts [zip] into [targetDir] when the installed version differs from
     * [metadata]. Returns true when the files were extracted.
     */
    fun install(zip: InputStream, metadata: Metadata, targetDir: File): Boolean {
        val versionFile = File(targetDir, "showdown.json")
        val installed = readInstalledVersion(versionFile)
        if (targetDir.isDirectory && File(targetDir, "index.js").isFile && installed == metadata.showdownVersion) {
            return false
        }
        if (targetDir.exists()) {
            targetDir.listFiles()?.forEach { child -> child.deleteRecursively() }
        }
        targetDir.mkdirs()
        unzip(zip, targetDir)
        versionFile.writeText(gson.toJson(metadata))
        return true
    }

    private fun readInstalledVersion(file: File): Double? = try {
        if (!file.isFile) {
            null
        } else {
            readMetadata(file.inputStream()).showdownVersion
        }
    } catch (_: RuntimeException) {
        null
    }

    fun unzip(zip: InputStream, targetDir: File): Int {
        val root = targetDir.canonicalFile.toPath()
        var count = 0
        ZipInputStream(zip).use { stream ->
            while (true) {
                val entry = stream.nextEntry ?: break
                val destination = File(targetDir, entry.name)
                val canonical = destination.canonicalFile.toPath()
                require(canonical.startsWith(root)) { "Zip entry escapes target directory: ${entry.name}" }
                if (entry.isDirectory) {
                    destination.mkdirs()
                } else {
                    destination.parentFile?.mkdirs()
                    Files.copy(stream, destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    count++
                }
                stream.closeEntry()
            }
        }
        return count
    }
}
