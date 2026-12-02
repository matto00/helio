## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file or run env-dumping commands; never copy env-bearing trees; start servers only via start-servers.sh (or the documented e2e-backend.sh lane-start exception).
- [C2] Quoted heredocs only (<<'EOF').
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh; delete test residue by exact id.
- [C4] jest 3 workers, Playwright 2 workers total (one batch at a time), sbt -J-Xmx3g, nice -n 19.
- [C5] Bash timeout 600000; sbt testFull in shards small enough to finish under it; no background runs past it.
- [C6] Budget exhausted means escalate; one extra round only for a narrow, named defect.
- [C7] Only the auditor merges, with gh pr merge --squash --match-head-commit <sha>, never --auto.
- [C8] No prod, no release, no concertino sync, no MCP deploy.
- [C9] No claude.ai session link in PR bodies or commits.
- [C10] Stop every server you start by exact PID; leave no background watcher running.
- [C11] Known-flake list and one-literal-rerun CI rule per the brief; a permission-refused command parks, never worked around.
- [C12] Red first with mutations; run full spec files; commit red output as .txt before implementation (if the hook refuses, keep as evidence and say so in the PR).
- [C13] Scratch only in /home/matt/Development/helio/.concertino/scratch/HEL-1766/; TMPDIR for hook runs is /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1766.
- [C14] Lane DB only: DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel1766 (DB_USER=$USER) exported in the same command as start-servers.sh, Playwright, e2e cleanup, and DB-touching jest/hook runs; verify the form e2e/support/db.cjs accepts.
- [C15] ANTHROPIC_API_KEY exported empty for any lane backend; no live model call.
- [C16] Run `cd frontend && nice -n 19 npm ci` in the worktree before any jest or e2e run.
- [C17] Avoid sibling-lane files (HEL-547 source routes/helioApi.ts, HEL-1771 dataset inferredSchema, HEL-597 REST driver).
- [C18] Shared Playwright MCP browser: check for an open dialog and that the page is on YOUR dev port before any UI result.
- [C19] Fix-in-PR: a file this PR creates or grows past ~400 lines is split in this PR (behaviour unchanged); lint and scan findings this PR causes are fixed in it, never deferred as follow-ups; pre-existing over-limit files not grown are left to HEL-1944.

## 0. Red evidence (C12: precedes implementation)

- [x] 0.1 Record every client write path and every restore/compensation caller of addStep/updateStep/saveCore with file:line and its policy; verify against D2/D3
- [x] 0.2 Write the backend red specs (task group 4) and the helio-mcp red tests (task group 5); run them on unchanged code; commit the failing output as .txt
- [x] 0.3 Measure each step-writing tool description's length and cite the client description limit from a primary source; commit as evidence

### Backend

## 1. Engine-owned operator set

- [x] 1.1 Add `FilterStep.SupportedOperators`; gate `evalCondition` through it; verify the per-operator engine spec passes
- [x] 1.2 Source `AssistantStepSchemas`, `SingleRowShape` and the Spark filter path from it; verify their specs pass

## 2. Write-time rejection

- [x] 2.1 Implement `FilterStep.companion.writeConfigProblem` per design D2 (path-naming, bounded operator echo, drafts accepted); verify unit spec
- [x] 2.2 Add `StepConfigWritePolicy` (RestorePriorStored skips writeConfigProblem) through checkAdd/checkUpdate/DraftDiff; wire undo, apply rollback, draft undo; verify 4.6
- [x] 2.3 Same-as-stored tolerance on step update by parsed raw JSON equality (no decode/re-encode); verify the echoed-config and flat-over-empty specs

## 3. Analyze warning

- [x] 3.1 Add `invalid-filter-config` to `AnalyzeSchemaWarnings` over `NodeStepInput.config` (stored and proposal), non-blocking, silent on empty filters; verify run gate unchanged

### helio-mcp

## 6. Step type docs

- [x] 6.1 Add `stepTypeDocs.ts` keyed by backend kinds; move existing text verbatim; add filter, rename, groupby, cast, aggregate, splittext, extractheadings, chunkbytokencount from codecs; verify fixture test
- [x] 6.2 Add read-only `describe_step_type` tool; verify unknown type errors with the known list
- [x] 6.3 Rebuild every step-writing description as prefix (backend type list + pointer) + existing per-type docs from STEP_TYPE_DOCS; verify existing description seam tests and the prefix test

### Tests

## 4. Backend specs

- [x] 4.1 FilterStep unit: every supported operator evaluates; `neq` stays unsupported; writeConfigProblem cases (neq, missing operator, flat shape, drafts accepted, no echo of field/value, long operator not echoed)
- [x] 4.2 Route specs: 422 at step create/update and single-call create, rejection at proposal apply, patch-set apply/preview and draft save (DB-backed, lane DB)
- [x] 4.3 Stored `neq` filter in canonical encoding (as prod holds it): loads, runs as before, draft re-save of another step succeeds, analyze warns, empty filter not warned
- [x] 4.6 Stored `neq` filter: undo edit (`restored`), undo delete (`recreated`), apply rollback, draft-save undo restore it; echoed config OK; flat over empty 422; duplicate 422; mutations (drop policy; decode-then-encode compare) go red
- [x] 4.4 Seam spec writing `shared-test-fixtures/pipeline-steps/step-type-contract.json` and asserting equality
- [x] 4.5 Mutations: remove an operator from the set, drop the flat-shape check, move the check into requiredConfigProblems (run-gate spec must go red); record each red

## 5. helio-mcp and frontend tests

- [x] 5.1 helio-mcp: STEP_TYPE_DOCS keys equal fixture kinds; filter doc has every operator and the shape; each prefix within the cited limit with fixture kinds only; mutations (cut filter doc, `groupBy`) go red
- [x] 5.2 Frontend: filter editor jest passes; an e2e that saves a filter passes on the lane DB
- [x] 5.3 Full gates: sbt testFull shards, helio-mcp tests, frontend lint/typecheck/jest; record results
