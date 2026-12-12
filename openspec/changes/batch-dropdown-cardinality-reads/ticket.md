# HEL-2091: Batch the dropdown cardinality reads in the dashboard panel list

## Description

Found while delivering HEL-2081. HEL-2081 batched the per-panel Output and pipeline reads in
`GET /api/dashboards/:id/panels`. The panel list now makes 8 statements, whatever the panel count.

One per-panel read is left. Each dropdown control on a column in the Output's schema still costs one cardinality read.
A dashboard with 4 such dropdowns makes 12 statements, and `PanelListStatementCountSpec` pins that number.

## Acceptance Criteria

- The dropdown cardinality reads for one panel-list request run as a constant number of statements, whatever the number
  of dropdowns.
- `PanelListStatementCountSpec` pins the new count for 4 and for 8 dropdowns and requires the two to be equal. A mutation
  that puts the per-control read back turns it red.
- Every caller's response body stays byte-identical. The HEL-2081 golden bodies (`PanelListGoldenSpec`, run under an
  RLS-enforcing role) still pass.
- The batched read stays on the same pool as the reads it replaces, and EXPLAIN on a large table shows no sequential scan.

## Agent notes

HEL-2081 archive: `openspec/changes/archive/2026-12-11-batch-panel-list-reads/`. Its `evidence-3-4-pool-and-residual.md`
still says this read was "not measured at scale". It has since been measured: 38/62 statements before HEL-2081 and 12/12
after, with 4 dropdowns. Correct that line in this ticket's change.

Driver brief (claims to verify): same pool and same database context (owner/RLS) as the reads replaced; a dropdown the
caller may not read still gets exactly the body it gets today (grantee, public/share-token viewer, anonymous caller); the
HEL-2081 goldens pass unchanged (a golden edited to pass is a defect); the archived evidence correction is a clearly dated
note, not a rewrite of history, and the PR says so.
