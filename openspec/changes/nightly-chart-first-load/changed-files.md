- `e2e/support/chartReady.ts` — new: `waitForChartCanvas` waits for data, then chart code, then the canvas (5 s, unchanged)
- `e2e/support/hel1573-motion-primitives.ts` — the failing nightly wait uses the helper
- `e2e/support/modalScrollExtent/cases.ts` — Output editor case uses the helper, scoped to the dialog; height poll kept
- `e2e/hel1584-motion-surfaces-surface-matrix.spec.ts` — uses the helper
- `e2e/hel1584-motion-surfaces-grid-entrance-and-feedback.spec.ts` — chart refresh test uses the helper
- `e2e/hel1573-motion-grid-chart-grid.spec.ts` — uses the helper
- `e2e/hel1573-motion-grid-chart-entrance.spec.ts` — the helper replaces the table-row wait of HEL-1651

## Root cause and proof

- **Root cause (test layer):** the 5 s canvas wait began when the grid's cards existed, before the panel had its rows and before the chart's code had loaded.
- **Probe before the repair:** `evidence/hel2335/forced.txt`, `one-core-before-table.txt`.
- **After:** `forced-after.txt` (both delay sets, both themes), `can-fail.txt` (each step fails under its own name), `one-core-after-table.txt`, `normal-nightly.txt` (12 tests, 3 rounds), `normal-pr.txt` (21 tests).

## One other failure in the one-core runs (not repaired here)

- 1 of 28 one-core tests failed: `a-dark-2`, primitives subtle/dark, "at least one real (not inferred) record". No chart wait failed.
- Cause: all 5 row stagger records were `inferred`, which `motionRecorder.ts` does when an animation has already ended by the time its `animationstart` handler runs. The animations run at page load, before the chart wait.
- Compared with the runs before the repair (`inferred-rows.txt`): 1 to 3 of 5 rows were already inferred in several of them. 5 of 5 was not seen there, and not at normal speed.
