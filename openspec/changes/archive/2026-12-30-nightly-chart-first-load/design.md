## Context

`drivePrimitives` (`e2e/support/hel1573-motion-primitives.ts:58-66`) opens `/dashboards`, waits for the panel grid
(`waitForPanelGrid`, 15 s) and then expects `.chart-panel__canvas canvas` to be visible within Playwright's default 5 s.

### Cause of HEL-2335 (evidence in `evidence/hel2335/`)

`waitForPanelGrid` ends when the grid's cards exist. At that moment the cards are empty. In the 5 s that follow, the chart panel
still has to get its rows and Output metadata, load `ChartPanel.tsx` and ECharts (`renderers/chartPanelModule.ts`, a separate
chunk that is first requested once the Output's kind is known), and draw. On a slow machine this takes longer than 5 s.

- **CI trace of the full/dark failure**, seconds after the wait began (16:33.85): the last rows answer at 2.2, `ChartPanel.tsx`
  requested at 1.7, the last chart module at 3.9, the wait's end at 5.0. The table and the metric were already on screen.
- **Not the theme.** The unchanged tests on one processor core with fresh servers (`one-core-before-table.txt`): 5 of 16 failed,
  4 light and 1 dark. The dark copies passed in five other nightly-workflow runs on 2026-12-29 and 30.
- **Forced** (`forced.txt`, `probe.spec.ts.txt`): with the rows and the code each delayed by 6.5 s, the wait as written fails in
  both themes, and the chart appears 1.9 s later. The dark chart is correct (`forced-dark-as-written.png`, run evidence).
- They are the first two tests of their shard, so backend, Vite and browsers are all cold. That adds to the time but is not needed:
  servers already in use gave waits up to 3.8 s on one core.

HEL-1651 (`openspec/changes/archive/2026-11-24-first-chart-render-wait`) found the same cause in
`hel1573-motion-grid-chart-entrance`. Its last owner ruling (C3, `drop-preload-ship-state-wait`) shipped a test-side wait for the
data to be on screen, kept 5 s for the canvas, and dropped the early load of the chart's code from the product. It judged the copies behind `waitForPanelGrid` safe; this night shows they are not.

### Cause of HEL-2336 (evidence in `evidence/hel2336/`)

The refresh line's button was a new element each time the "refreshed ..." text arrived. HEL-2333 gave it one `key`
(`DashboardRefreshLine.tsx`) and jest tests for owner and viewer. In both CI traces the request that carries the text was under
way around the key press. The probe repeats the test's steps with that answer let go at a chosen moment, 5 times each:

| Text arrives | Before HEL-2333                                             | On main     |
| ------------ | ----------------------------------------------------------- | ----------- |
| before Enter | 0 of 3 requests, focus on `BODY` (run 52664716500)           | 3, focus kept |
| after Enter  | 3 requests, then focus on `BODY` (run 52706114036)           | 3, focus kept |

Before: 10 of 10 failed. On main: 10 of 10 passed.

## Goals / Non-Goals

**Goals:** the wait measures what it is meant to; one helper for the tests that share the fault.
**Non-Goals:** a product change; a larger canvas limit; a retry; new tests.

## Decisions

**D1. `waitForChartCanvas(scope: Page | Locator)` in a new `e2e/support/chartReady.ts`.** Three expects, in this order, each with
a message that names its step:

1. `.chart-panel__canvas` (first) is attached, up to 15 s. `ChartRenderer` renders it only after `OutputPanelContent` has the rows,
   so this is the chart's own data, not another panel's. (In the Output editor they are the preview's rows.)
2. `.chart-panel__canvas .suspense-fallback--panel` has count 0, up to 15 s. That placeholder (`PanelSuspenseFallback`) stays until
   the chart's code has loaded. Step 1 comes first, or this step would pass with nothing on screen.
3. `.chart-panel__canvas canvas` (first) is visible, with the default 5 s, unchanged.

15 s is the ceiling `waitForPanelGrid` and HEL-1651's wait already use for "the app's data is on screen". Steps 1 and 2 wait for an
event, so a fast page passes them at once. This goes further than HEL-1651, where the 5 s still covered loading the chart's code:
now it covers only the drawing. A chart that never draws still fails within 5 s, and a chunk or an answer that never comes fails with its own name.

Rejected: only waiting for the table's first row (HEL-1651's form). On one core the time from rows to canvas alone reached
4.6 s, because the code's load falls inside it. Also rejected: `toBeVisible({ timeout: 15_000 })`, which cannot say what was late;
warming the servers first, which does not remove the cause; loading the chart's code earlier, a product change.

**D2. Where it is used: six places.** Nightly copies: `support/hel1573-motion-primitives.ts:66` (the failure),
`hel1584-motion-surfaces-surface-matrix.spec.ts:71`, and `support/modalScrollExtent/cases.ts:54` (case `output-editor`, run by
`hel1774-modal-scroll-pipeline-editor`), scoped to the dialog, with its height poll kept. In the last one the chart's code is first
requested about 0.4 s after the wait begins, and holding it 6.5 s fails the unchanged case (`skeptic-design-1.md`).
Pull-request tests with the same first load of the `seedWorld` dashboard:
`hel1584-motion-surfaces-grid-entrance-and-feedback.spec.ts:192`, `hel1573-motion-grid-chart-grid.spec.ts:216` and
`hel1573-motion-grid-chart-entrance.spec.ts:30-38`, where it replaces the table-row wait of HEL-1651 (same cause, one helper).

The other nightly tests that touch a chart, from every file that `--grep @nightly --list` selects and its helpers:

| Test                                          | Why it is safe                                                         |
| --------------------------------------------- | ---------------------------------------------------------------------- |
| `hel2029-*`, `hel2083-image-*`                | `openBoard` waits up to 30 s for a canvas (`hel2029-backgrounds.ts:132`) |
| `hel2083-image-tinted-rows:118`, a 5 s wait   | runs after that `openBoard`                                             |
| `hel1444-footnoted-chart-canvas-widths:58`    | reads the canvas with `evaluate`, which waits up to the test's own limit |
| `hel1398-chart-narrow-footnotes-geometry`     | measures the wrapper and the notes, never the drawn canvas              |

**D3. No permanent test for the helper.** It adds no behaviour to guard; the proof is saved with the change (test rule 5).

**D4. `jest.config.cjs`: anchor three ignore patterns.** `"/frontend/"`, `"/e2e/"` and `"/openspec/"` in
`testPathIgnorePatterns` are matched anywhere in a test's absolute path. The branch naming rule (`bug/frontend/<name>/<id>`) puts
`/frontend/` in this worktree's path, so root jest finds 0 files and exits 1. They become `"<rootDir>/frontend/"`,
`"<rootDir>/e2e/"` and `"<rootDir>/openspec/"`, as HEL-880 already did for the worktrees pattern beside them. All three mean the
folder at the repo root: no tracked test file lies in another folder of that name. The other patterns name folders no
branch name holds and stay. Comment: extend the existing HEL-880 one, do not add a second explanation.

Search for the same fault: every script or config that tests an absolute path for a folder name a branch can hold (`frontend`,
`backend`, `docs`, `e2e`, `full-test`, `rc`). The `git grep` done for this plan found none beside this file; the proof below runs
the hook's own steps from such paths, which a search cannot replace.

## Proof

- Red: `evidence/hel2335/forced.txt` and `one-core-before-table.txt`, both taken before any repair.
- Green: the forced probe through the helper, both themes; the same one-core cold run as before, 3 rounds of light and dark;
  the nightly cells of the other two nightly copies (`hel1584` surface matrix, `hel1774` pipeline editor) on one core with fresh
  servers, 2 rounds each; the
  affected nightly copies at normal speed, 3 times, and the pull-request cells of the changed files once.
- How a red one-core run is read: a failure at `waitForChartCanvas` is a failure of this repair. A failure at any other wait is
  recorded with its own cause and compared with the same run on the old code; it is not repaired here and not hidden.
- The helper can fail, one run each: rows never answered (step 1), chart code never answered (step 2), canvas hidden (step 3).
- D4, red before and green after, with `jest --listTests`: in the main checkout's path the old and the new config list the same
  files; in worktrees whose paths hold `frontend/`, `backend/`, `docs/` and `e2e/` the new config lists all of them and the old one
  lists none for `frontend/` and `e2e/`. Then the hook's check steps run once from a `backend/`, a `docs/` and an `e2e/` path
  (`frontend/` is this worktree's own), and the commit of this change goes through the full hook.

## Risks / Trade-offs

- [A slower chart load is no longer caught by these tests] -> it was caught only by accident; latency has its own `@prod-build` tests.
- [`.suspense-fallback--panel` is renamed] -> step 2 would pass early and leave the old 5 s wait. The comment in the helper names the
  source file; no product change is made for a test.

## Planner Notes

- D4 was added by driver ruling after the first evaluation, because the fault blocks this ticket's own commits.

- Self-approved: the owner already chose a wait on state for this cause (HEL-1651, C3). Splitting off the code's load is new here.
- The scheduled run of `6d65d76c9` on 2026-12-30 15:29 UTC was green, so the fault is intermittent.
