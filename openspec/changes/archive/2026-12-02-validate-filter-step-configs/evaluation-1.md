## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `c3b59da9a1216d02f9d96d6dc33b62193df39378` (red `7d0f151b5` + implementation `c3b59da9a`) against the
live-resolved base `8d6033168141bfa17d09b4e6875b48ca10e7442e` (`resolve-review-base.sh`, origin/main).

### Fresh gate runs (evaluator's own, in WORKTREE_PATH)

| Gate | Result |
|---|---|
| `sbt -J-Xmx3g testFull`, 7 shards (`HELIO_TEST_SHARD_INDEX=0..6`, `HELIO_TEST_SHARD_COUNT=7`, nice 19, `ANTHROPIC_API_KEY=` empty) | all exit 0: 765 + 1527 + 1450 + 1713 + 2095 + 1903 + 1573 = 11,026 succeeded, 0 failed, 5 canceled |
| All 7 new backend specs present in the shard output | FilterConfigWriteProblemSpec, FilterConfigWriteSurfacesSpec, FilterConfigRestorePathsSpec, FilterConfigProposalAnalyzeSpec, DraftDiffFilterSpec, DraftFilterUndoSpec, StepTypeContractSeamSpec: all ran and passed |
| `cd frontend && npm ci` (C16) | exit 0 |
| root `npx jest --maxWorkers=3` (helio-mcp + root; lane DB env) | 95 suites, 1048 tests passed |
| `npm --prefix frontend test -- --maxWorkers=3` | 961 suites, 11,230 tests passed |
| `npm run lint` / `format:check` / `typecheck` | exit 0 / exit 0 / exit 0 |
| `npm --prefix frontend run build` | exit 0 |
| `check:scala-quality`, `check:schemas`, `check:openspec`, `check:spec-structure`, `check:test-temp-dir-hygiene` | all exit 0 |
| e2e `e2e/hel1631-draft-mode.spec.ts --project=dev --workers=1` (lane DB `helio_hel1766`, DEV_PORT 7198) | 10 passed (1.1m) |

**The 5 canceled tests (the executor's question).** They are opt-in measurement tests that cancel themselves with
`assume(...)` unless `HELIO_MEASURE=1` is set: `DatasetWriteSubmitLatencySpec` (3, "report-only; HELIO_MEASURE=1"),
`OutputFilteredMetricMeasurementSpec` (1, "add no more than 500 ms (median of 20)") and `RunPathHeapSpec` (1, "stay at
or under 192 MB"). They exist on main, are cancelled on every local and CI run without the variable, and touch neither
filters nor step-config writes. Not related to this change.

### Phase 1: Spec Review — FAIL

- AC1 write-time rejection: PASS on every surface. Live probe against the lane backend: `neq` → 422
  `conditions[0].operator 'neq' is not supported; supported operators: ...`; flat shape → 422 naming only the
  `field`/`operator`/`value` vocabulary, no request value; a 45-character operator → 422 with the token omitted; a
  valid filter → 201. Every surface in `evidence/write-path-enumeration.md` routes through
  `StepConfigWritePolicy.problem`/`rawConfigProblem`; I found no bypass.
- AC1 "analyze reports an invalid stored filter config": the behavior works. A stored `neq` filter (written straight
  to the lane DB) produced the `invalid-filter-config` warning, no `validationError`, an unchanged `costVerdict`, and a
  run that kept its old behavior (200, 0 rows). The warning shows on the StepCard in the UI. **But the API contract
  was not updated (see CR1)**, so the analyze response now breaks its own committed schema.
- AC2: PASS. Claude Code 2.1.333 caps at 4096 (evidence/description-limit.md). `add_pipeline_step` is 23,969
  characters. The filter contract is the first catalogue entry and starts around character 579, so a 4096-truncating
  client still sees the whole filter contract (1,053 characters) plus the type list and the `describe_step_type`
  pointer. `describe_step_type({type:"filter"})` returns the full contract untruncated in the tool result. The test
  fails if an operator, the shape, the prefix limit or a kind name drifts, and the mutation evidence shows it going red.
- AC3: PASS. `FilterStep.SupportedOperators` is defined where the evaluator is, with no `neq` alias.
  `AssistantStepSchemas`, `SingleRowShape` and the Spark path read it. The guard against drift is weaker than design
  D1 claims (CR3).
- AC4: PASS. Load, run, untouched draft re-save, echoed-config update (live: PATCH with the stored config → 200),
  patch-set undo (edit and delete), apply rollback and draft-save undo are all covered by DB-backed specs.
- AC5: PASS. `FilterConfig.operatorsSeam.test.ts` and the filter editor jest pass. The reused e2e really does save a
  filter: the "Save & run" test edits the filter's value through the editor, the save goes through
  `POST /draft/save` (200, one journal row) and `DraftDiff`'s `ClientWrite` validation, and the test then undoes it
  through the restore path.
- AC6: PASS with a disclosed gap. The backend red is committed (`red-backend.txt`, 847 lines) and there are 5 backend
  plus 3 MCP mutations. The MCP red (`red-mcp.txt`) is a compile failure (TS2307 missing module), not a behavioral
  red. That is acceptable because the three MCP mutation files show the tests going red on behavior. The PR should
  say so.
- AC7: HEL-617 is covered (`splittext`/`extractheadings`/`chunkbytokencount` are now documented). The
  `chartOptions.bar.stacked` cousin is noted in design.md and was not expanded. Both still need to be stated in the PR.
- `groupby` / Authorable: correct. `PipelineStepKind.Authorable` (PipelineStep.scala:418) excludes only `groupby`
  (`GroupByStep.scala:95`; the "`join` and `groupby`" comment at PipelineStep.scala:209 is out of date, since join is
  authorable). So 27 − 1 = 26 kinds. No step-writing description still lists `groupBy` or any kind the backend
  rejects: a grep of `helio-mcp/src/tools/*.ts` finds `groupBy` only as aggregate's config key.
- Spec divergence: `specs/mcp-step-type-docs/spec.md` requires the lookup to return, for every step type, "keys,
  allowed values, defaults, and at least one valid example". 16 of the 26 `STEP_TYPE_DOCS` entries have no example
  (CR2).
- Scope: no creep. Sibling-lane files (`helioApi.ts`, source routes) are untouched (C17).
- CONSTRAINTS C1–C19: honored in the diff. C19: no touched file grows past 400 lines (`DraftDiff` 443 → 396 by
  splitting out `DraftStepConfigs`, `write.ts` 1186 → 1010, `stepTypeDocs.ts` new at 318, `PipelineService` 475
  unchanged).

### Phase 2: Code Review — FAIL

- CONTRIBUTING [mechanical]: lint and scala-quality are clean. The soft line-budget warnings are all on files that
  were already over budget on main.
- Security: the restore exemption cannot be reached from any route or request body.
  `StepConfigWritePolicy.RestorePriorStored` is `private[services]` (StepConfigWritePolicy.scala:15), so code in
  `com.helio.api` cannot name it. Its only callers are `PatchSetUndoRestorers.scala:106,140`,
  `PatchSetApplyRollback.scala:161,259` (both use server-journaled priors), `DraftStepConfigs.normalize`, which gets
  `restoring = allowExplicitIds` from `DraftSaveMode.Restore` (set only in `DraftRestore.scala:47`; the public route
  uses `DraftSaveMode.Public`), and the same-as-stored update path. That path compares parsed raw JSON with
  `encode(existing)`, never decode-then-re-encode, and m5 is red for that. The Spark path (not live) stops
  interpolating unknown operators into SQL.
- No-echo (HEL-1924/1937): messages carry only the path, our own vocabulary, a count of unexpected keys, and an
  operator token of at most 32 characters with no ISO-control characters. Specs assert that field names, values and
  unexpected key names are not echoed. Observation: a printable token such as `<img src=x onerror=1>` (21 characters)
  is echoed. It is JSON, and React renders it as text, so this is within the design. See the suggestions.
- Type safety / contract: CR1 (analyze warning code missing from the schema and both client unions).
- Correctness: CR4 (`describe_step_type` with prototype keys).
- Tests meaningful: CR3 (the "set and evaluator cannot drift" guard is not actually there).

### Phase 3: UI Review — PASS

Triggered by `frontend/**` (one new test file). I ran it in my own headless Chromium (not the shared Playwright MCP
browser, because its localhost cookies are shared across ports and logging in there could log another lane out),
against the servers I started with `start-servers.sh` on 7198/10105 with the lane DB and `ANTHROPIC_API_KEY=` empty.
Both processes were freshly started from this worktree. I stopped them with `stop-servers.sh` and deleted the
throwaway user, pipeline and source by exact id through `userCleanupCore.buildUserDeleteSql` (verified 0 rows remain).

- Happy path: the e2e above (10/10), covering filter edit, Save & run, Undo and Discard.
- Unhappy path: a stored `neq` filter renders, and the StepCard shows "Check before running (these don't block runs)"
  with the warning text. Screenshot:
  `/home/matt/Development/helio/.concertino/runs/HEL-1766/evidence/.concertino/scratch/HEL-1766/eval-ui-1440.png`.
- Breakpoints 1440 / 1100 / 768 / 375: no horizontal overflow. At 768 and 375 the step row shows the warning icon and
  the detail opens on tap (existing phone layout).
- Console: one 404 per load, for `GET /api/pipelines/:id/schedule`. That is the existing "no schedule" response for
  a pipeline with no schedule, unrelated to this change. No page errors.

### Overall: FAIL

### Change Requests

1. **Analyze warning contract not updated (API contract / schema drift).** The backend now emits
   `code: "invalid-filter-config"` (`AnalyzeSchemaWarnings.scala:44`, used at :167), but the closed enum at
   `schemas/pipelines/pipeline-analyze-response.schema.json:60-67` does not list it. A real analyze response for a
   pipeline with a stored `neq` filter fails ajv validation against that schema: `/warnings/0/code must be equal to
   one of the allowed values`. Evidence:
   `/home/matt/Development/helio/.concertino/runs/HEL-1766/evidence/.concertino/scratch/HEL-1766/eval-analyze.json`
   and `.../eval-analyze-schema-check.txt`. Fix in this PR:
   - add `"invalid-filter-config"` to that enum;
   - add it to `frontend/src/features/pipelines/types/pipelineStep.ts:645` `AnalyzeWarningCode` and to
     `helio-mcp/src/types.ts:739` `AnalyzeWarning.code`;
   - list it in the `AnalyzeWarningResponse` doc comment (`PipelineAnalyzeProtocol.scala:251-257`);
   - list it in the warning-code lists that agents read: `analyze_pipeline` (`helio-mcp/src/tools/read.ts:185-194`)
     and `analyze_pipeline_proposal` (`helio-mcp/src/tools/pipelineProposal.ts:187`). Without this an agent has no
     documented reason to look for it, which is half of the ticket's "analyze flagged neither".
   - add a schema-validation assertion on a real analyze response that carries the warning, e.g. in
     `FilterConfigWriteSurfacesSpec` "keep loading, stay runnable ... only WARN", validate the route body with
     `JsonSchemaValidation.compile("pipelines/pipeline-analyze-response.schema.json")` as
     `PipelineAnalyzeRoutesSpec.scala:707` does. Show it red before the enum fix.
2. **Spec divergence: lookup entries without an example.** `specs/mcp-step-type-docs/spec.md` (Requirement 1) says
   the lookup returns "at least one valid example" for every step type. These 16 `STEP_TYPE_DOCS` entries in
   `helio-mcp/src/tools/stepTypeDocs.ts` have none: compute, datebucket, pivot, window, unpivot, dedupe, fillnull,
   stringops, union, lookup, join, assert, upsertsource, convertformat, analyzewithai, generatetext. Either append an
   `Example: {...}` to each (preferred; take each from the step's codec/spec fixtures, so the example is a config the
   backend accepts) and add a test in `stepTypeDocs.test.ts` that every entry contains `Example:`, or narrow the spec
   text to what is implemented. Do not leave the spec claiming something that is not there.
3. **The guard against drift between the operator set and the evaluator is not there.** Design D1 says "a test
   evaluates every member [of SupportedOperators] against a satisfying row and expects true", but
   `FilterConfigWriteProblemSpec.scala:18` uses a hand-kept `engineOperators` list, and "keep a row that satisfies
   it" (:28-40) lists the operators by hand. Adding an operator to `FilterStep.SupportedOperators` with no `match` arm
   (it would then fall to `case _ => false` at FilterStep.scala:147, exactly the `neq` bug class) passes every
   backend test once the fixture is regenerated. Fix: assert `engineOperators shouldBe FilterStep.SupportedOperators`,
   or drive the satisfying-row test from `FilterStep.SupportedOperators` with a per-operator satisfying condition, so
   a member with no satisfying row fails. Record that mutation going red.
4. **`describe_step_type` returns garbage for inherited keys.** `describeStepType` at `stepTypeDocs.ts:288` does
   `STEP_TYPE_DOCS[type]` on a plain object literal. With `type = "toString"` / `"constructor"` / `"__proto__"` it
   returns `isError: false` with `content[0].text` set to a function or an object (verified with tsx). Use
   `Object.hasOwn(STEP_TYPE_DOCS, type)` (or a `Map`) and add a test case for `"toString"`.

### Non-blocking Suggestions

- `FilterConfig.operatorsSeam.test.ts` `findRepoRoot` recurses forever (stack overflow) if `shared-test-fixtures` is
  ever missing. `path.dirname("/") === "/"`, so stop when `dirname(dir) === dir`.
- Operator echo: consider restricting the echoed token to a conservative character class (for example no `<>"'`
  backticks), so a 21-character HTML fragment is not reflected even into JSON. This is within the current design, so
  it is optional.
- `PipelineStep.scala:209` still says "`join` and `groupby` are the two declared exceptions"; only `groupby` is.
  Out of scope, worth a one-word fix if the file is touched.
- The PR body should state: 422 rather than the brief's 400 (draft save keeps 400); duplicating a legacy invalid
  filter is refused with 422 (as cast is); the MCP red was a compile failure (behavioral red is in the mutations);
  HEL-617 is covered; the `chartOptions.bar.stacked` cousin was not touched; and the restore exemption also fixes the
  same latent restore refusal for `cast`.

### Follow-up candidates (not filed)

- `chartOptions.bar.stacked` unchecked on `add_output` (ticket cousin).
- Concise `get_workspace_context` drops step configs.
- Whether runs should refuse stored invalid filters (design alternatives B/C), using prod counts.
- Prod flat-shape residue is indistinguishable from an empty filter (design D3).
- The client draft-preview evaluator's own operator switch (`frontend/.../evaluator/steps/filterSort.ts`) is not on
  the shared seam fixture.
