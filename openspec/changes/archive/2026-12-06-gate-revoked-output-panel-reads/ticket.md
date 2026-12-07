# HEL-1863: A revoked editor's Output keeps feeding the dashboard and its share view

## Description

Found in the Nov 24 pre-release security review. Confidence medium-high.

### Why

* Output ownership is checked only when a panel is written (`services/panels/PanelBindingChecks.scala` `rejectMissingOutput` → `findByIdOwned`).
* Revoking a grant deletes only the grant row (`services/PermissionService.scala:53-61`; now `services/auth/PermissionService.scala`).
* Public read paths load the Output with no ownership check (`api/routes/dashboards/PublicPanelOutputResolver.scala`, `PublicPanelRowsResolver.scala` via `findByIdInternal`).
* After user B loses access, the owner, viewers and share-link holders still get live rows from B's pipeline.

## Acceptance criteria

- [ ] Reads check that the Output's owner still owns the dashboard or still holds a grant on it; otherwise the panel shows an "access removed" state.
- [ ] Or: revoking a grant detaches or locks that user's panels, with a visible notice.
- [ ] A test covers revoke followed by an owner read and a share-link read.

## Premise validation (orchestrator, 2026-12-06)

See `.concertino/runs/HEL-1863/evidence/premise-validation.md`. Verdict: minor-staleness. The read
surface is wider than cited: panel rows / filter-capabilities / distinct-values, output-meta,
provenance, history, insight, the panel list (dataAsOf, orphaned control ids), `/panel-status`
(HEL-1786), `/dashboard-changes` (HEL-1575) and the dashboard ask tools (HEL-1745) all resolve a
panel's Output with `findByIdInternal`/`findByIdsInternal` and no check of the Output owner's
standing on the dashboard. "Output owner" is `outputs.owner_id` (the Output's creator, who may be a
pipeline editor rather than the pipeline owner).
