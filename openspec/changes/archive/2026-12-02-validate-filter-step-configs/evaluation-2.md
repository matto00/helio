## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `8207a5edb550362a0552a34c3657bb0f4c2f71cb` (cycle-2 commit on top of `c3b59da9a`). The base was resolved
live with `resolve-review-base.sh`: `8d6033168141bfa17d09b4e6875b48ca10e7442e`. Cycle-1 change requests are in
evaluation-1.md.

### Fresh gate runs (evaluator's own, in WORKTREE_PATH)

| Gate | Result |
|---|---|
| Full backend `sbt -J-Xmx3g testFull`, 7 shards (`HELIO_TEST_SHARD_INDEX=0..6`/`COUNT=7`, nice 19, `ANTHROPIC_API_KEY=` empty) | All 7 shards exit 0. 765 + 1527 + 1450 + 1713 + 2096 + 1903 + 1576 = **11,030 succeeded, 0 failed**. 5 canceled: the same opt-in `HELIO_MEASURE` measurement tests as in cycle 1, unrelated. |
| `cd frontend && npm ci` | exit 0 |
| root `npx jest --maxWorkers=3` (helio-mcp + root, lane DB env) | 95 suites, 1053 passed |
| `npm --prefix frontend test -- --maxWorkers=3` | 961 suites, 11,230 passed |
| lint, format:check, typecheck, helio-mcp `tsc --noEmit`, frontend build | all exit 0 |
| check:scala-quality, check:schemas, check:openspec, check:spec-structure, check:test-temp-dir-hygiene | all exit 0 |
| e2e `hel1631-draft-mode.spec.ts --project=dev --workers=1` (lane DB, DEV_PORT 7198) | 10 passed (1.0m) |

The executor's reduced cycle-2 backend run is now covered by my full run.

### Cycle-1 change requests: verification

- **CR1, analyze contract: resolved.** `invalid-filter-config` is now in four places: the schema enum, the frontend
  `AnalyzeWarningCode`, helio-mcp `AnalyzeWarning.code`, and the `PipelineAnalyzeProtocol` doc. Both agent-facing
  analyze descriptions list it. `FilterConfigWriteSurfacesSpec` now validates the analyze body against the committed
  schema, and the red is in `red2-cr1-schema.txt`.
  - Live check: I seeded a stored `neq` filter on the lane DB and took the real `GET /analyze` body. It carries the
    warning and is ajv-valid against the schema (`valid: true`). Evidence:
    `/home/matt/Development/helio/.concertino/runs/HEL-1766/evidence/.concertino/scratch/HEL-1766/eval2-analyze-schema-check.txt`.
  - Comment tightening (C19 flat): no meaningful content was lost.
    - `pipelineStep.ts` keeps "never sets validationError / never affects costVerdict / shown on StepCard (HEL-1414)".
    - `helio-mcp/src/types.ts` keeps "never sets validationError or costVerdict.canRun/autoRunnable/reasons".
    - `PipelineAnalyzeProtocol.scala` only appends the new code.
- **CR2, examples: resolved.** All 26 `STEP_TYPE_DOCS` entries end in `Example: {...}`, built from `stepTypeExamples.ts`.
  - The pin works in two directions:
    - helio-mcp asserts each doc contains `JSON.stringify` of the fixture's example verbatim, so the TS copy and the
      fixture cannot diverge.
    - `StepTypeContractSeamSpec` runs each fixture example through `rawConfigProblem`, decode and
      `ProposalStepRules.problem` (red in mutation m8).
  - Live check: I posted every one of the 26 fixture examples to the real `POST /api/pipelines/:id/steps` route (with
    `SOURCE_ID` replaced by a real owned source) and got **26/26 → 201**. Evidence: `.../eval2-probe.json`.
- **CR3, drift guard: resolved.** `engineOperators = FilterStep.SupportedOperators`. Every member must have a
  satisfying condition that keeps the row, and `satisfying.keySet shouldBe engineOperators.toSet` closes the converse.
  Mutation m6 (operator in the set, no evaluator arm) is red.
- **CR4, prototype keys: resolved.** `describeStepType` uses `hasOwnProperty.call`, and there are tests for
  `toString`, `constructor`, `__proto__` and `hasOwnProperty`.
- **Suggestions taken:** `findRepoRoot` now stops at `/`. Operator echo is restricted to `[A-Za-z0-9_ .=!+*/%&|~^:-]+`,
  a full match via `String.matches`, at most 32 characters and non-empty (m7 red).
  - Bypass probe against the live route. Omitted: `<b>`, fullwidth `＜script＞`, `a‮b` (RTL override),
    `line\nbreak`, `x\u0000y`, the ligature `ﬁ`, `é`, `${x}`, `{{x}}`, `a\b`, `a[b]`, `a;b`, and a 33-character
    token. Echoed: `a&&b`, `not_equal`, `neq`, and a 32-character `x` run.
  - `&&` cannot form a Java class intersection here, because the class contains a single `&` followed by `|`.
  - I found no bypass.

### Phase 1: Spec Review — PASS

All ACs are addressed. The `mcp-step-type-docs` spec is now satisfied, since every type has an example. Planning
artifacts match the implementation. CONSTRAINTS are honored, except the C19 point under Phase 2.

### Phase 2: Code Review — FAIL

The code changes are sound. Two mechanical items remain:

1. **C19 (new owner rule): an over-limit file was grown and not recorded.** `helio-mcp/src/server.test.ts` was 468
   lines on main and is 469 now (+1, `"describe_step_type"` added to `EXPECTED_TOOL_NAMES`). C19 leaves alone only
   "pre-existing over-limit files **not grown**". This file was grown, and
   `evidence/line-counts-before-after.txt` omits it, even though that file is the C19 record. The same applies to
   `helio-mcp/README.md` (540 → 541, +1 table row). It is markdown, which CONTRIBUTING's "~250 lines per source file"
   budget does not obviously cover, but it is still an unrecorded grown file. I missed both in cycle 1.
2. **The committed gate evidence records a failing run as the gate result.**
   `evidence/gate-results-cycle2.md` line 3 reads
   `FilterConfigWriteSurfacesSpec+Seam+ProposalAnalyze+PipelineAnalyzeRoutesSpec: ... succeeded 64, failed 1`, with
   no explanation. My full run of the same suites passes, so the code is fine, but the PR would cite a failing gate as
   its evidence. The scratch `green2-backend.txt` behind it also contains a `*** 1 TEST FAILED ***` (the markup-echo
   test, from before the fix).

### Phase 3: UI Review — PASS

Triggered by `frontend/**` and `schemas/**`. The cycle-2 frontend change is a type-union member, a reworded comment
and a test helper. There is no render-path change: the StepCard renders warnings by `message`, which cycle 1 verified
on screen. I reran the filter-saving e2e anyway (10/10).

Live API checks on servers I started with `start-servers.sh`:
- every fixture example → 201;
- the operator bypass probe;
- a stored `neq` → analyze warning, schema-valid.

Breakpoints 1440/1100/768/375 showed no overflow. Console: only the existing `GET /schedule` 404 for an unscheduled
pipeline. The servers were stopped with `stop-servers.sh`. The throwaway user and everything it owned were deleted by
exact id through `buildUserDeleteSql`, verified at 0 rows. The worktree is clean.

### Overall: FAIL

### Change Requests

1. `helio-mcp/src/server.test.ts:86` (`EXPECTED_TOOL_NAMES`): bring the file back to ≤ 468 lines in this PR, or split
   it per C19. For example, move the tool-name list into its own small `serverToolNames.ts` fixture module that the
   test imports, which cuts the file well below its old size. Then add `helio-mcp/src/server.test.ts` and
   `helio-mcp/README.md` with before/after counts to `evidence/line-counts-before-after.txt`. For README.md, either
   keep it flat or state there that markdown docs are outside the source-file budget, so the orchestrator can
   confirm.
2. `evidence/gate-results-cycle2.md`: replace the `succeeded 64, failed 1` line with a green run of the current HEAD,
   or annotate it as the red that preceded the fix and add the green run beside it. Gate evidence must show what it
   claims.

### Non-blocking Suggestions

- `FilterConfigProblems.unsupported` calls `op.matches(EchoableOperator)`, which recompiles the regex on every call.
  Hoisting a `Pattern` is cheap, though this is only the error path.
- The join, lookup and union examples use the literal placeholder `"SOURCE_ID"`. The backend accepts it on the write
  route, but an agent copying it verbatim gets a not-found at run time. A short "(replace SOURCE_ID with a real data
  source id)" note in those three docs would help.
- `helio-mcp/src/types.ts:733` "Never sets `validationError` or `costVerdict.canRun`…" originally said "never
  affects" costVerdict. It is equivalent in meaning, so this is optional.

### Follow-up candidates (unchanged, not filed)

- `chartOptions.bar.stacked` is unchecked on `add_output`.
- Concise `get_workspace_context` drops step configs.
- Whether runs should refuse stored invalid filters (design alternatives B/C).
- Prod flat-shape residue is indistinguishable from an empty filter.
- The client draft-preview operator switch (`filterSort.ts`) is not on the seam fixture.
