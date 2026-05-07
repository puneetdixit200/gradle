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

package org.gradle.api.internal.project

import org.gradle.integtests.fixtures.AbstractIntegrationSpec
import org.gradle.test.precondition.Requires
import org.gradle.test.preconditions.TestExecutionPreconditions

@Requires(value = TestExecutionPreconditions.NotIsolatedProjects, reason = "Under Isolated Projects, parent-project lookup is disabled entirely (see IsolatedProjectsAccessFromGroovyDslIntegrationTest); no deprecation fires")
class ParentProjectPropertyLookupIntegrationTest extends AbstractIntegrationSpec {

    private static final String DEPRECATION_DOC_URL = "https://docs.gradle.org/current/userguide/upgrading_version_9.html#deprecated_accessing_parent_project_properties"

    private static String implicitPropertyDeprecation(String name) {
        "Implicitly resolving properties in the project hierarchy has been deprecated. " +
            "This will fail with an error in Gradle 10. " +
            "Property '$name' was not declared in project ':a' and was resolved from root project 'root'. " +
            "Consult the upgrading guide for further information: $DEPRECATION_DOC_URL"
    }

    private static String implicitMethodDeprecation(String name) {
        "Implicitly resolving methods in the project hierarchy has been deprecated. " +
            "This will fail with an error in Gradle 10. " +
            "Method '$name' was not declared in project ':a' and was resolved from root project 'root'. " +
            "Consult the upgrading guide for further information: $DEPRECATION_DOC_URL"
    }

    private static String explicitApiDeprecation(String apiName, String memberKind, String memberName) {
        "Calling '$apiName' to retrieve $memberKind from the project hierarchy has been deprecated. " +
            "This will fail with an error in Gradle 10. " +
            "Tried to query root project 'root' for $memberKind '$memberName' from project ':a'. " +
            "Consult the upgrading guide for further information: $DEPRECATION_DOC_URL"
    }

    def setup() {
        settingsFile << """
            rootProject.name = "root"
            include("a")
        """
    }

    def "implicit property lookup from a child project is deprecated"() {
        given:
        buildFile << """
            ext.foo = "hello"
        """
        file("a/build.gradle") << """
            println("foo: " + foo)
        """

        when:
        executer.expectDocumentedDeprecationWarning(implicitPropertyDeprecation("foo"))

        then:
        succeeds("help")
        outputContains("foo: hello")
    }

    def "explicit #api on the child project is deprecated when resolved from parent"() {
        given:
        buildFile << """
            ext.foo = "hello"
        """
        file("a/build.gradle") << """
            println("result: " + $invocation)
        """

        when:
        executer.expectDocumentedDeprecationWarning(deprecation)

        then:
        succeeds("help")
        outputContains("result: $expected")

        where:
        api              | invocation             | expected | deprecation
        "findProperty()" | 'findProperty("foo")'  | "hello"  | explicitApiDeprecation("findProperty()", "property", "foo")
        "property()"     | 'property("foo")'      | "hello"  | explicitApiDeprecation("property()", "property", "foo")
        "getProperty()"  | 'getProperty("foo")'   | "hello"  | implicitPropertyDeprecation("foo")
        "hasProperty()"  | 'hasProperty("foo")'   | "true"   | implicitPropertyDeprecation("foo")
    }

    def "implicit method invocation from a child project is deprecated"() {
        given:
        buildFile << """
            def someMethod() { "hello" }
        """
        file("a/build.gradle") << """
            println("result: " + someMethod())
        """

        when:
        executer.expectDocumentedDeprecationWarning(implicitMethodDeprecation("someMethod"))

        then:
        succeeds("help")
        outputContains("result: hello")
    }

    def "no deprecation when the property is defined locally in the child project"() {
        given:
        buildFile << """
            ext.foo = "from-root"
        """
        file("a/build.gradle") << """
            ext.foo = "from-child"
            println("foo: " + foo)
        """

        expect:
        succeeds("help")
        outputContains("foo: from-child")
    }

    def "no deprecation when the property doesn't exist anywhere"() {
        given:
        file("a/build.gradle") << """
            println("missing: " + findProperty("missing"))
        """

        expect:
        succeeds("help")
        outputContains("missing: null")
    }

    def "no deprecation when the property is defined only in the child project"() {
        given:
        file("a/build.gradle") << """
            ext.foo = "child-only"
            println("foo: " + foo)
        """

        expect:
        succeeds("help")
        outputContains("foo: child-only")
    }

    def "NO_IMPLICIT_PARENT_PROPERTY_LOOKUP feature preview disables parent walking entirely"() {
        given:
        settingsFile << """
            enableFeaturePreview("NO_IMPLICIT_PARENT_PROPERTY_LOOKUP")
        """
        buildFile << """
            ext.foo = "from-root"
        """
        file("a/build.gradle") << """
            println("foo: " + findProperty("foo"))
        """

        expect:
        // No deprecation expected — the feature preview disables the parent walk at the source.
        succeeds("help")
        outputContains("foo: null")
    }
}
