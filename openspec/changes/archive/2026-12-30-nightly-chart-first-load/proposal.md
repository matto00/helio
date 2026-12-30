## Why

A release needs a green nightly run on its exact commit. The night of 2026-12-30 was red: two tests timed out waiting for a
chart. The cause is a wait that starts too early, not the dark theme and not the product, so it can turn any night red.

## What Changes

- One shared test helper, `waitForChartCanvas`, waits for the chart in its real steps: the panel's data has arrived, the
  chart's code has loaded, then the canvas is visible. The canvas keeps the 5 s limit it has today.
- The two failing tests use it, and so do other tests that start the same 5 s wait before the chart's code has loaded: two more nightly copies (`hel1584` surface matrix, the Output editor case of
  `hel1774`) and three pull-request tests.
- `jest.config.cjs`: the ignore patterns for `frontend/`, `e2e/` and `openspec/` are tied to the repo root. Without that, the root
  suite finds no tests in a worktree whose branch name holds `frontend/`, and the commit hook refuses every code commit there.
- HEL-2336 needs no change. HEL-2333 (`2f0bcba75`) removed its cause; the proof is saved with this change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. No requirement of the product or of the nightly run changes (`skip_specs: true`).

## Impact

`e2e/support/` (one new file, two edited) and four `e2e/hel1573-*` / `e2e/hel1584-*` spec files. `jest.config.cjs`, ignore patterns only. No product code, no new test, no
added browser time, no dependency, no workflow file.

## Non-goals

- Loading the chart's code earlier in the product.
- Other chart waits: those with their own 15 s or 30 s limit, those that start after the page is quiet, and
  pull-request tests of the same shape with other seeds that have never been reported (for example `hel572-chart-click-drilldown`,
  `hel1306-chart-reference-lines-editor`, `hel1775-output-editor-chart-fills-card`, `hel588-cross-filter-panels-table-narrowing-and-indicator`).
