## Standing Constraints

- [C1] Read `openspec/changes/split-pipelines-state-files/driver-brief.md` before starting; every constraint in it
  binds (no .env reads incl. `.concertino.env`, quoted heredocs, no pkill/pgrep, jest 3 / Playwright 2 workers total +
  nice -n 19, Bash timeout 600000, scratch only in the main checkout's `.concertino/scratch/HEL-1966/`, no repo tree
  copies, lane DB `helio_hel1966` exported in the same command for any server/Playwright/DB run, no
  deploy/release/sync, no session link, never the parent epic's id, commit prefix `HEL-1966`).
- [C2] Structure only: code and tests move verbatim (design D2-D4). A bug found while splitting is reported to the
  orchestrator for follow-up triage, never fixed inline.
- [C3] Base evidence (design D6: jest titles, export surfaces, runtime probe, built CSS, line counts, name pins,
  network probe) is captured and committed BEFORE any source edit. This replaces red-first for this refactor.
- [C4] Name-pinned reads and lists are repointed with proof red (D5); a guard is never blinded. Session-allowlisted
  identifiers stay in their files (D2); `NETWORK_ALLOWLIST` and `PIPELINE_GUARDED_FILES` follow D4/D3 exactly. If a
  split cannot satisfy a guard, stop and escalate.
- [C5] Production importers of `services/pipelineService` and the slices keep importing from the original paths; no
  sibling calls a moved, test-mocked function directly (D2 network-mock rule).
- [C6] Design gate round 1: every CSS guard keyed on `PipelineDetailPage.css` by list, line or declaration
  (`tokenAuditSweep` `SWEPT_FILES` + `SPACING_BASELINE`, `elevationTokenGuard` `BORDER_RADIUS_EXCEPTIONS`,
  `PIPELINE_GUARDED_FILES`) follows the rule to its part and is shown red once (D3/D5); a repeated declaration that a
  part's tests, hooks, bare calls and mock factories do not reach is omitted and listed (D4 allowed-omission rule).
- [C7] Design gate round 2: the jest title multiset is equal at base and head except exactly the pre-declared
  `tokenAuditSweep` per-part titles (5 categories x each new CSS part, all passed); parts are never left out of
  `SWEPT_FILES` to keep titles identical (D6a).
- [C8] Owner ruling 2026-12-03 ("shared helpers, mock calls stay"), for `ui/PipelineDetailPage.test.tsx` only (design
  D4a): never-reassigned file-level declarations and the `jest.mock` factory bodies move once to a new helper under
  `features/pipelines/test/`; every part keeps its own delegating `jest.mock` call statements in base order, its hooks,
  mutable bindings and describe-scoped declarations; reconfigured `jest.fn` handles are the mocked module's own
  instances.

## 1. Base evidence

- [x] 1.1 `cd frontend && nice -n 19 npm ci` (and root `npm ci` if root `node_modules` is missing or stale).
- [x] 1.2 Line counts for `frontend/src/features/pipelines` -> `evidence/line-counts-before.txt`.
- [x] 1.3 Full frontend jest `--json` at base (D6a) -> `evidence/jest-titles-base.txt`; base fully green.
- [x] 1.4 Export surfaces + importer lists of the 8 source modules (D6c) -> `evidence/exports-base.txt`; runtime probe
      at base (D6e) -> `evidence/runtime-base.txt`; `npm run build` at base, hash-stripped CSS digest (D6f) ->
      `evidence/css-build-base.txt`.
- [x] 1.5 Name-pin search for all 20 files incl. `jest.mock(` of each original path (D5) -> `evidence/name-pins.txt`;
      shared-state + header R/M classification + R line counts per test file (D4) -> `evidence/serial-check.txt`;
      network probe of the two allowlisted test files (D4) -> `evidence/network-probe-base.txt`; e2e selection (D6h) ->
      `evidence/e2e-selection.txt`.
- [x] 1.6 Commit the base evidence.

## 2. Source modules (design D2)

- [x] 2.1 `types/pipelineStep.ts` type groups.
- [x] 2.2 `state/stepNarrowing.ts` (session-pinned identifiers stay).
- [x] 2.3 `hooks/useStepCardState.characterization.fixtures.ts` (`HANDLER_CASES` element ranges).
- [x] 2.4 `services/pipelineService.ts` resource groups (network-mock rule).
- [x] 2.5 `state/pipelineDraft.ts`.
- [x] 2.6 `state/outputsSlice.ts` and `state/pipelinesSlice.ts` (thunks/selectors, extraReducers builder groups in order).
- [x] 2.7 `hooks/usePipelineDraft.ts` helper hooks (hook-call order unchanged).
- [x] 2.8 Export-surface compare, runtime probe compare, source parity + `allowed-diffs.txt` (D6c/e/e2); gates; commit.

## 3. Stylesheet (design D3)

- [x] 3.1 `ui/PipelineDetailPage.css` into ordered parts behind an import-only entry.
- [x] 3.2 Add the parts to `PIPELINE_GUARDED_FILES`; repoint `PipelineDetailPage.css.test.ts` and
      `disclosureSummary.css.test.ts` via `readCssWithImports`; one proof-red each plus the hover-gating red; confirm
      the feature-wide guard does not scan the parts and the whole-tree guards behave as at base.
- [x] 3.2a `tokenAuditSweep`: parts added to `SWEPT_FILES`, `SPACING_BASELINE` re-pinned to part:line with
      byte-identity evidence, red once; `elevationTokenGuard`: `BORDER_RADIUS_EXCEPTIONS` file follows the
      declaration, count re-verified, red once (D3).
- [x] 3.3 Concatenation check, built-CSS compare (D6f); gates; commit.
- [x] 3.3a Parser parity for `extractRules` and `parseRules` over entry + parts vs base (D3 proof 2), shown red once on a
      scratch "imports followed by a rule" entry.

## 4. Test files (design D4)

- [x] 4.1 Split the 11 test files in batches, committing after each batch with an
      updated `evidence/split-map.txt` and the `NETWORK_ALLOWLIST` entries D4 requires.
- [x] 4.1a `ui/PipelineDetailPage.test.tsx` under design D4a (owner ruling): mock-delegation probe first
      (`evidence/mock-delegation-probe.txt`), then the helper modules and parts; mock-identity check; the three
      mock-delegation red arms (`evidence/pin-red-mock-delegation.txt`); helper not a test file (`jest --listTests`);
      every part and helper at or under 400; network allowlist entries per part.
- [x] 4.2 Declaration-level parity (D6b, with D4a's delegation rule for this file) grouped by the split map, plus the
      per-part setup check; green on all 11; red five times (D6b arms 1-5) plus the D4a
      sixth arm in three variants: extra statement, changed arrow body, changed returned expression.

## 5. Final evidence

- [x] 5.1 Full jest `--json` at head; title compare (D6a) -> `evidence/jest-titles-compare.txt`: equal to base except
      exactly the pre-declared `tokenAuditSweep` per-part titles (5 categories x each new CSS part, all passed), listed;
      the compare fails on any other added, missing or renamed title.
- [x] 5.2 Full gate set (D6d) green.
- [x] 5.3 Visual spot-check both themes, desktop and 390x844 (D6g), lane DB and ports (head only, scratch Playwright script, not the MCP browser; evidence/visual-notes.txt).
- [x] 5.4 Selected e2e specs (D6h), Playwright 2 workers, lane DB; failures compared by title with C11.
- [x] 5.5 `evidence/line-counts-after.txt`; no in-scope file over 400 except the JSON fixture; every new file at or
      under 400; before/after table -> `evidence/pr-table.txt`.
- [x] 5.6 (no servers started, no scratch worktrees created) Stop every server you started (stop-servers.sh, exact PIDs); remove any detached scratch worktree.
