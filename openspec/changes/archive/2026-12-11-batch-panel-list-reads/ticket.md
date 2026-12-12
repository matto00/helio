# HEL-2081: Batch the per-panel Output and pipeline reads in the dashboard panel list

## Description

Found while delivering HEL-2048.

`GET /api/dashboards/:id/panels` still reads each Output panel's Output and its pipeline separately. A dashboard with 12
Output panels costs 34 statements on the privileged pool. `PanelListStatementCountSpec`, added by HEL-2048, pins that
count.

## Acceptance Criteria

- The panel list reads Outputs and pipelines in a fixed number of statements, whatever the number of panels. Lower the
  count that `PanelListStatementCountSpec` pins, and keep it able to fail.
- Every caller's access result is unchanged: owner, creator, viewer grantee, share token, anonymous and stranger. Removed
  and revoked panels behave as before. Prove it on a harness that enforces RLS.
- The response body is byte-identical for every caller.

## Driver brief (owner ruling 2026-12-11; every statement is a claim to verify)

- First ticket of the polish batch; follows up HEL-2048.
- Access matrix to cover: owner, creator, viewer grantee, editor grantee, share token, anonymous on a public dashboard,
  stranger; removed panels, revoked-creator panels (HEL-1863), and the HEL-2048 `outputKind` and HEL-2029
  `dashboardBackground` fields. Golden bodies captured BEFORE code changes, diffed after.
- Prove access rules on a NOBYPASSRLS harness and say which pool each batched read uses.
- Pinned count lowered to a constant independent of panel count; a mutation reintroducing the per-panel read turns it red.
- EXPLAIN for the batched read on a dashboard with many panels; no sequential scan on a large table.
- Merge main before the final gate. Any file this PR creates or grows past ~400 lines is split in this PR.
