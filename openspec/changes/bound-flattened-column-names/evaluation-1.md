## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed: `bede554058b8566387e26f38dedcc1a64ef4dadc` against base `c4752535723f43631d372a0e052f1965a4f422f5`.

The production code is correct as far as I can find: no defect in the bound, the refusal or the output. The FAIL is for two spec guarantees that no test
protects (two mutations survived), one binding style rule, and one task ticked before it was done. All are small.

### Phase 1: Spec Review — FAIL
Issues:
- Task 3.6 is ticked, but its first half ("Merge origin/main (HEL-2203), re-run ...") has not happened: HEL-2203 is not on main and the branch has no merge. The sharded `testFull` half is true. (CR 4)

Checked and fine:
- AC1: names are charged before they are built, over the whole batch; the message is one constant with no key in it.
- AC2: `detectMapPaths` returns `Either`, and every production path to `leaves` goes through it: REST inference (two sites), SQL inference, preview, and the one `flattenedRows` helper for REST, SQL and BigQuery loads. `leavesUnclassified` / `flattenJsObjectUnclassified` have no production caller. Object-storage parsing (HEL-578) has no production caller of inference yet.
- AC3: `LegacyFlattening` matches the base commit's `detectMapPaths`, `leaves`, `walk`, `displayName` and `splitCamel` (read side by side), so the 600-batch comparison is against the old code. See CR 1 for the case it never reaches.
- AC4: see the red run below.
- SQL and BigQuery refusal without a test: this does not matter. Neither can be refused. `SqlConnectorDriver` never yields a nested object, and `BigQueryTypes.cellValue` turns a RECORD or repeated column into JSON text, so their rows are flat, and top-level names cost 0. Both use the same helper as REST.
- No scope creep. The API contract skill file is updated. No migration, schema or route-shape change.

### Phase 2: Code Review — FAIL
Gates I ran myself:
- `sbt testFull`, 16 shards, all exit 0: 13,965 succeeded, 0 failed (15 canceled, the same counts as the executor's run).
- Focused run (flattening, inference, connectors, engine, read limits): 703 succeeded, 0 failed.
- Hook steps other than eslint and jest: typecheck, helio-mcp types, format, schemas, spec structure, openspec, ci-complete, dependabot, cloud-run-cpu, scala-quality, temp-dir hygiene, the e2e path/cleanup/boot-wait checks, credential leak, api-url and tokens all pass. I did not run `check:e2e-types`, `check:eslint-ts-rules` or the `:selftest` steps; the diff has no TypeScript or script file. The skipped hook (CON-313) is disclosed in the commit message I read (`e4d49e6c1`).

Executor claims I re-ran:
- Red run: at `e4d49e6c1` (production code identical to base) I get the same 11 of 12 failures, all on assertions, including 141.9 GB allocated for one refused batch. Assertion line numbers differ by one from `red-run.txt`; the messages are the same.
- Evidence files: the committed red, measurement and mutation outputs are byte-identical to the runner files in scratch, and each mutation file shows the failures `mutations.md` names.
- Measurements: 16 at once (CJK schema; control-character schema and rows) all ok; 930,000 fields flat and nested with capitals ok; added time 8.0 to 20.2 per cent. These agree with `measurements.md`. I did not repeat the Sleeper read.

Mutations I applied in a scratch worktree (now removed), against `FlattenedName*`, `JsonFlattenerSpec` and `SchemaInferenceEngineSpec`:

| Mutation in `JsonFlattener.scala` | Result |
| --- | --- |
| Walk count reset per row | caught (3 tests) |
| The dot not counted | caught (4 tests; run stopped by me while it formatted a huge failure message) |
| Last depth level not classified | caught (1 test) |
| Dedupe keeps the FIRST pair, not the last (`getOrElseUpdate`) | **survived, 68 of 68 pass** |
| Walk pass does not descend to the last depth level (`MaxDepth - 2`) | **survived, 68 of 68 pass** |

Issues:
- The spec delta says that when paths collide, "which value wins ... SHALL be unchanged", and this change rewrites exactly that fold. Nothing tests it. The existing collision tests check only that one pair remains and that the choice is stable, and the generated batches do not produce a collision whose winner matters. (CR 1)
- The repeated-text bound at the last depth level is untested. If the walk stopped one level early, many rows sharing one deep long path would be unbounded again, because the distinct total counts shared names once. (CR 2)
- Inline fully-qualified names, against CONTRIBUTING.md "Imports & Qualifiers" ("never inline a fully-qualified name when an `import` would do"). `check:scala-quality` does not list `java.lang.` or `java.nio.file.`, so it stays green. (CR 3)

### Phase 3: UI Review — N/A
No frontend, `ApiRoutes.scala` or `schemas/` file changed. The spec delta is backend behaviour with no visible surface; the routes are covered by `FlattenedNameBoundPreviewSpec`.

### Overall: FAIL

### Change Requests
1. `backend/src/test/scala/com/helio/domain/engine/FlattenedNameUnchangedSpec.scala`: compare `JsonFlattener.leaves` with `LegacyFlattening.leaves` on colliding paths with different values. Include both orders, `{"a.b": 1, "a": {"b": 2}}` and `{"a": {"b": 2}, "a.b": 1}`, and one with more than four top-level keys (a hashed map, so another iteration order). Also make the generator produce collisions and assert that it did, as `withMaps` does. Show that changing `deduped.put` to `getOrElseUpdate` (`JsonFlattener.scala:190`) fails, and add that row to `mutations.md`.
2. `backend/src/test/scala/com/helio/domain/engine/FlattenedNameBoundarySpec.scala`: add a many-rows batch whose only names past the allowance are fields at the last depth level (the `atDistinctLimitDeep` chain, few fields, many rows), with the distinct total far under its limit and the repeated cost over 4,194,304, and expect the refusal. Show that changing `depth < MaxDepth - 1` to `MaxDepth - 2` in `charge` (`JsonFlattener.scala:133`) fails, and add that row to `mutations.md`.
3. Remove the inline fully-qualified names this change adds: `SchemaInferenceEngine.scala:101` (`new java.lang.StringBuilder`; Scala's own `StringBuilder`, already used in this file, does the job, or import with a rename), and in `backend/src/test/scala/com/helio/testsupport/NameBoundMeasure.scala` the `java.lang.StringBuilder` in `body` and `java.nio.file.Files` / `java.nio.file.Paths` in the `file` mode.
4. `tasks.md` 3.6: untick it, or split it, until HEL-2203 has been merged in and the affected specs and `testFull` have been re-run on the merged tree.

### Non-blocking Suggestions
- Task 3.3 says a run logs the message naming the source. The new specs check the exception from the engine load, not a run record. The existing `SourceReadLimitException` handling carries it from there, so this is a wording gap, not a defect.
- `NestedNameBatches.flatLongKey` has no caller in the new specs; drop it if nothing uses it.
- In the exact-boundary read-path test, a wrong result makes ScalaTest format a 65,536-field value for more than ten minutes. Asserting on `isLeft` and the message would make a future failure quick to read.
- `measurements.md` (iii) states one iteration at 26.3 per cent, above the 25 per cent bound, and passes on the mean. That is disclosed, and my four iterations stayed under it.
