## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 605a5360dbad0cb97433d850ec645d195e852039 against live base e3930f349cd2ae1d24f9509ffe62a7354b6fada2
(`resolve-review-base.sh`, exit 0). The diff is test-only: `frontend/src/app/test/AppFixtures.tsx` (+2),
`frontend/src/app/App.phoneSheet.test.tsx` (+4) and `frontend/src/features/pipelines/ui/mobile/PipelineMobileLayout.test.tsx`
(+7/-4), plus openspec artifacts. No production code is touched.

### What I verified (with evidence)
Every scratch log below is under `/home/matt/Development/helio/.concertino/scratch/HEL-1979/`.

- **AC1, root cause and fix.** `DatasetSchemaEditor.tsx:84` reads `s.datasetRows.bySource`. `renderApp`'s reducer map had
  no `datasetRows`, while the production store registers it. That makes this a test-setup gap and not a product defect.
  The fix imports the production `datasetRowsReducer` (AppFixtures.tsx:22, :114).
- **Mutation 1, run by me.** I deleted only the `datasetRows: datasetRowsReducer,` line and ran App.phoneSheet.test.tsx.
  Result: exit 1, 1 failed / 4 passed. The failing test is the /sources phone-sheet test, at line 159:
  `Received array: [<h2 class="error-boundary__heading">Something went wrong</h2>]` (`skeptic-mut1.txt`). After I
  restored the line, `git diff` was empty. The new assertion goes red without the reducer, so it is a real guard.
- The selectors match the ErrorBoundary's actual DOM: `className="error-boundary"` and the heading text are at
  ErrorBoundary.tsx:53/55. The breadcrumb assertion is unchanged, so nothing was loosened. There is no console
  suppressor.
- **Fixed run of the /sources test.** Exit 0, and the log has no console.error, TypeError, unhandled rejection or
  `bySource` (`skeptic-fixed1.txt`). So D1's conditional mock additions were rightly skipped.
- **AC2, mutation 2, run by me.** I deleted only `document.body.replaceChildren();` and kept `cleanup()`. Result: 16
  failed / 4 passed. The guard prints the leaked node, `<div aria-hidden="true" style="position: fixed; ...">`, which
  is panelFit's safe-area probe (`skeptic-mut2.txt`). After restoring the line I re-ran: 20/20 passed
  (`skeptic-fixed2.txt`). The guard can fail, and the teardown is what fixes the leak.
- The blanket `replaceChildren()` does not mask any in-test assertion, because it runs in `afterEach` and the guard runs
  at the start of each test. `readSafeAreaBottom()` re-creates the probe when `!isConnected`, so removing it is safe.
- **AC3, titles.** The diff touches no `it(` or `describe(` line, so every title is kept.
- **AC3, full jest.** Fresh frontend run with `nice -n 19 npx jest --maxWorkers=3`: exit 0, 1086/1086 suites and
  11361/11361 tests (`skeptic-fulljest.txt`).
- **Lint and format.** Prettier `--check` and eslint `--max-warnings=0` on the 3 changed files both exit 0.
- **File length.** `wc -l` gives PipelineMobileLayout.test.tsx 400, App.phoneSheet.test.tsx 312 and AppFixtures.tsx 140.
  CONTRIBUTING.md:24 requires a split only when a change pushes a file *past* ~400. 400 is at the limit, not past it,
  and there is no automated file-length gate in `scripts/`. So no split is required in this PR.
- Red evidence was committed before the fix: 969558a77 (item 1) and 68e4aa5c6 (item 2). I also reproduced both reds
  myself, above.
- `git status` was clean after my mutations, apart from the untracked evaluation-1.md and this report.

### Verdict: CONFIRM

### Non-blocking notes
- PipelineMobileLayout.test.tsx is now exactly at the 400-line limit. The header trim dropped the
  `shared/motion/BottomSheet.test.tsx` pointer, which was mildly useful since the file uses BottomSheet. Trimming a
  comment to stay under a limit is borderline, but the dropped text was a cross-reference and not a hazard or contract
  note. The next test added to this file must split it.
- AppFixtures.tsx:114 puts `datasetRows` between `dashboards` and `dashboardTabs`, which breaks the map's alphabetical
  order. Cosmetic only.
- The fixture store still differs from the production reducer map (it lacks `sourceSamples`, `settings` and others).
  This is noted in design.md D1, and it is the same class of trap as this ticket.
