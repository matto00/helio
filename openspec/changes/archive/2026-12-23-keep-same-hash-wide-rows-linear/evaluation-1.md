## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 3521bc5e65e7193f539468a0a184d4decf60493f (commits 9d923b9e6, 681d0cbc0, 3521bc5e6) against the live-resolved base
3d483a317c88075cdbaf85956f30953c76f4b27e (`resolve-review-base.sh`, origin/main). Backend and openspec only. No frontend file changed.

Fresh gate runs by this evaluator (logs in the main checkout, `.concertino/scratch/HEL-2234/eval1/`):

- `sbt testFull` in 6 shards (`HELIO_TEST_SHARD_INDEX=0..5`, `HELIO_TEST_SHARD_COUNT=6`, `nice -n 19 sbt -J-Xmx3g`, `HELIO_TEST_JVM_XMX=2g`,
  lane DB exported). All 1349 suites ran (215 + 226 + 227 x 4). 14,685 tests passed and **1 failed**, in shard 4:
  `ValueKeyedDifferentialSpec` "pivot should give today's rows, columns and order for any values". Every shard log names this worktree in its
  `set current project` line.
- The failure was re-run alone (`testOnly com.helio.domain.steps.ValueKeyedDifferentialSpec`). It is deterministic: it uses a seeded RNG and
  fails at the same trial (`valuekeyed-rerun.log`).
- Pre-commit hook steps, each run by hand with TMPDIR set to the hook scratch dir. `npm run lint` fails with 34 errors, and every one is in a
  gitignored rendered file under `scripts/concertino/` (`git check-ignore` confirms this). No other file has a lint error. The other 34 hook
  checks all exit 0: repo-integrity, typecheck, e2e/mcp types, format:check, schemas, spec-structure, openspec plus selftest, scala-quality,
  test-temp-dir hygiene, credential-leak, tokens, and the rest. `npm test` passes: root 140 suites / 1,423 tests, frontend 1,374 suites /
  13,753 tests. The executor's `-n` claim holds, and all three commit messages say so (CON-185).

### Phase 1: Spec Review — FAIL

Issues:

1. **An existing live spec is contradicted, and the change does not say so.** `openspec/specs/pipeline-value-keyed-steps/spec.md`, requirement
   "Value-keyed steps give the same output as before", says: "For any input rows, each of those steps [pivot included] SHALL produce the same
   output rows, in the same order, with the same values, as before". Its only exceptions are about numbers. The guard for that requirement is
   HEL-2222's `ValueKeyedDifferentialSpec`. It compares the printed form of each row, which includes the map class and the field order (`ValueDiffGen.show`).
   On a crowded pivot it now fails:
   `profile 0 trial 556 (n=150): "[LinkedName]Map{x_1.0=>Integer:1..." was not equal to "[Hash]Map{x_1.0=>Integer:1..." (ValueKeyedDifferentialSpec.scala:55)`.
   The rows are still equal as maps (line 54, `newRows shouldBe oldRows`, passed). Only the class and the field order of a crowded row differ,
   and design D3 chose that on purpose. But `proposal.md` lists "Modified Capabilities: (none)", the change carries no MODIFIED delta for
   `pipeline-value-keyed-steps`, and task 3.5's "existing specs of every touched file" set left this spec out. That is how the executor's
   "0 failed" claim missed it.
2. The ticket's ACs are otherwise met. Every named path was red on main in a raw runner file committed before any production edit (9d923b9e6
   has only tests and plan files) and is green after. Ordinary-data byte-identity is proved by `WideRowByteIdentitySpec`. No refusal or limit
   was added anywhere: `SourceReadLimits.tooManySameHash` is used only to pick the map class, never to refuse. The constraints hold: C1 (no
   path was dropped) and C2 (each write site has a G1 case, and reverting one turns only its own case red, `mut-revert-g1-site.txt`).
3. **Task 3.4 is marked done, but one mutation from design D10 is missing.** D10 says: "for D4/D6/S6 build the result as a VectorMap of the
   reversed pairs -> byte-identity red". `mutations.md` has the D4 mutation (rowToJsMap) and the D6 mutation (RowColumnOrder). It has no S6
   mutation (`InsightContextBuilder.rowJson`). So nobody has shown that the S6 identity test ("keep its fields in the order the previous insight
   pack printed them") can fail.

### Phase 2: Code Review — FAIL

Issues:

1. Gate failure: `ValueKeyedDifferentialSpec` is red. This is the same defect as Phase 1 issue 1.
2. Correctness and behavior preservation, checked by reading the code:
   - `rowToJsMap` / `SampleRowJson.encode` now use `transform`. For `HashMap` and `Map1..Map4`, `transform` keeps the iteration order that
     `map` gave. For `ListMap` and `VectorMap` both stay in their own factory. Top-level engine rows are never a `SortedMap`: `jsRowToRow` and
     `parseStaticRows` both end in `.toMap`. The design states this caveat.
   - `JsonTextLength.ofRow` counts the braces, n - 1 commas, and each `key:` plus its value. That equals `compactPrint.length` for every row,
     and the comma mutation shows it.
   - The `SchemaInferenceEngine.inferShallowFromJsObjects` plan correction preserves behavior. The accumulator updates are the same, the JsNull
     branch does the same thing (`put(key, prior)`), and the result is still `sortBy(_._1)` over unique keys. So the inferred field order is
     unchanged, and the map's iteration order never reaches the output. `mut-revert-schema.txt` shows R1 going red when this file is reverted.
   - `OutputSummaryReducer` keeps category order (sorted) and the order of rows inside each group. Both mutations prove it.
   - `LinkedNameMap` keeps the first position on a duplicate key, returns `Some(null)` for a present null value, stays `LinkedNameMap` through
     `map`, `++`, `filter` and `transform` (its `mapFactory`), and uses content equality and hashCode. Nothing in `src/main` Java-serializes
     rows (I searched for `ObjectOutputStream`, `Serializable` and `serialize-messages`, with no hits).
   - PivotStep still charges the budget in the same order, because the strict `List.map` evaluates in the same order as before. On the
     ordinary path the original code runs verbatim.
3. Standards: no new or touched file is over 400 lines. The largest is `SchemaInferenceEngine.scala` at 346 lines (it was 341). No inline
   FQNs, no dead code, no TODOs. `check:scala-quality` passes.
4. Evidence: every red, green and mutation `.txt` file is whole runner output. Each has the sbt banner, both project-path lines naming this
   worktree, the `MEASURED` lines and the ScalaTest totals, so none of them were retyped. The red runs fail on the CPU ratio, not on a refusal.
   R1 asserts success inside the timed block.

### Phase 3: UI Review — N/A

No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change. The route layer sends `RunResultResponse.rows` and the Output
rows page JSON out without rebuilding them, so the change has no visible effect in the UI.

### Overall: FAIL

### Change Requests

1. **Make `ValueKeyedDifferentialSpec` green again without hiding anything, and record the spec change.**
   (a) Add a MODIFIED delta for `pipeline-value-keyed-steps` under this change's `specs/`. It must add the one exception D3 creates: when more
   than 8 of a pivot's generated column names share one hash code, the row holds the same keys and values, but its map is insertion-ordered
   (index fields first, then the value columns in group order) instead of a `HashMap`. Correct `proposal.md`'s "Modified Capabilities".
   (b) Narrow `ValueKeyedDifferentialSpec`'s pivot case (around line 87) for exactly that case: when `SourceReadLimits.tooManySameHash` is
   true for the generated value-column names, assert Map equality with the old output, the `LinkedNameMap` class, and the new key order.
   Every other trial must still compare `showRows` text exactly. Add a guard that at least one crowded trial was actually hit, so the
   exemption is never vacuous.
   (c) Add `ValueKeyedDifferentialSpec` and every other spec under `domain/steps` that exercises `PivotStep` to task 3.5's run set. Re-run it
   and save the raw output.
   If the orchestrator thinks a field-order change on crowded pivot rows needs owner sign-off, raise it. The ticket's AC requires
   byte-identity only on ordinary data, and design D3 (skeptic CONFIRM) already chose this behavior. Either way, the live spec must not be
   left contradicting the code.
2. **Run the missing D10 order mutation for S6.** In `InsightContextBuilder.rowJson`, build the result as a `VectorMap` of the reversed pairs
   on the ordinary path. Run `WideRowByteIdentitySpec`, show "keep its fields in the order the previous insight pack printed them" going red,
   commit the raw output (for example `mut-order-insight.txt`), restore the file, and add a row to `mutations.md`.

### Non-blocking Suggestions

- R1/R2 are service-level probes. The stated reason is half wrong: the default per-user run limit is 10 per window
  (`PipelineRunGuardConfig.DefaultRateLimitPerWindow`, `PipelineRunGuardConfig.scala:28`), which allows four runs. The fallback is still
  acceptable, because the HTTP layer does not touch the rows: `RunResultResponse` goes through `jsonFormat12` as is. Correct the wording in
  the design Planner Notes and in the `WideRowRunSameHashSpec` scaladoc. Also fix the control figure in that file's comment ("about 0.36"),
  since the measured controls are 0.25 to 0.26.
- Name the out-of-scope sites in the PR body, as D2 requires. The main ones are `DataSourceWriteBackOps:141` (`.toMap` over the inferred
  fields) and the `row.getOrElse` lookups. A write-back from a crowded 16,000-column row is still quadratic there.
- R1 after the fix costs 270 ms (minimum) against 150 ms for the ordinary control. That is linear up to a log as the design allows, but the
  PR should say that the gap is the tree-bin `compareTo` cost.
