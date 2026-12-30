## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `3cdbbe15c66bdc281039674f793737d2921179a6` (planning artifacts are uncommitted).

### What I verified (with evidence)

- **Cause of HEL-2335: confirmed from the CI traces.** I unpacked both failed traces again and ran `canvas.cjs`. Full/dark: rows end at 2207 ms, `ChartPanel.tsx` requested at 1744 ms, last chart code at 3913 ms, wait ends at 5019 ms. Subtle/dark: 2305, 1912, 4187, 5040 ms. The chart's chain runs inside the 5 s, as the design says.
- **Not the theme: confirmed.** `one-core-before-table.txt` holds 16 rows and 5 failures (4 light, 1 dark). The same two dark tests passed in the 5 other nightly results files.
- **HEL-2336 already repaired: confirmed.** The `2f0bcba75` diff puts one key on `RefreshButton` in all three render forms. The two saved probe runs are 10 of 10 failed before (`sameButton:false`, focus on `BODY`) and 10 of 10 passed on main. In both CI traces a `POST /api/run-reads` is open around the key press. No change is needed.
- **D1 is sound.** `ChartRenderer.tsx:120-121` renders `.chart-panel__canvas` and the Suspense fallback in one commit, so step 2 cannot pass early once step 1 has. I ran the three steps from a probe outside the repo:
  - rows never answered: fails at step 1, so `.chart-panel__canvas` does not exist without rows;
  - rows and code both held: passes after 11.8 s.
- **D2's three pull-request places and the two nightly ones: confirmed.** All load a `seedWorld` dashboard and then start a 5 s canvas wait.
- **D2's claim about "the other nightly tests": false.** See change request 1.

### Stated selection criterion

"15 s is the ceiling `waitForPanelGrid` and HEL-1651's wait already use for "the app's data is on screen". Steps 1 and 2 wait for an event, so a fast page passes them at once. The canvas limit now covers only the drawing, which is what it was written to catch: a chart that never draws still fails within 5 s, and a chunk or an answer that never comes fails with its own name."

### Verdict: REFUTE

### Change Requests

1. **A nightly copy with the same cause is missed, and the design says there is none.**
   Design D2 ends: "The other nightly tests that need a chart open it through `support/hel2029-backgrounds.ts` with a 30 s limit." That is not true. `e2e/support/modalScrollExtent/cases.ts:54-55` (case `output-editor`, run by `hel1774-modal-scroll-pipeline-editor.spec.ts`) waits the default 5 s for `.output-preview-pane__chart canvas` on its first load of `/pipelines/:id`. `suite.ts` runs it through `cells(...)` with `@nightly`, so four nightly cells have it (375 light, 390 light, 390 dark, 1280 dark).
   It is the same fault:
   - In a traced nightly run of that spec on one core, `ChartPanel.tsx` was first requested 364 to 454 ms **after** the canvas wait began, in all four cells. The rows also arrived inside the wait (233 to 321 ms). The waits took 0.9 to 1.0 s, so this copy has more margin than the two that failed, but nothing bounds it.
   - Forced: with the chart's code held 6.5 s, the unchanged case fails (`expect(locator).toBeVisible() failed`). Design D1's three steps, scoped to the dialog, then pass 2.9 s later. With no delay the unchanged case passes (control).

   The ticket's "Done when" says: "Other nightly copies with the HEL-2335 cause are found and covered." So:
   - add this place to D2 and to task 1.2, using `waitForChartCanvas(d)`. `OutputPreviewPane` renders the same `ChartRenderer`, so the selectors match inside the dialog. Keep the height poll that follows it;
   - add `hel1774-modal-scroll-pipeline-editor.spec.ts` to the nightly runs of task 1.6, and update the counts in the proposal ("one more nightly copy", "one edited", "the five places");
   - replace the false sentence in D2 with the real list of nightly tests that show a chart and why each is safe. What I found:
     - `hel2083-image-tinted-rows.spec.ts:118` has a 5 s canvas wait, but `openBoard` has already waited up to 30 s for a canvas. Safe.
     - `hel1444-footnoted-chart-canvas-widths.spec.ts` (`openDashboard`, then `yAxisProbe`) waits for the truncation note, which renders outside the Suspense boundary, then a fixed 1.5 s. It still passed at 1900 px with a 4 s and a 6.5 s delay on the code. I did not separately confirm that the delay was still pending when it measured.
     - `hel1398-chart-narrow-footnotes-geometry.spec.ts` measures the wrapper and notes, not the drawn chart.

### Non-blocking notes

- The Context and Planner Notes cite the owner's `preload-plus-state-wait` ruling as the one in force. In HEL-1651's archived design a later ruling (C3, `drop-preload-ship-state-wait+...`) replaced it. Cite that one.
- Say plainly in D1 that this goes further than HEL-1651. There the 5 s was meant to cover "the chart's chunk + init"; now it covers only the drawing. The reason given is good, but "the owner already chose this form of wait" does not quite cover it.
- A fact for the executor: in the editor dialog the rows are the preview's own rows. The step 1 message should say "the chart's data", not "the panel's".

### Probe record

Probes ran outside the repo against the lane servers and lane database. Playwright's teardown removed their throwaway users, and nothing was written to the worktree.
