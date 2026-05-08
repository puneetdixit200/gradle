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

package org.gradle.kotlin.dsl.cache

import org.gradle.cache.IndexedCache
import org.gradle.internal.hash.HashCode
import org.gradle.internal.service.scopes.Scope
import org.gradle.internal.service.scopes.ServiceScope
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlin.io.path.exists


/**
 * BTA incremental compilation cache, backed by a [org.gradle.cache.PersistentCache] under
 * `<gradleUserHome>/caches/<gradleVersion>/kotlin-dsl-ic/` and owned by
 * [KotlinDslIncrementalCompilationStore].
 *
 * Persists two layers of on-disk state across builds:
 *  - [scriptsCacheDirectory] — one directory per unique script path, owned by BTA: holds its
 *    incremental compilation working state (source hashes, who-references-what, dirty-file tracking).
 *  - [snapshotsCacheDirectory] — content-addressed BTA classpath snapshots, one file per unique
 *    jar/class-directory content; shared across all scripts.
 *
 * In addition, [snapshotIndex] is an in-memory-decorated marker that lets [snapshotFor] short-circuit
 * "have we already produced this snapshot?" without a `Files.exists` syscall.
 *
 * Compiled script class outputs are *not* held here — they live in the kotlin-dsl workspace cache
 * one layer up. If the workspace cache hits, this cache is never consulted.
 *
 * Known limitations:
 *  - Per-entry contents under both directories grow without bound; Gradle's user-home cleanup
 *    reclaims whole cache directories, not entries within an active one.
 *  - The cache root lock does *not* serialize per-script writes. Concurrent compiles of the same
 *    script from two processes sharing `GRADLE_USER_HOME` can corrupt that script's IC working
 *    state; BTA detects the inconsistency on the next compile and recovers by falling back to a
 *    full recompile. The snapshot files are written via temp + atomic rename (see [snapshotFor])
 *    and are unaffected.
 *  - A JVM crash between [Files.createTempFile] and the atomic rename in [snapshotFor] leaves an
 *    orphaned `*.snapshot.tmp` file under [snapshotsCacheDirectory] forever. Sweep on cache open
 *    or fold into the eventual cleanup strategy.
 *  - [snapshotFor]'s `Files.move(REPLACE_EXISTING, ATOMIC_MOVE)` is filesystem-dependent on Windows;
 *    SMB / older filesystems can throw [java.nio.file.AtomicMoveNotSupportedException]. If hit,
 *    the simple fallback is to retry with `REPLACE_EXISTING` alone — concurrent writers then race
 *    non-atomically on the same target, but BTA's snapshot bytes are deterministic for a given
 *    content hash so the result is still consistent.
 */
@ServiceScope(Scope.UserHome::class)
class KotlinDslIncrementalCompilationCache(
    val scriptsCacheDirectory: Path,
    val snapshotsCacheDirectory: Path,
    private val snapshotIndex: IndexedCache<HashCode, Boolean>,
) {
    /**
     * Returns the content-addressed snapshot file for [contentHash], producing it via [generate] if
     * not yet cached. [generate] receives a unique temp path; the cache renames it atomically into
     * the final location, so concurrent producers and JVM crashes mid-write cannot leave a
     * partially-written file at the returned path.
     */
    fun snapshotFor(contentHash: HashCode, generate: (Path) -> Unit): Path {
        val snapshotFile = snapshotsCacheDirectory.resolve("$contentHash.snapshot")
        snapshotIndex.get(contentHash) { _ ->
            if (!snapshotFile.exists()) {
                val tmp = Files.createTempFile(snapshotsCacheDirectory, "$contentHash.", ".snapshot.tmp")
                try {
                    generate(tmp)
                    Files.move(tmp, snapshotFile, REPLACE_EXISTING, ATOMIC_MOVE)
                } finally {
                    Files.deleteIfExists(tmp)
                }
            }
            true
        }
        return snapshotFile
    }
}
