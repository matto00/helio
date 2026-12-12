## Why

After HEL-2081 the dashboard panel list (`GET /api/dashboards/:id/panels`) still makes one `node_snapshots` cardinality
read per dropdown control whose column is in the Output's schema (4 dropdowns: 8 + 4 = 12 statements). The statement
count still grows with the dashboard's content.

## What Changes

- The panel-list read computes every dropdown's capped distinct-value count in ONE statement on the privileged
  (system-context) pool, the same pool as today's per-control `distinctValueCountCapped` read, skipped when no dropdown
  needs a count.
- Read-time orphan classification consumes the pre-computed counts through the SAME eligibility decision
  (`OutputControlEligibility.kindsFor`, `cardinalityEligible`) the write-time check uses; the write-time path is unchanged.
- `PanelListStatementCountSpec` pins the count for 4 and 8 present-column dropdowns and requires them equal.
- New golden bodies (added, never editing the HEL-2081 goldens) cover every dropdown outcome before the code change.
- A dated correction note in HEL-2081's archived `evidence-3-4-pool-and-residual.md` replaces the stale "not measured at
  scale" claim without rewriting the original text.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

(none: performance-only, response bodies byte-identical; `skip_specs: true`)

## Non-goals

- Batching the write-time control validation (`OutputControlsValidator.reject`).
- Changing admission, the HEL-1863 standing predicate, any response field, or the cardinality cap (50).
- An index on `data ->> column` (the per-node `HashAggregate` scan cost is unchanged; only statement count changes).

## Impact

Backend only: `PublicPanelListResolver`, `OutputControlsValidator`, a new node-snapshot batch-count read, the count spec,
a golden spec extension. No schema, migration, API or frontend change.
