## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD 3f34a772fcd0d691f90e218435340a85bf2bb832 against the live base 7c81adeb023e0e78b4cc14ff62dfa4a178570282
(resolve-review-base.sh; it is also the merge-base, since the branch merged origin/main up to 7c81adeb0). The new
commits since the cycle-1 PASS at e15ffe17d are 7f8745362 (the fold-in), d36cdd5df and ec8a16396 (merges) and 3f34a772f
(evidence).

### Phase 1: Spec Review — PASS
- Fold-in AC (owner, 2026-12-08): the gap from the pending-save confirm row to the warning below it is pinned at 12 px.
  The new case in `e2e/hel2010-source-warning-spacing.spec.ts:241-292` covers both warnings (REST paging, SQL panel
  TLS) in both themes at 1280 and 390 px. tasks.md 4.1/4.2 match what was implemented.
- The earlier ACs still hold after the merge, re-measured below.
- The executor's claim that no production CSS changed after e15ffe17d is true. `git diff 7c81adeb0...HEAD -- frontend`
  is exactly the same three hunks as cycle 1 (`SourceDetailPanel.css:252-257`, `EditSourceSettings.css` TLS gap,
  `SqlTlsWarning.css` margin removed). The merges brought in only main's own changes.
- `SourceListTable.tsx` is untouched. No backend or schema change. CONSTRAINTS C1–C15 are honored.

### Phase 2: Code Review — PASS
Gates, my own fresh runs in WORKTREE_PATH after `npm ci` at the root and in frontend (the machine had rebooted):
- `npm run lint`: exit 0
- `npm run format:check`: clean
- `npm run typecheck`: exit 0
- `npm test`: root 1309 tests, frontend 1127 suites and 11617 tests; exit 0 (3 workers)
- `npm --prefix frontend run build`: exit 0
- Whole spec file against the running app (DEV_PORT=7442, lane DB, 2 workers): **6 passed**. Every `M|` value equals
  cycle 1's after the HEL-2030 merge: actions to warning 12, warning to next 12, closed state 8/12, form TLS 16/16,
  modal 8/8. The new confirm row to warning is 12 for all 8 combinations.

Confirm-row red, reproduced: I put the base `SourceDetailPanel.css` (7c81adeb0, which is HEAD without the adjacency
rule) in place and ran `--grep "confirm row"`. Result: **2 failed**, each with four "expected 12, measured 0" and every
confirm-row `M|` = 0. The PATCH-count assertion did not fail. I restored the file with `git checkout HEAD`, and
`git status --short` was empty afterwards. This matches red-run-confirm-row.txt.

The "nothing saved" assertion is real, not vacuous:
- The spec counts PATCH requests on `**/api/data-sources/*`. That is the URL `patchSourceConfig` sends to
  (`frontend/src/features/sources/services/sourceConfigEditService.ts:13`, `/api/data-sources/${sourceId}`), and the
  config PATCH is the only write the form makes.
- The route is registered before any navigation, and `expect(patches).toBe(0)` runs after both themes.
- I also checked independently in the running app: after the same flow (edit, Save, confirm row, Back to editing,
  Cancel), the stored configs still read `endpoint: /v1/items` and `query: SELECT 1`.

Code: the new case reuses the existing helpers (`gap`, `near`, `shot`, the seeding functions) and cleans up in
`finally`. The spec is 347 lines, under the ~400 budget. All values are tokens; no dead code.

### Phase 3: UI Review — PASS
Servers came from start-servers.sh on 7442/10349 with the lane DB, and assert-phase reported PASS. The data was a
throwaway user plus two sources and a connector. I deleted the sources and connector through the API (204) and the
user by exact id.
- 390 px, light, REST confirm row (the case where the row wraps). The row is 55 px tall and its button labels wrap
  inside the buttons. The gap to the paging warning is 12 px, the warning to the next block is 12 px, and there is no
  horizontal overflow.
  /home/matt/Development/helio/.concertino/runs/HEL-2010/evidence/e2e-evidence/HEL-2010/eval2-phone-light-rest-confirm.png
- 1440 px, dark, SQL confirm row after HEL-2030: confirm row to panel TLS warning 12 px, warning to next 12 px, form
  TLS 16/16 px. The warning sits on the flat-panel surface consistently with the schema and preview blocks.
  /home/matt/Development/helio/.concertino/runs/HEL-2010/evidence/e2e-evidence/HEL-2010/eval2-desktop-dark-sql-confirm.png
- The remaining theme and width combinations are covered by the spec's measurements (all 12 px).
- No console errors during the tested flows.
- All evidence is bounding-box deltas; nothing relies on mtime.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- red-run-confirm-row.txt contradicts itself. Its header says "raw ... nothing else removed", but the footer notes
  that the eight error blocks were collapsed. Fix the header wording; the values are correct (I reproduced them).
- Some committed phone screenshots (for example `screenshots/post-merge-phone-dark-sql-confirm.png`) are viewport
  captures in which the fixed bottom nav covers the warning, so they do not show the gap they are meant to evidence.
  An element-scoped or scrolled capture would be better. The spec's `M|` values are the real evidence.
- Outside this ticket's scope and already present on main: at 390 px the shared `ConfirmInline` wraps "Save and
  re-read" and "Back to editing" to three lines inside narrow buttons. That is shared-component layout, so it belongs
  to the skeptic or a follow-up, not to this PR.
- Process note on my own runs: I filtered my cycle-1 test runs and the cycle-2 green run through `grep`. I judged them
  from the pass/fail lines and the "N passed" summary, and the red run was unfiltered. Under the no-pipes constraint,
  later runs should be unfiltered.
