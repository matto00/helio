## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD `3cdbbe15c66bdc281039674f793737d2921179a6` (planning artifacts are uncommitted). No servers were started and no
browser test was run in this round.

### What I verified (with evidence)

- **Cause: confirmed again from the CI traces** (`node canvas.cjs <trace>`). Full/dark: rows end 2207 ms, `ChartPanel.tsx` requested
  1744 ms, last chart code 3913 ms, wait failed at 5019 ms. Subtle/dark: 2305, 1912, 4187, 5040 ms. These are the design's figures.
- **D1 is sound.** `ChartRenderer.tsx:120-121` renders `.chart-panel__canvas` and `<Suspense fallback={<PanelSuspenseFallback />}>`
  together; `SuspenseFallback.tsx:17` carries `.suspense-fallback--panel`. `OutputPreviewPane` renders the same `ChartRenderer` inside
  `.output-preview-pane__chart`, so the scoped call in `cases.ts` matches.
- **The six places exist as cited.** `drivePrimitives:66`, surface-matrix `:71`, `cases.ts:54`, grid-entrance-and-feedback `:192`,
  grid-chart-grid `:216`, chart-entrance `:30-38`. The chart-entrance test reads its spans from an init-script recorder, so nothing in
  it depends on the table-row wait being removed.
- **The nightly list in D2 is right.** I listed `--grep @nightly` myself (38 spec files, 4 helper files) and compared it with every
  `canvas` wait in `e2e/`. The only 5 s canvas waits in nightly code are the three named ones and `hel2083-image-tinted-rows:118`,
  which runs after `openBoard`'s 30 s canvas wait (`hel2029-backgrounds.ts:132`). `hel1444`'s probe is a `locator.evaluate` with no
  `actionTimeout` in `playwright.config.ts`, so only the test limit bounds it. `hel1398` measures wrapper and notes.
- **HEL-2336:** `2f0bcba75` puts `key="refresh"` on the button in all three forms; `evidence/hel2336/main.txt` ends "10 passed".
- **Green run of `6d65d76c9`:** `gh run list` shows schedule run 52781061962, success, 15:29 UTC.

### Stated selection criterion

"15 s is the ceiling `waitForPanelGrid` and HEL-1651's wait already use for "the app's data is on screen". Steps 1 and 2 wait for an
event, so a fast page passes them at once. This goes further than HEL-1651, where the 5 s still covered loading the chart's code:
now it covers only the drawing. A chart that never draws still fails within 5 s, and a chunk or an answer that never comes fails with its own name."

### Prior change requests

- skeptic-design-1.md #1: "**A nightly copy with the same cause is missed, and the design says there is none.**" It holds three parts:
  - "add this place to D2 and to task 1.2, using `waitForChartCanvas(d)`. `OutputPreviewPane` renders the same `ChartRenderer`, so the selectors match inside the dialog. Keep the height poll that follows it;" — RESOLVED (D2 names `cases.ts:54`, scoped to the dialog, height poll kept; task 1.2 says the same).
  - "add `hel1774-modal-scroll-pipeline-editor.spec.ts` to the nightly runs of task 1.6, and update the counts in the proposal ("one more nightly copy", "one edited", "the five places");" — RESOLVED (task 1.6 names it; the proposal says "two more nightly copies" and "two edited"; D2 and task 1.2 say six places).
  - "replace the false sentence in D2 with the real list of nightly tests that show a chart and why each is safe." — RESOLVED (the table in D2; checked above).

The three non-blocking notes were also taken up (ruling C3 cited, "goes further than HEL-1651", "the chart's own data").

### Criterion drift

Refinement. The 15 s ceiling, the event waits and the 5 s drawing limit are unchanged. The new sentence only states openly that this
goes further than HEL-1651, as round 1 asked.

### Verdict: REFUTE

One gap in the proof plan. The approach itself needs no change.

### Change Requests

1. **The load proof covers one of the three affected nightly copies.** The ticket's "Done when" says: "Other nightly copies with the
   HEL-2335 cause are found and covered" and "The affected nightly copies pass locally, several times, **and under load**." D2 now
   names three affected nightly copies. The only load runs planned are task 1.5 and the Proof line "the same one-core cold run as
   before". That run is `repeat-cold.sh`, which passes a single file, `hel1573-motion-primitives-full-subtle.spec.ts`; every row of
   `one-core-before-table.txt` is a `Motion-*` row of it. The other two copies, `hel1584-motion-surfaces-surface-matrix.spec.ts` and
   `hel1774-modal-scroll-pipeline-editor.spec.ts`, get only normal-speed runs in task 1.6. No task covers this criterion for them.
   - Extend task 1.5 and the Proof section: run the `@nightly` cells of those two files on one core with `cold-run.sh` as well, more
     than once, and save the table. The script already takes the spec path as an argument.
   - Say how a red run is read: a failure at `waitForChartCanvas` is a failure of this repair; a failure at another wait is recorded
     with its own cause and not hidden.

### Non-blocking notes

- The proposal's Non-goals say "three pull-request tests of the same shape". There is at least one more:
  `hel588-cross-filter-panels-table-narrowing-and-indicator.spec.ts:294-299` goes to `/dashboards` and reaches the 5 s canvas wait in
  `clickPieChart` with little in between. It is not nightly, so the ticket does not need it. Add it to the list or write "for example".
- The proposal's Impact line "four `e2e/hel1573-*` / `e2e/hel1584-*` spec files" is right (two of each).
