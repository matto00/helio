## Standing Constraints

- [C1] Read `openspec/changes/split-frontend-src-files/driver-brief.md` before starting; every constraint in it binds
  (no .env reads incl. `.concertino.env`, quoted heredocs, no pkill/pgrep, jest 3 / Playwright 2 workers total +
  nice -n 19, Bash timeout 600000, scratch only in the main checkout's `.concertino/scratch/HEL-1947/`, no repo tree
  copies (detached `git worktree add` under scratch, removed after), lane DB `helio_hel1947` exported in the same
  command for any server/Playwright/DB run, no deploy/release/sync, no session link, never the parent epic's id,
  commit prefix `HEL-1965`).
- [C2] Structure only: code and tests move verbatim (design D2-D4). A bug found while splitting is reported to the
  orchestrator for follow-up triage, never fixed inline.
- [C3] Base evidence (jest title inventory, export surfaces, runtime probe, built CSS, line counts, name pins) is
  captured and committed BEFORE any source edit (design D6). This replaces red-first for this refactor.
- [C4] Name-pinned reads are searched before each file moves and repointed with proof red (design D5); a guard is
  never blinded, and `crossFilterTrigger.sourceScan.test.ts` is not edited. If a split cannot satisfy a guard, stop
  and escalate.
- [C5] `ui/chartUnchangedPath.main.snapshot.json` is not split (design D1). Every other file under
  `features/panels/`, and every new file, ends at or under 400 lines; an out-of-scope over-limit file is never made
  longer.
- [C6] Design gate round 1: every split test part carries the original's file-level setup (mocks, timers, hooks and
  the declarations they use) unless an omission is listed with its reason; proven by D6(b)'s per-part check. Comments
  inside split stylesheets stay verbatim (D3); only line-number citations elsewhere are updated (D5).
- [C7] Design gate round 2: a re-opened describe repeats every hook and every reached describe-scoped declaration in
  place (D4), checked per part and per scope (D6b); CSS entries are import-only with parser parity proven (D3);
  extracted function parameters are the locals the moved range reads, enumerated in `allowed-diffs.txt` (D2); side-effect
  CSS imports stay where they are.
- [C8] Design gate round 3: one repeat-or-move rule (D4): `jest.*` calls, hooks, mutable bindings and everything a
  repeated hook or mock factory reaches are REPEATED verbatim; only other file-level declarations used by two or more
  parts MOVE once to a new `features/panels/test/` module; D6(b) counts an imported (M) declaration as present.
- [C9] Design gate round 4: every bare call statement other than `describe`/`it`/`test` at file or describe scope
  (e.g. `ownDashboardsInThisFile(...)`, which registers hooks) is repeated in every part that opens its scope, never
  omitted, and is a setup leaf in D6(b).

## 1. Base evidence

- [x] 1.1 `cd frontend && nice -n 19 npm ci` (and root `npm ci` if root `node_modules` is missing or stale).
- [x] 1.2 `git ls-files frontend/src | xargs wc -l` -> `evidence/line-counts-before.txt`.
- [x] 1.3 Full frontend jest with `--json` at base (D6a) -> reduced `evidence/jest-titles-base.txt`; base fully green
      (report any failure before splitting).
- [x] 1.4 Export surfaces of the 6 source modules and their importer lists (D6c) -> `evidence/exports-base.txt`;
      runtime probe (D6e, run in the lane worktree before any edit) -> `evidence/runtime-base.txt`; `npm run build`
      in the lane worktree before any edit, emitted CSS (D6f) ->
      `evidence/css-build-base.txt` (hash-stripped digest plus the scratch path of the full CSS).
- [x] 1.5 Name-pin search for all 26 files (D5) -> `evidence/name-pins.txt`; shared-state check per test file (D4) ->
      `evidence/serial-check.txt`; e2e selection rule and list (D6h) -> `evidence/e2e-selection.txt`.
- [x] 1.6 Commit the base evidence and the outputsService comment fix (`outputsService.ts:18`,
      `outputsService.test.ts:2`: `helio-mcp/src/context.ts` -> `helio-mcp/src/contextBuild.ts`).

## 2. Source modules (design D2)

- [x] 2.1 `ui/buildChartOption.ts`: compact-mode pass into its own module (HEL-1885).
- [x] 2.2 `types/panel.ts` type groups and factories.
- [x] 2.3 `state/panelThunks.ts` thunk groups.
- [x] 2.4 `state/panelsSlice.ts` extraReducers case groups and helpers (`setCrossFilter` stays).
- [x] 2.5 `hooks/usePanelData.ts` helper hooks/functions (hook-call order unchanged).
- [x] 2.6 `ui/PanelList.tsx` hooks and subcomponents (HEL-795/HEL-1695/HEL-1673 PanelList part).
- [x] 2.7 Export-surface compare (D6c), runtime probe compare (D6e), source parity and `allowed-diffs.txt` (D6e2);
      gates; commit.

## 3. Stylesheets (design D3)

- [x] 3.1 `ui/PanelContent.css` and `ui/grid/PanelGrid.css` into ordered parts behind an import-only entry (D3).
- [x] 3.1a Parser parity for `extractRules` and `parseRules` (D3 proof 2), red once on an imports-plus-rules entry.
- [x] 3.2 Repoint the CSS name-pinned reads (D5) with one proof-red each; confirm whole-tree CSS guards scan the parts.
- [x] 3.3 Part-concatenation check and built-CSS compare (D6f); update binding-doc references; gates; commit.

## 4. Test files (design D4)

- [x] 4.1 Split the 18 test files in batches of about six, committing after each batch with an updated
      `evidence/split-map.txt` (D4; no new name equals an existing path).
- [x] 4.2 Declaration-level parity (D6b) grouped by the split map, plus the per-part setup check; green on all 18;
      red five times (D6b arms 1-5): a moved-helper `expect` deletion; a part missing a file-level `jest.mock`; a
      part missing a re-opened describe's `beforeEach`; a part missing a needed declaration it neither repeats nor
      imports; a part missing `ownDashboardsInThisFile(...)`.

## 5. Final evidence

- [x] 5.1 Full jest `--json` at head; title compare (D6a) -> `evidence/jest-titles-compare.txt`.
- [x] 5.2 Full gate set (D6d) green.
- [x] 5.3 Visual spot-check both themes, desktop and 390x844, public share view (D6g), on the lane DB and ports.
- [x] 5.4 Selected e2e specs (D6h), Playwright 2 workers, lane DB; failures compared by title with C11.
- [x] 5.5 `evidence/line-counts-after.txt`; no file under `features/panels/` over 400 except the JSON fixture; every
      new file at or under 400; the before/after table for the PR body -> `evidence/pr-table.txt`.
- [x] 5.6 Stop every server you started (stop-servers.sh, exact PIDs); remove any detached scratch worktree.
