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

class ExecutionTimeOnlyOptionsIntegrationTest extends AbstractConfigurationCacheIntegrationTest {

    private static final String CC_REUSED = 'Reusing configuration cache.'
    private static final String CC_NOT_REUSED = 'Calculating task graph as no cached configuration is available'
    private static final String VALIDATION_REJECTED = 'Configuration cache entry discarded'

    /**
     * Defines two task types in build.gradle:
     *   MyTestLikeTask: @Option(option="tests", executionTimeOnly=true)
     *   MyCustomTask : @Option(option="tests")   // config-time
     */
    private void setupTasks() {
        buildFile << """
            import org.gradle.api.tasks.options.Option

            abstract class MyTestLikeTask extends DefaultTask {
                @Input String tests = ""
                @Option(option = "tests", executionTimeOnly = true, description = "Test-like option")
                void setTests(String tests) { this.tests = tests }
                @TaskAction
                void run() { println "MyTestLikeTask tests=" + tests }
            }

            abstract class MyCustomTask extends DefaultTask {
                @Input String tests = ""
                @Option(option = "tests", description = "Config-time option")
                void setTests(String tests) { this.tests = tests }
                @TaskAction
                void run() { println "MyCustomTask tests=" + tests }
            }

            tasks.register('myTestLike', MyTestLikeTask)
            tasks.register('myCustom', MyCustomTask)
        """
    }

    def "smoke: tasks register and run"() {
        given:
        setupTasks()

        when:
        run "myTestLike", "--tests", "foo"

        then:
        outputContains("MyTestLikeTask tests=foo")
    }
}
