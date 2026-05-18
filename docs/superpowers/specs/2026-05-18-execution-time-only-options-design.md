# Execution-time-only task options for the configuration cache

**Status:** Draft
**Author:** brainstormed via Claude session, 2026-05-18
**Branch:** `wm2026/cc/execution-time-only-options`
**Related issues:** gradle/gradle#26206, gradle/gradle#24550

## Problem

The configuration cache key includes the full requested-task-name token list from `StartParameter`. CLI options whose values are applied at task *execution* time (notably `Test.tests`) end up in the key alongside the task names, so invocations that differ only in those values produce different keys and never reuse a cached entry.

Today, `./gradlew :test --tests A` and `./gradlew :test --tests B` re-configure from scratch each time, even though the configuration is identical.

The current branch addresses this with a hardcoded `ExecutionTimeOnlyOptions.NAMES = setOf("tests")` set, stripping those tokens from the key. That works for `Test.tests` but is a code smell: it cannot grow without Gradle releases, and it has no contract with the task type — any task that happens to declare a `--tests` option would have it stripped regardless of semantics.

## Goal

Replace the hardcoded option-name list with an annotation-driven mechanism. The single source of truth for whether an option is execution-time-only is the `@Option` declaration on the task type. Built-in tasks (e.g., `Test`) opt in via the same mechanism as third-party plugins.

## Non-goals

- Eliminating the per-build cold-start cost (first invocation in a project gets no strip).
- Avoiding the "ping-pong" failure mode when two tasks in the same invocation declare an option with the same name but different execution-time contracts (see [Failure modes](#failure-modes)).
- Composite builds. Included builds are explicitly out of scope for v1; see [Composite builds](#composite-builds).

## Constraint that shapes the design

The CC key is computed *before* any project is configured. At that point we have:
- The CLI token list from `StartParameter.requestedTaskNames`.
- No project model, no task instances, no annotation metadata.

To strip a token based on an annotation, we need a side channel that survives across invocations and tells the key calculator which option names are candidates. That side channel is the **manifest** described below.

Validation that the stripped tokens *actually* corresponded to execution-time-only options on the resolved task types happens at CC load time, when types are known.

## Architecture

Four moving pieces. Three are new.

### 1. Annotation API (new, public)

Add a single boolean field to `@Option`:

```java
public @interface Option {
    String option() default "";
    String description();
    /**
     * When true, this option's value is applied at task execution time rather than
     * configuration time. The configuration cache may reuse cached configurations
     * across invocations differing only in this option's value. The annotated
     * property must not be read during task configuration.
     *
     * @since 9.6
     */
    boolean executionTimeOnly() default false;
}
```

Backwards compatible — every existing `@Option` declaration defaults to `false` and behaves as before.

`OptionReader` / `OptionDescriptor` plumb the value through. `OptionDescriptor.isExecutionTimeOnly()` returns the annotation value. The getter is internal; only the CC machinery reads it.

`Test.tests` (`org.gradle.api.tasks.testing.Test`) gets `@Option(executionTimeOnly = true)` added in the same change.

### 2. Per-project manifest (new, internal)

A small persisted file recording the union of option names declared `executionTimeOnly = true` by any task ever configured in this project.

**Location:** `<root>/.gradle/configuration-cache/execution-time-only-options.txt`. Alongside, not inside, individual CC entries.

**Format:** One option name per line, UTF-8, sorted. Optional header line for forward-compatibility.

**Write path:** At the end of a successful configuration (`Store` or `Update` cacheAction), walk all configured tasks across the build tree, collect option names where `OptionDescriptor.isExecutionTimeOnly() == true`, write the union atomically (temp file + rename).

**Read path:** `ConfigurationCacheKey.appendRequestedTasks` reads the file. Missing, unreadable, or malformed → empty set → no stripping.

**Lifecycle:** Never explicitly invalidated. Stale entries are harmless: stripping an option name no user passed is a no-op. A plugin's options stop appearing in the manifest the next time configuration runs without that plugin applied.

### 3. Annotation-driven key-time strip (modified)

`ConfigurationCacheKey.appendRequestedTasks`:

```kotlin
val candidateNames: Set<String> = ExecutionTimeOnlyOptionsManifest.readOrEmpty(...)
val strippedTaskNames = ExecutionTimeOnlyOptions.stripFrom(requestedTaskNames, candidateNames)
putAll(strippedTaskNames)
```

`ExecutionTimeOnlyOptions` keeps its `stripFrom` and `extractFrom` helpers but takes the candidate set as a parameter. The hardcoded `NAMES` constant is deleted.

### 4. Load-time validation (modified, moved earlier)

Validation runs **during** work-graph deserialization, before any task is bound to the build's lifecycle. Implemented inside the work-graph codec (or in a hook the codec calls), so a validation failure short-circuits the load entirely.

For each `LocalTaskNode` being deserialized:
- Get the task's options via `TaskOptionsGenerator.generate(task, optionReader)`.
- Intersect their names with the candidate names extracted from the current invocation's `requestedTaskNames`.
- For each option in the intersection, require `isExecutionTimeOnly() == true`.
- If any option fails the check, throw `ExecutionTimeOnlyOptionsValidationException` (new, internal).

The exception is caught by the orchestrator (`DefaultConfigurationCache.loadOrScheduleRequestedTasks` or its caller), which transitions the cacheAction from `Load` to `Store` and continues with full configuration. The transition emits an INFO-level log message:

> `Configuration cache entry discarded: task ':x' declares option '--y' as not execution-time-only, but the entry was hashed assuming it is.`

This log line is the test hook (see [Tests](#tests)).

If validation passes, the existing re-apply logic (`CommandLineTaskConfigurer.configureTasks`) runs as today, scoped to `LocalTaskNode`s only. The composite-build narrowing already in place stays.

## Composite builds

V1 scope excludes included-build participation in this optimization. Rationale:

- The manifest is per-root-build. Included builds have their own `.gradle/` directories and their own configuration phases.
- Cross-build manifest aggregation introduces lifecycle questions (which manifest contributes to whose key) that we don't need to answer to ship the common case.
- The current branch's `LocalTaskNode` narrowing (in `ConfigurationCacheState.applyExecutionTimeOnlyOptions`) already prevents cross-build dereferences. We keep that.

Concretely: when computing the root build's CC key, only the root build's manifest is consulted. Included-build invocations through the root (e.g., `:app:test --tests X` where `app` is an included build) do not get the strip optimization. The CLI tokens for cross-build tasks pass through to the key unchanged.

This is a deliberate v1 limitation. The cross-version regression spec `TestLauncherCompositeBuildCrossVersionSpec` continues to assert the older "no CC reuse for BUILD_LAUNCHER + composite + --tests" shape via the `targetLacksTestsFlagCcReuseFix()` helper, which now correctly describes both the legacy-Gradle case *and* this v1's intentional scope.

## Failure modes

### Cold start

First invocation in a project: manifest does not exist, no strip, key includes raw `--tests A`. Second invocation: manifest exists (written at end of build 1), key strips. But the stored entry from build 1 was keyed with the raw tokens, so build 2 misses anyway. Build 3 onward gets the benefit. Two-build warmup is documented behavior.

### Plugin added

A new plugin contributes a task with `@Option(executionTimeOnly = true, option = "foo")`. First build with the plugin: option name not yet in the manifest, `--foo` not stripped, no reuse on `--foo` value changes. Second build onward: manifest contains `"foo"`, normal optimization.

### Plugin removed

Manifest still contains the removed plugin's option names. Stripping them targets tokens no one is passing. No-op. Self-heals on next configuration (manifest is rewritten with the smaller union).

### Option-name collision: ping-pong

Two tasks scheduled in the same invocation, both declaring an option of the same name, one with `executionTimeOnly = true` and one without. Example:

- `:test` (Test type, `tests` is execution-time-only).
- `:myCustomTask` (other type, `tests` is config-time).

Once the manifest contains `"tests"`:
1. Key calculation strips `--tests <value>` for both invocations.
2. Two invocations with different `--tests` values for `:myCustomTask` produce the same key. Lookup hits.
3. Load-time validation finds `:myCustomTask` recognizing `tests` without `executionTimeOnly = true`. Validation fails.
4. Load is discarded. Full configuration runs. Entry is stored under the same key, overwriting the rejected one.
5. Next identical invocation repeats steps 2-4 indefinitely. The CC never sticks for this task graph.

Correctness is preserved (full reconfigure applies the correct value at config time). Performance is worse than no optimization at all (extra disk I/O for the rejected hit). This is accepted v1 behavior on the assumption that option-name collisions across execution-time and config-time contracts are vanishingly rare.

The mitigation if it bites in practice: enrich the manifest to `Map<TaskPath, Set<OptionName>>` and parse the token list by task position, so the strip is task-aware. Out of scope for v1.

### Manifest corruption

Treat as missing. Log at DEBUG. No-op on the key.

## Tests

Three buckets. All assertions on the ping-pong demos use `--info` level logging — the INFO log line emitted at validation rejection (see "Load-time validation" under Architecture) is the observation point.

### A) Unit + functional — annotation plumbing

`OptionReaderTest` (extended):
- A task type with `@Option(executionTimeOnly = true)` produces an `OptionDescriptor` with `isExecutionTimeOnly() == true`.
- A task type with `@Option` (default) produces `isExecutionTimeOnly() == false`.
- All existing test cases still pass (backwards compatibility).

### B) Integration — CC behavior

New test class: `ExecutionTimeOnlyOptionsIntegrationTest` (location TBD at plan time; likely `:configuration-cache:integTest`).

Fixture: two tasks in the same project:

```groovy
class MyTestLikeTask extends DefaultTask {
    @Input @Option(option = "tests", executionTimeOnly = true, description = "...") String tests = ""
    @TaskAction def run() { println "MyTestLikeTask tests=${tests}" }
}
class MyCustomTask extends DefaultTask {
    @Input @Option(option = "tests", description = "...") String tests = ""
    @TaskAction def run() { println "MyCustomTask tests=${tests}" }
}
```

Tests, each run with `--info` and asserting the second invocation's log content:

| # | Scenario | Inv 1 args | Inv 2 args | Assertion on Inv 2 |
|---|---|---|---|---|
| B1 | Pure executionTimeOnly, value change | `:myTestLike --tests A` | `:myTestLike --tests B` | Cold miss expected for B1's Inv 1; the actual CC-reuse assertion is on a B1b that runs Inv 1 *twice* to warm, then runs Inv 2. B1b Inv 2 log contains "Reusing configuration cache." |
| B2 | Pure config-time, value change | `:myCustom --tests A` | `:myCustom --tests B` | If `MyTestLikeTask` is never configured in this project, the manifest stays empty, the key includes raw `--tests` tokens, and value changes produce different keys — every invocation misses. Assertion: Inv 2 log contains "Calculating task graph as no cached configuration is available" and does NOT contain "Reusing configuration cache." |
| B3 | Ping-pong, identical invocations | `:myTestLike --tests A :myCustom --tests 7` | (identical) | After warmup, third identical invocation logs the validation-rejection INFO message and the "Calculating task graph as no cached configuration is available" message. |
| B4 | Ping-pong, executionTimeOnly value change | `:myTestLike --tests A :myCustom --tests 7` | `:myTestLike --tests B :myCustom --tests 7` | Same INFO rejection log on Inv 2 (and subsequent). |
| B5 | Correctness: config-time value still takes effect | `:myTestLike --tests A :myCustom --tests 7` | `:myTestLike --tests A :myCustom --tests 8` | Inv 2 stdout contains `MyCustomTask tests=8` (proves full reconfigure ran, not just re-apply of execution-time tokens). |
| B6 | Cold start, two-build warmup | brand-new project, `:myTestLike --tests A` | identical | Inv 1: cold miss, manifest written. Inv 2: still miss (stored entry from Inv 1 was raw-keyed). Inv 3: hit, validates, reuses. Assertion: only Inv 3 logs "Reusing configuration cache." |
| B7 | Plugin removal | run B1b to populate manifest, remove `MyTestLikeTask` from the build, run `:help` to trigger a fresh configuration | — | Manifest is rewritten with an empty set (no task with `executionTimeOnly = true` is configured). Subsequent runs with only `:myCustom` behave as B2 — no strip, every value change misses. |
| B8 | Manifest deletion | run B1b to populate, `rm` the manifest file, re-run | — | Cold-start behavior re-applies (two-build warmup). |

### C) Cross-version regression

Existing `TestLauncherCompositeBuildCrossVersionSpec` (composite + `--tests`) must continue to pass against current Gradle. Since v1 does not strip for composite builds (see [Composite builds](#composite-builds)), the assertion shape stays whatever it is post-this-design-implementation:

- The `targetLacksTestsFlagCcReuseFix()` helper, currently keyed on `>= 9.6.0`, may need to be revisited. If v1 explicitly does NOT optimize composite, the spec's "current Gradle reuses CC" assertion (the one we recently changed) becomes wrong. **Open at plan time:** decide whether to roll back the composite-spec assertion change, leave it asserting reuse and accept that composite remains an unfixed case until v2, or split the assertion further.

## Implementation outline

(High-level only; the implementation plan is a separate document.)

1. `@Option` annotation field + `OptionDescriptor.isExecutionTimeOnly()`. Backwards-compatibility unit tests.
2. `Test.tests` getter annotated.
3. Manifest reader/writer in a new utility (`ExecutionTimeOnlyOptionsManifest`?). Atomic write, missing-file tolerance.
4. Write hook: at end of successful configuration (Store / Update), collect and persist.
5. Key strip: `ConfigurationCacheKey.appendRequestedTasks` reads manifest, calls `ExecutionTimeOnlyOptions.stripFrom(tokens, candidates)`.
6. Validation: inside the work-graph codec deserialization path, throw `ExecutionTimeOnlyOptionsValidationException` on first failure.
7. Orchestrator catch: `DefaultConfigurationCache.loadOrScheduleRequestedTasks` (or caller) catches the exception, transitions Load → Store, emits the INFO log line, continues with full configuration.
8. Re-apply (existing logic): unchanged except already-scoped to `LocalTaskNode`.
9. Delete `ExecutionTimeOnlyOptions.NAMES`.
10. Tests per [Tests](#tests).

## Open questions for the implementation plan

1. The precise hook for the manifest write — `BuildTreeFinishExecutor` is a candidate; need to verify it sees the full configured task set across the build tree.
2. The exception-catch site — exact frame in `DefaultConfigurationCache` or its caller; need to ensure the partially-loaded state is cleanly discarded before falling through to Store.
3. Whether `TaskOptionsGenerator.generate(task, optionReader)` is callable inside the codec's deserialization scope or whether validation needs to defer until after individual node deserialization completes (but before the work graph is committed).
4. Test-fixture location: `:configuration-cache:integTest` vs. a new module. Likely the former.
5. Manifest format header line — yes/no, what version.

## Risks

- **Behavior regression for `Test.tests` users**: the cold-start two-build warmup means upgrading users see one extra cold build per project before the optimization kicks in. Minor.
- **Validation cost on every CC load**: O(scheduled-tasks × options-per-task). Bounded by the option-discovery work that already happens. Should be a fraction of a millisecond.
- **Manifest contention** in heavily-parallel multi-project builds writing the manifest at the end of configuration. Atomic rename mitigates.
- **The ping-pong**: documented and tested (B3, B4). If it bites users in the wild, the mitigation path (richer manifest) is well-understood.
