## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 97200f8693db28c8896e95542593b103dea7cec4 (planning artifacts are uncommitted in the change dir).

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/datasetrowgrid-tab-stop-flake/HEL-2133`.
- **Artifacts read:** ticket.md, proposal.md, design.md, tasks.md, workflow-state.md, .openspec.yaml (`skip_specs: true`).
- **Design claim: `activeCell` starts as `null` in state.** Confirmed. `useDatasetRowGridState.ts:8` has `useState<ActiveCell | null>(null)`.
- **Design claim: the default is set in a passive effect after rows/fields change.** Confirmed. `useDatasetRowGridDerived.ts:46-59` defaults to `{rows[0].id, fields[0].name}` and re-defaults when the stored row or column is gone. Both happen inside `useEffect`.
- **Design claim: the roving tab stop is rendered from `activeCell` by the shared DataGrid.** Confirmed. `DataGridBody.tsx:105` computes `gridMode && activeCell?.rowId === thisRowId && activeCell?.columnKey === col.key`. `DatasetRowGrid.tsx:309` passes the stored `activeCell` straight through. So the first commit that renders rows has no `tabindex="0"` cell, and the hypothesis is structurally real.
- **Design claim: the test reads synchronously after `findByText`.** Confirmed. `DatasetRowGridFocusAndConflict.test.tsx:46-49` awaits `findByText("row-0")`, then calls `querySelectorAll('td[tabindex="0"]')` with no wait. RTL 16.3.2 `asyncWrapper` drains with only a `setTimeout(0)` (`node_modules/@testing-library/react/dist/pure.js:91-98`). Whether React's scheduled passive-effect task and the follow-up re-render land before that timer is a race between tasks, which fits a failure that shows up only on a slow worker.
- **AC coverage:**
  - AC1 (root cause first, evidence recorded) maps to D1 and tasks 1.2-1.3.
  - AC2 (fix the product if it briefly has no tab stop, otherwise wait on the guaranteed condition; no timeouts or retries) maps to D2, task 2.1 and the Non-goals.
  - AC3 (probe red before the fix, green after; repeated 3-worker runs) maps to D3 and tasks 3.1-3.2. Task 3.2 sets at least 20 runs and requires the count to be stated.
  - Nothing is out of scope.
- **`activeCell` readers listed in the Risks section:** checked by grep.
  - `useDatasetRowGridEditing.tsx:319-338` (keyboard edit/delete).
  - `useDataGridLayout.ts:65-121` (arrow navigation and focus-follow).
  - `DataGridBody.tsx:105` (tab stop).
  - `focusActiveCell` queries the DOM, so it follows whatever renders.
  - The design's instruction to give every reader the same effective value covers all of these.
- **Contract updates:** none needed. This is a frontend timing and a11y fix with no API or schema change. `skip_specs` is justified because the dataset-row-grid spec already requires exactly one roving tab stop.
- **Placeholders:** none blocking. The one open branch in D2 (keep or remove the effect) has a clear acceptance signal: the existing page-change and row-delete re-default tests.

### Verdict: CONFIRM

### Non-blocking notes

1. design.md says "React 18 flushes passive effects ... asynchronously". The repo is on React 19 (`frontend/package.json:25-26`: `^19.3.1`). The mechanism still holds, because a resolved-promise update is not discrete, so its passive effects and the follow-up re-render are scheduled tasks. The executor should state the right version in the root-cause evidence.
2. A render-commit observer (D1, first option) will be red against the current code almost by construction. It proves a rows-without-tab-stop commit exists, but not that the CI read lands in that window. The root-cause `.txt` should link the two: the RTL `setTimeout(0)` drain against React's scheduled effect and re-render. A CPU-contention reproduction of the unmodified assertion would also do it.
3. The same synchronous-read pattern appears in 17 places across 4 test files (FocusAndConflict, PagerAndFocusPaths, PagerAndFocusPaths.addRow, KeyboardMatrix). Two examples in this file:
   - The page-change test reads at line 66.
   - The same test reads again at line 77 after `findByText("page2-row")`. There the stale `r0` active cell gives 0 tab stops until the re-default effect runs.

   The preferred product fix (derive the effective cell during render) closes all of them. If the executor takes D2's test-only branch instead, every such read must wait, not just the one named in the ticket.
4. tasks.md has an empty "## Standing Constraints" heading. Fill it in or remove it.
5. With a render-time derivation, check that `useDataGridLayout`'s focus-follow effect does not steal page focus on first load. Its containment check at lines 95-121 should already prevent that. Add an assertion that `document.activeElement` is not inside the grid before any interaction.
