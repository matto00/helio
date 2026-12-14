## Context

`DatasetRowGrid` keeps `activeCell` in `useState(null)` (`useDatasetRowGridState.ts`). `useDatasetRowGridDerived.ts`
defaults it to the first row's first column in a `useEffect` that runs after `rows`/`fields` change. The roving
`tabindex="0"` is rendered by the shared `DataGrid` from `activeCell`. So the commit that first shows rows has
`activeCell === null` and zero tab stops; the next commit (after the passive effect runs) has one.

The test awaits `screen.findByText("row-0")` and then reads `td[tabindex="0"]` synchronously. `findByText` resolves
as soon as the text is in the DOM. If the passive effect has not yet flushed (React 19.3, the repo's version, flushes passive effects of a
non-discrete update asynchronously; on a starved worker the gap widens), the read sees 0 tab stops. This is the
leading hypothesis, not a confirmed cause.

Other candidates to rule in or out: leaked state/timers/mocks from earlier tests in the file (`beforeEach` only calls
`jest.resetAllMocks()`); the store or virtualizer (`useDataGridLayout`) rendering rows before the cell row metadata
the tab stop depends on.

## Goals / Non-Goals

Goals: a probe-confirmed root cause; a fix at that cause; a red-then-green probe; repeated 3-worker runs under load.
Non-goals: timeouts, retries, refactoring the grid's keyboard model.

## Decisions

### D1. Root cause first (Iron Law: systematic-debugging)

Before any fix, the executor commits a red probe that reproduces 0 tab stops deterministically, e.g. a test that
observes the DOM at the moment rows first appear (a `MutationObserver` or a render probe recording every commit's
tab-stop count) and asserts each commit that contains rows has exactly one tab stop; or a CPU-contention run of the
unmodified file (niced busy loops, at most 3 workers, stopped by exact PID). The probe's output is saved as `.txt`
evidence and committed before implementation code.

### D2. Fix where the cause is

- If the probe shows a committed render with rows and no tab stop: fix the product. Preferred shape: derive the
  effective active cell during render (the stored cell if its row and column still exist, else the first row's first
  column, else `null`) and render the roving tab stop from that derived value, so no commit with rows lacks a tab
  stop. The existing effect may remain to sync state, or be removed if the derivation makes it redundant; behaviour
  on page change and row delete (re-default to the first cell) must be unchanged, covered by the existing tests.
- If the probe shows the product never commits such a render and the test reads too early: change the test to wait
  on the product's guaranteed condition (e.g. `await waitFor` on the tab-stop count), and record why.
- If another cause is found (leak between tests), fix that and record the evidence.

### D3. Proof

Red probe committed before the fix (C12); green after. Then the full file passes N repeated runs (N stated, at
least 20) with `--maxWorkers=3` under niced CPU load, plus the other DatasetRowGrid test files and the shared
DataGrid tests pass. Any load generator is stopped by exact PID.

## Risks / Trade-offs

- Deriving the active cell during render changes when `onActiveCellChange` consumers see the default; check every
  `activeCell` reader (`useDatasetRowGridEditing`, keyboard handlers, `focusActiveCell`) uses the same effective value.
- No file this change creates or grows may pass ~400 lines; split in this change if it would.
