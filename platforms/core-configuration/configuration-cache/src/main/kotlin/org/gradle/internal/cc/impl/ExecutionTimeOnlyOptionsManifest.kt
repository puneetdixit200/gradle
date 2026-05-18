/*
 * Copyright 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.gradle.internal.cc.impl

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption


/**
 * Reads and writes the set of CLI option names known to be declared
 * `@Option(executionTimeOnly = true)` in this project.
 *
 * The manifest is a single newline-delimited UTF-8 text file located alongside the
 * configuration-cache entries. It is rewritten in full at the end of every successful
 * configuration; on read, a missing or unparseable file yields an empty set.
 *
 * Format: optional header line `#v1`, then one option name per line, sorted.
 */
internal
object ExecutionTimeOnlyOptionsManifest {

    private const val HEADER = "#v1"
    private const val FILE_NAME = "execution-time-only-options.txt"

    fun fileIn(configurationCacheDir: File): File = File(configurationCacheDir, FILE_NAME)

    fun read(configurationCacheDir: File): Set<String> {
        val file = fileIn(configurationCacheDir)
        if (!file.isFile) return emptySet()
        return try {
            file.useLines(StandardCharsets.UTF_8) { lines ->
                lines
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && it != HEADER }
                    .toSortedSet()
            }
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun write(configurationCacheDir: File, names: Set<String>) {
        val file = fileIn(configurationCacheDir)
        configurationCacheDir.mkdirs()
        val temp = File(configurationCacheDir, "$FILE_NAME.tmp")
        temp.bufferedWriter(StandardCharsets.UTF_8).use { writer ->
            writer.write(HEADER)
            writer.newLine()
            for (name in names.toSortedSet()) {
                writer.write(name)
                writer.newLine()
            }
        }
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
