/*
 * Copyright 2024 the original author or authors.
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

import io.gitlab.arturbosch.detekt.Detekt
import io.gitlab.arturbosch.detekt.DetektCreateBaselineTask

plugins {
    id("io.gitlab.arturbosch.detekt")
}

detekt {
    // enable all default rules
    buildUponDefaultConfig = true

    // customize some of the rules, until we can fix the offending cases
    config.convention(project.isolated.rootProject.projectDirectory.file("gradle/detekt.yml"))

    // also check the project build file
    source.from(project.buildFile)
}

// Detekt 1.23.x's bundled Kotlin compiler supports `--jvm-target` up to 22; pin it so detekt
// stops following the build JVM (currently 25) and falls within its supported range.
//
// Detekt 1.23.x also cannot _run on_ JDK 25 (its bundled Kotlin compiler crashes parsing the
// runtime version, see https://github.com/detekt/detekt/issues/8714). The fix is in detekt 2.x
// (still alpha as of 2026-05). Until 2.x is stable, skip detekt on JDK 25+ rather than blocking
// the build; CI configurations running on older JDKs (e.g. LightweightChecks on Maven's JDK 21
// or the dedicated codeQuality build) still exercise the rules.
val detektCanRun = JavaVersion.current() < JavaVersion.VERSION_25
tasks.withType<Detekt>().configureEach {
    jvmTarget = "17"
    enabled = detektCanRun
}
tasks.withType<DetektCreateBaselineTask>().configureEach {
    jvmTarget = "17"
    enabled = detektCanRun
}

pluginManager.withPlugin("gradlebuild.code-quality") {
    tasks {
        named("codeQuality") {
            dependsOn(detekt)
        }
    }
}

