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


/**
 * Helpers for splitting CLI tokens by execution-time-only option name.
 *
 * The candidate option name set is supplied by callers, typically read from the
 * per-project manifest (see [ExecutionTimeOnlyOptionsManifest]).
 */
internal
object ExecutionTimeOnlyOptions {

    /**
     * Returns [args] without any tokens belonging to [candidateNames].
     * Handles both `--name value` and `--name=value` shapes.
     */
    fun stripFrom(args: List<String>, candidateNames: Set<String>): List<String> {
        if (candidateNames.isEmpty()) return args
        val flagTokens = candidateNames.toFlagTokens()
        val result = ArrayList<String>(args.size)
        var i = 0
        while (i < args.size) {
            val arg = args[i]
            when {
                arg in flagTokens -> i += 2
                arg.isKeyValueFor(flagTokens) -> i += 1
                else -> {
                    result.add(arg)
                    i += 1
                }
            }
        }
        return result
    }

    /**
     * Returns only the tokens in [args] that belong to [candidateNames].
     * Preserves both `--name value` pairs and `--name=value` shapes.
     */
    fun extractFrom(args: List<String>, candidateNames: Set<String>): List<String> {
        if (candidateNames.isEmpty()) return emptyList()
        val flagTokens = candidateNames.toFlagTokens()
        val result = ArrayList<String>()
        var i = 0
        while (i < args.size) {
            val arg = args[i]
            when {
                arg in flagTokens -> {
                    result.add(arg)
                    if (i + 1 < args.size) {
                        result.add(args[i + 1])
                        i += 2
                    } else {
                        i += 1
                    }
                }
                arg.isKeyValueFor(flagTokens) -> {
                    result.add(arg)
                    i += 1
                }
                else -> i += 1
            }
        }
        return result
    }

    private fun Set<String>.toFlagTokens(): Set<String> =
        mapTo(HashSet(size)) { "--$it" }

    private fun String.isKeyValueFor(flagTokens: Set<String>): Boolean =
        flagTokens.any { startsWith("$it=") }
}
