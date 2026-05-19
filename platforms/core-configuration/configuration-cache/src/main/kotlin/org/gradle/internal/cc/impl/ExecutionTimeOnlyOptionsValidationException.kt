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
 * Thrown during configuration-cache load when the loaded work graph contains a task
 * that recognizes an option name stripped from the CC key without declaring it
 * `@Option(executionTimeOnly = true)`.
 *
 * Caught by [DefaultConfigurationCache] which rethrows it as a `GradleException` with
 * an actionable message explaining the option-name collision and how to resolve it.
 */
internal
class ExecutionTimeOnlyOptionsValidationException(
    val taskPath: String,
    val optionName: String
) : RuntimeException(
    "Configuration cache entry validation failed: task '$taskPath' declares option '--$optionName' " +
        "as not execution-time-only, but the entry was hashed assuming it is."
)
