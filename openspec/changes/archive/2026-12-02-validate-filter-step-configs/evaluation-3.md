## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed HEAD `ee4ce7f8f62e54ecfaf167497c18be551e5a9d8d` (the cycle-3 commit on top of `8207a5edb`). I resolved the
base live with `resolve-review-base.sh`: `8d6033168141bfa17d09b4e6875b48ca10e7442e`. The cycle-2 change requests are
in evaluation-2.md.

The cycle-3 diff touches only `helio-mcp/src/server.test.ts`, the new `helio-mcp/src/serverToolNames.ts`, and
openspec evidence/report files. There is no change to backend, frontend, schemas or fixtures.

### Fresh gate runs (evaluator's own, in WORKTREE_PATH)

| Gate | Result |
|---|---|
| `cd frontend && npm ci` | exit 0 |
| root `npx jest --maxWorkers=3` (helio-mcp + root, lane DB env) | 95 suites, **1053 passed** (`server.test.ts` and `stepTypeDocs.test.ts` PASS) |
| `npm run lint`, `format:check`, `typecheck` | exit 0, exit 0, exit 0 |
| helio-mcp `tsc --noEmit -p tsconfig.typecheck.json` and `-p tsconfig.build.json` | exit 0, exit 0 |
| check:openspec, check:spec-structure, check:schemas, check:scala-quality, check:test-temp-dir-hygiene | all exit 0 |

I did not rerun three things, because nothing they cover changed since my cycle-2 run at `8207a5edb`:
- Backend: my cycle-2 run was 7/7 shards, 11,030 passed, 0 failed.
- Frontend jest: 11,230 passed.
- The e2e: 10/10.

`git diff --name-only 8207a5edb..HEAD` lists no `backend/`, `frontend/`, `schemas/`, `shared-test-fixtures/` or `e2e/`
path, so those results still apply.

### Cycle-2 change requests: verification

1. **C19 / `server.test.ts`: resolved.**
   - The move is verbatim. I extracted the array body from `8207a5edb:helio-mcp/src/server.test.ts` and from the new
     `serverToolNames.ts` (80 entries each) and ran `diff`: IDENTICAL, `describe_step_type` included.
   - The test still pins every tool name. `server.test.ts:29` imports `EXPECTED_TOOL_NAMES`, and `:132` asserts that
     the sorted registered names `toEqual` the sorted list.
   - `server.test.ts` is now 383 lines (main 468) and `serverToolNames.ts` is 86 lines.
   - I rechecked every file this PR touches against main. No file over 400 lines grew, except `helio-mcp/README.md`
     (540 → 541).
   - README: CONTRIBUTING.md:24 reads "Soft budgets: **~250 lines per source file** … If a file you're editing crosses
     ~400 lines, propose a split". I verified that line. The orchestrator ruled that a markdown doc is not a source
     file, and that ruling is now recorded in `line-counts-before-after.txt`. I accept it.
2. **Gate evidence: resolved.** `gate-results-cycle2.md` now labels the `failed 1` line as "RED that preceded the
   character-class fix (NOT a gate result…)" and records a GREEN HEAD run (65 passed, 0 failed) beside it. My own full
   cycle-2 backend run independently confirms green.

### Phase 1: Spec Review — PASS

All ACs are addressed (cycles 1 and 2 cover the detail). Planning artifacts and evidence match the implementation.
CONSTRAINTS C1–C19 are honored, and C19 is now recorded for every touched file.

### Phase 2: Code Review — PASS

The cycle-3 change is a pure move of test data with no behaviour change. Lint, typecheck and both helio-mcp tsconfigs
are clean.

### Phase 3: UI Review — PASS

No UI-trigger file changed this cycle. The cycle-1/2 UI and API evidence stands: the warning rendered on the StepCard;
the breakpoints had no overflow; all 26 fixture examples returned 201 on the live route; the live analyze response was
schema-valid; the operator-echo bypass probe was clean; and the e2e passed 10/10.

### Overall: PASS

### Non-blocking Suggestions

- `serverToolNames.ts` contains test-only data, but it sits in `src/`. `tsconfig.build.json` excludes only
  `src/**/*.test.ts`, `src/testing/**` and `__golden__`, so this file compiles into `dist`. Moving it under
  `src/testing/` would keep it out of the shipped build.
- The moved doc comment still says "kept in sync by the test below", but the test is now in `server.test.ts`. One word
  to fix.
- From cycle 2, still optional: hoist the echo regex into a `Pattern`; add a "replace SOURCE_ID" note to the
  join/lookup/union docs.

### Follow-up candidates (not filed)

- `chartOptions.bar.stacked` is unchecked on `add_output`.
- Concise `get_workspace_context` drops step configs.
- Should runs refuse stored invalid filters (design alternatives B/C)?
- Prod flat-shape residue is indistinguishable from an empty filter.
- The client draft-preview operator switch (`filterSort.ts`) is not on the seam fixture.
