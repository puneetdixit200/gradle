/*
 * Copyright 2018 the original author or authors.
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

package org.gradle.kotlin.dsl.execution

import org.gradle.api.internal.file.temp.TemporaryFileProvider
import java.io.File


// TODO: this random-temp-dir-per-compile pattern actively defeats BTA's incremental
//  compilation when IC is on. BTA's IC uses the source file's absolute path as a primary
//  key in its source-snapshot / lookup DBs (see `caches-jvm/inputs/source-snapshot.tab`
//  and `caches-jvm/lookups/` under each `kotlin-dsl-ic/scripts/<scriptHash>/`), so when
//  we hand it `<random>/build.gradle.kts` for the same script every build, IC treats each
//  iteration as a brand-new source file → adds it to `changedFiles.modified` →
//  CompilationMode.Incremental with the script as dirty → full recompile of every
//  affected script. This is the dominant contributor to the IC-on/ABI-change regression
//  measured on `largeJavaMultiProjectKotlinDsl` (~1.85× master); IC pays its diff cost
//  per script and gets zero benefit because every source looks new to it.
//
//  Fix sketch: introduce a sibling helper (proposed `withStableScriptFileFor`) that
//  materialises the script content at a stable per-(scriptIdentity, stage) path under
//  the kotlin-dsl IC cache — `kotlin-dsl-ic/scripts/<scriptHash>/sources/<filename>` is
//  the obvious slot, next to BTA's IC working state for the same identity. Call sites
//  are `ResidualProgramCompiler.compileStage1` and `Interpreter.kt`'s stage-2 compile.
//  Use `KotlinDslIncrementalCompilationCache` for the path resolution so both layers
//  agree on the script-hash key. Keep this `withTemporaryScriptFileFor` helper as the
//  fallback for any non-IC code path.
//
//  Also note: error-message path translation in `ResidualProgramCompiler.compileScript`
//  currently maps the temp path → original path so user-facing compile errors show the
//  project path, not the temp one. With a stable path it must learn about that path too,
//  otherwise errors will report `<gradleUserHome>/caches/.../sources/build.gradle.kts`
//  rather than the project's `build.gradle.kts`.
//
//  An attempt at the fix during the IC investigation (not committed) ran into a
//  FileNotFoundException at the stable path that wasn't fully diagnosed — `writeText`
//  appeared to run but BTA couldn't read the file. Worth a fresh look with BTA
//  build-report logging enabled to see the exact path BTA tries.
internal
inline fun <T> TemporaryFileProvider.withTemporaryScriptFileFor(scriptPath: String, scriptText: String, action: (File) -> T): T =
    createTemporaryDirectory("gradle-kotlin-dsl-", null).let { tempDir ->
        try {
            val tempFile = canonicalScriptFileFor(tempDir, scriptPath, scriptText)
            try {
                action(tempFile)
            } finally {
                tempFile.delete()
            }
        } finally {
            tempDir.delete()
        }
    }


private
fun canonicalScriptFileFor(baseDir: File, scriptPath: String, scriptText: String): File =
    baseDir.resolve(scriptFileNameFor(scriptPath)).run {
        writeText(scriptText)
        canonicalFile
    }


private
fun scriptFileNameFor(scriptPath: String) = scriptPath.run {
    val index = lastIndexOf('/')
    if (index != -1) substring(index + 1, length)
    else substringAfterLast('\\')
}
