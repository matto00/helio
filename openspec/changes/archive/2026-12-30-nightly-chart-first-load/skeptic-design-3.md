## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD `3cdbbe15c66bdc281039674f793737d2921179a6` (planning artifacts are uncommitted). No servers were started and no
browser test was run in this round.

### What I verified (with evidence)

- **Cause of HEL-2335.** I ran `canvas.cjs` on both failed CI traces again. Full/dark: rows end 2207 ms, `ChartPanel.tsx` requested
  1744 ms, last chart code 3913 ms, wait failed at 5019 ms. Subtle/dark: 2305, 1912, 4187, 5040 ms. The design's figures match.
- **Load evidence.** `one-core-before-table.txt` has 16 rows and 5 failures, 4 light and 1 dark. "Rows to canvas" reaches 4624 ms,
  which is the design's reason to split off the code's load.
- **Forced evidence.** `forced.txt`: the wait as written fails in both themes, and the chart appears after 6870 and 6874 ms.
- **D1.** `ChartRenderer.tsx` renders `.chart-panel__canvas` and `<Suspense fallback={<PanelSuspenseFallback />}>` together, and the
  fallback carries `.suspense-fallback--panel`. So step 2 cannot pass early once step 1 has.
- **D2.** All six places exist and hold a default 5 s canvas wait on a first chart load. I read every `canvas` wait in `e2e/` and
  compared it with the files that use the nightly tag. Only the three named nightly places start such a wait on a first load.
- **The new load runs can be done as planned.** With `HELIO_E2E_SLOW=1`, `--grep @nightly --list` on the three files gives 10 tests:
  2 primitives, 4 surface matrix, 4 pipeline editor. `cold-run.sh` takes the spec path as an argument.
- **HEL-2336.** `evidence/hel2336/main.txt` ends "10 passed"; the old-code run lists failures in both cases.

### Stated selection criterion

"15 s is the ceiling `waitForPanelGrid` and HEL-1651's wait already use for "the app's data is on screen". Steps 1 and 2 wait for an
event, so a fast page passes them at once. This goes further than HEL-1651, where the 5 s still covered loading the chart's code:
now it covers only the drawing. A chart that never draws still fails within 5 s, and a chunk or an answer that never comes fails with its own name."

### Prior change requests

- skeptic-design-1.md #1: "**A nightly copy with the same cause is missed, and the design says there is none.**" Three parts:
  - "add this place to D2 and to task 1.2, using `waitForChartCanvas(d)`. `OutputPreviewPane` renders the same `ChartRenderer`, so the selectors match inside the dialog. Keep the height poll that follows it;" — RESOLVED (D2 names `cases.ts:54`, scoped to the dialog, height poll kept; task 1.2 agrees).
  - "add `hel1774-modal-scroll-pipeline-editor.spec.ts` to the nightly runs of task 1.6, and update the counts in the proposal ("one more nightly copy", "one edited", "the five places");" — RESOLVED (task 1.6 names it; the proposal says "two more nightly copies" and "two edited"; D2 and task 1.2 say six places).
  - "replace the false sentence in D2 with the real list of nightly tests that show a chart and why each is safe." — RESOLVED (the table in D2, checked above).
- skeptic-design-2.md #1: "**The load proof covers one of the three affected nightly copies.**" Two parts:
  - "Extend task 1.5 and the Proof section: run the `@nightly` cells of those two files on one core with `cold-run.sh` as well, more than once, and save the table. The script already takes the spec path as an argument." — RESOLVED (task 1.5 and Proof: both files, one core, fresh servers, 2 rounds each, table saved).
  - "Say how a red run is read: a failure at `waitForChartCanvas` is a failure of this repair; a failure at another wait is recorded with its own cause and not hidden." — RESOLVED (Proof, "How a red one-core run is read"; task 1.5 repeats it).

### Criterion drift

Unchanged from round 2, word for word. Round 1 to round 2 was a refinement: it only states openly that this goes further than HEL-1651.

### Verdict: CONFIRM

### Non-blocking notes

- **Task 1.5, avoid an empty run.** `cold-run.sh` sets `HELIO_E2E_SLOW=1` only when its theme argument is `dark`. The nightly cells of
  `hel1584` and `hel1774` (the light ones too) exist only with that variable. Pass `dark` for these two files, and check that the
  saved output counts 4 nightly tests for each.
- **Task 1.3, use both sets of delays.** With the delays of `forced.txt`, the rejected table-row wait also passes ("data first",
  6 ms). With those of `forced-code-never-in-time.txt` it fails (5007 ms). Run the helper under the second set as well: that is the
  case that shows step 2 is needed.
- The proposal's list of four pull-request tests of the same shape is still not complete. `hel2033-pipeline-resizable-panes-fit-and-chart:96`
  and `hel1632-live-output-baseline-burst-and-stale:95` also start a 5 s chart wait soon after opening a pipeline. They are not
  nightly, so the ticket does not need them. Write "for example" instead of "four".
