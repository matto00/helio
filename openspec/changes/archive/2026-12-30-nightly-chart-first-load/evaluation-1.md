## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed `85a680341b9d5173d2ae6c138bc850bf8badc34f` against base `3cdbbe15c` (resolved live).

### Phase 1: Spec Review — PASS

Issues: none.

- **Cause named, shown and removed.** The 5 s canvas wait started when the grid's cards existed, before the panel had its rows and
  before the chart's code was requested. `forced.txt` has the old wait failing in both themes (5006 and 5007 ms), with the chart
  shown at about 6.9 s. The same delays pass through the helper in `forced-after.txt` (6888 and 6883 ms).
- **HEL-2336 needs no change.** The same forcing gives 10 of 10 failed before HEL-2333 (`before-hel2333.txt`) and 10 of 10 passed
  on main (`main.txt`).
- **Other nightly copies.** I listed `--grep @nightly` and searched `e2e/` for canvas waits. No nightly test is left with this fault.
  `hel2120-text-contrast-crossfilter:38`, also a 5 s wait, runs after `openBoard`, which has its own 30 s canvas wait.
- **Runs.** Normal speed: 3 rounds of 12 nightly tests and 21 pull-request tests, all green. One core: 27 of 28 green. The one
  failure is reported in `changed-files.md`; all three steps of the chart wait had passed in that test.
- **Scope.** Only `e2e/` and the change directory. None of the forbidden files is touched, no test is added, and there is no retry.
  The canvas limit is still 5 s.
- **C1 honoured.** `forced.txt`, `one-core-before-table.txt` and `forced-code-never-in-time.txt` are byte-identical to the run
  copies, and the first two were committed in `0906ea30a`, before the repair.

### Phase 2: Code Review — PASS

Issues: none.

- **Gates.** `lint` and `format`: exit 0, through `run-gate.sh`. Run by me, all exit 0: `check:e2e-types`, `typecheck`,
  `check:test-rules`, `check:e2e-evidence-paths`, `check:e2e-guard-boot-wait`, `check:e2e-user-cleanup`, `check:openspec`,
  `check:spec-structure`, `check:no-credential-leak`. No `frontend/**` or `backend/**` file changed, so no build or backend run.
- **Skipped hook (`git commit -n`).** Disclosed in the commit message, and the reason holds: root `jest --listTests` finds 0 files
  here, and 144 with `/frontend/` anchored to `<rootDir>`. The hand-run logs match what jest lists: root 144 suites, 1451 tests
  passed; frontend 1470 suites, 14686 tests passed. I did not run the suites again. The logs show summaries, not an exit status.
  Both were only in scratch, so I persisted them under
  `/home/matt/Development/helio/.concertino/runs/HEL-2335/evidence/.concertino/scratch/HEL-2335/probe/`
  (`root-jest.txt`, `frontend-jest.txt`).
- **The helper matches the product code.** `ChartRenderer.tsx` renders `.chart-panel__canvas` around the `Suspense` whose fallback
  is `.suspense-fallback--panel`. The order of the steps matters, and the comment says what happens if the class is renamed.
- **The helper can fail.** `can-fail.txt` has one run per step, each red under its own name (15 s, 15 s, 5 s).
- **`cases.ts`.** The helper is scoped to the dialog. The height poll on `.output-preview-pane__chart canvas` stays, so the check on
  the preview pane's own canvas is not lost.

### Phase 3: UI Review — PASS

No product code changed, so this phase is limited to the dark dashboard, as the brief asked.

- I ran the two tests that failed in the nightly run once more: one core, fresh servers, cold Vite cache. Both passed. In
  `full / dark` the data took 2179 ms and the code 3466 ms, 5645 ms together, so the old 5 s wait would very likely have failed there.
  Table: `/home/matt/Development/helio/.concertino/runs/HEL-2335/evidence/.concertino/scratch/HEL-2335/ev-dark-1-table.txt`
- The dark dashboard renders correctly, with the metric, the four-bar chart and the table:
  `/home/matt/Development/helio/.concertino/runs/HEL-2335/evidence/e2e-evidence/HEL-1573/subtle-dark-2-home-settled.png`
- Not checked: breakpoints, keyboard, console and error states. Nothing in the diff can change them.
- Servers stopped; ports 7767 and 10674 are free.

### Overall: PASS

### Non-blocking Suggestions

- The one-core failure (`a-dark-2`, all 5 row records `inferred`) can also turn a very slow night red. It is a different cause and
  outside this ticket. Mention it in the PR so that it is recognised if it returns.
- `hel572-chart-click-drilldown` and `hel1306-chart-reference-lines-editor:124` keep a plain 5 s canvas wait. The proposal
  leaves them out on purpose; the helper is the ready repair if either is reported.
