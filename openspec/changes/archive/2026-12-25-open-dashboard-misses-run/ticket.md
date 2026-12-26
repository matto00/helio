# HEL-2269: e2e hel1575-dashboard-tabs-dot-away:117 fails at random: an open dashboard never re-reads after a run

## Description

`e2e/hel1575-dashboard-tabs-dot-away.spec.ts:117`, "a run while the tab is active, then leave and return within the TTL:
still warm", fails at random on main. The failing step is line 125: the test runs a pipeline while its dashboard is open
and waits up to 20 seconds for the cards to read their rows again. No read was made.

Find out first whether the product or the test is at fault. Done when the cause is shown by a probe, and either the app no
longer misses the event or the test waits for the listener before it starts the run.

Driver comment (claims, to verify): run events are not replayed, and `pipelineRunFanout.ts` has two gaps. (1) `connect()`
reads `runs/latest` first and opens `run-events` afterwards; a run finishing in between is seen by neither. (2) On the very
first connect the latest run becomes the baseline without telling the cards; if it finished after the cards read their
rows, they stay out of date. Don't fix the e2e test by adding a wait.

## Acceptance Criteria

Scope as ruled by the driver on 2026-12-25, after the full plan (now HEL-2273) proved too large for this one:

- A run that ends between the `runs/latest` read and the event stream opening is picked up, on a first connect and on a
  reconnect (gap G1). Frontend only: no backend, API or schema change.
- Named as known remaining gaps, not fixed here: a run that ends after the cards read their rows and before the first
  `runs/latest` read (G2); a run announced while a card's rows are loading (G3); a subscription at the exact moment a run ends
  on the server (G4); a run recorded as succeeded before its rows are stored (G5).
- The cause is shown by a probe that controls the order of events, red on current main.
- The existing rules hold: no notification on a plain page load, none twice for one run, a running run is never the baseline.
- A run seen in the record while its rows are still being stored does not leave the cards on old rows.
- The cost is at most one more `runs/latest` read per pipeline on the first open of a dashboard, measured against the
  request-budget specs; none on a return or a reconnect.
- `hel1575-dashboard-tabs-dot-away` passes at least 20 repeated runs with 2 workers; the e2e test is not changed to wait.
- `usePipelineRunEvents.ts` (the pipeline editor) is assessed for the same gap; fixed here only if small.
- No migration.
