## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit c78dd2170ebdcec54b495ccc51034d439efefbfb against base b0e998b59 (resolved live).

### Phase 1: Spec Review — PASS

- Cause known and reproduced: yes, by a deterministic jest test (see Phase 2). The race never showed in the real browser: the executor's throttled run was 40/40 passed both before and after. The change says this openly.
- Product fixed for the pickers: one write site (`DashboardRoute`), so the fix covers all of them. The test covers list, chip, palette and tab. The title sheet dispatches the same action through `usePickerSelection.ts:114`.
- C1 (red first): the red commits d971d550b and c1ef16cb4 come before the fix 0c46d2219, with raw output saved as .txt.
- C2: no e2e file, timeout or retry changed. C3: checked in Phases 2 and 3.
- Scope is one effect plus one test file. No API, schema or migration change. `openspec validate --strict` passes.

Issues: none blocking. The e2e list is incomplete, see suggestion 1.

### Phase 2: Code Review — PASS

Gates, my own run in the worktree:

| Gate | Result |
| ---- | ------ |
| `npm run lint` | 24 errors, all in the gitignored rendered `scripts/concertino/` (CON-313). `eslint --max-warnings=0 frontend/src/features/dashboards`: clean |
| `npm run format:check`, `npm run typecheck`, frontend build | pass |
| `npm test` | root 136 suites / 1391 tests, frontend 1347 suites / 13496 tests, all pass |

Red and mutation of `DashboardRoute.pickAtCommit.test.tsx`:

- On the branch: 8 of 8 pass.
- With base `DashboardRoute.tsx` checked out (`useEffect`, which is both today's code and the mutation): 8 of 8 fail, for the right reason. In the list and tab cases the pick is lost (`null>A>pick>C>A`, final A, 0 entries; `A>B>pick>C>B`, final B, 1 entry). In the chip and palette cases it bounces (`C>A>C`). `fired` is 1 in every case. The file was restored and the tree checked clean.

The layout effect against the two sibling hooks: `useRouteFollowsSelection` compares with the committed URL, which already names the route id when the layout effect writes it, so no extra navigation follows. The history counts in jest and in the browser agree.

Skipped hooks: the red commit and the fix commit were made with `--no-verify`; both commit messages say so and why.

Issues: none.

### Phase 3: UI Review — PASS

**e2e.** Lane DB, 2 workers, no failures and no reruns.

| Run | Passed | Skipped |
| --- | ------ | ------- |
| 77 further spec files, in 7 batches | 401 | 93 |
| `hel2043-open-page`, `-output-board`, `-stale-exits`, `-card-output-names`, `-table-board`, `-table-own-writes` with `HELIO_REFRESH_MATRIX=1` | 55 | 0 |
| `hel2043-refresh-matrix` with `HELIO_REFRESH_MATRIX=1` | 71 | 1 (no link in that cell) |
| Repeat of `hel2079-move-focus-lists`, the three `hel2185-*`, `hel1572-...-type-style-no-flash` | 40 | 0 |

- Of the 93 skips, 87 are the `hel2043` cells that are off by default, and the next two rows run them. The other 6 are `hel1759` phone cases for a control hidden at that width. The 16 skips in the executor's batch 1 are `hel2043-open-page` cells of the same kind, now run.
- The 77 files are 45 from HEL-2185's list and 32 found by body in neither list. The most relevant of the 32: `hel1624-direct-load-selection`, `hel1646-skeleton-refresh-slot`, `hel1575-delayed-restore-no-update-loop`, `hel1575-reload-after-edit`, `hel1773-...-editor-owner-stranger`, `hel1835`, the two `hel2172-warm-output-settings-*`, `hel1392-remount-request-burst`.
- Chart mount and motion: `hel1573-motion-grid-chart-grid`, `hel1573-motion-grid-chart-entrance`, `hel1584-...-grid-entrance-and-feedback`, `hel1566-chart-entrance` and the chart render specs all pass.
- `hel666`, `hel716` and `hel909` are quarantined in `playwright.config.ts`, so a normal run does not include them. Run through a scratch config they fail 7 of 7, and also 7 of 7 with base `DashboardRoute.tsx`, on the same missing elements. Not caused by this change.

Not run:

- `hel813-...regression`: quarantined by design, it edits source files.
- `hel968-multi-root-editor-flow`: quarantined (HEL-991), a pipeline editor flow.
- 16 files of HEL-2185's list that only land on a page and test something else: 8 `state-surface-contrast-guard-*`, 2 `hel1573-motion-primitives-*`, `hel1585-...-guard-preconditions`, `hel1079`, `hel1080`, `hel1717`, `hel1899`, `hel1907`.
- About 65 files in neither list that open one dashboard by URL to test panel content. PR CI runs them.

**UI check** (scratch specs on port 7638, own users, not the shared MCP browser). At 1280x900: bare load, then list, palette and tab picks. At 390x844: bare load, then title sheet and chip picks. Each pick added one history entry, reload kept the pick, Back returned to the previous dashboard, and there were no console or page errors. Forward was also checked for all but the tab.
The 1280 script first stopped at the tab step because a list pick replaces the active tab, so there was no second tab to click. That was a script error; the tab was then checked in its own spec and passed.

There is no desktop breadcrumb picker on screen to click: `CommandBar.tsx` renders the breadcrumb as text.

Issues: none.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

1. `tasks.md` 3.2 and `verification-summary.md` read as if the 38 files were every selection or routing spec. They are not. Add the runs above, or point to this report, before the PR body repeats the claim. Also say why batch 1 had 16 skips.
2. The spec delta names "the desktop breadcrumb picker", a phrase taken from the existing spec, but no such control is rendered. MINOR follow-up candidate: correct the wording in `frontend-dashboard-selection-flow`.
