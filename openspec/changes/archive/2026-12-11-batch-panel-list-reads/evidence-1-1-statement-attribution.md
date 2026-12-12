# Task 1.1: attribution of the 34 statements on current main (a599a03f3), by SQL text

Source: `PanelListStatementCountSpec` run unchanged except for a println of each `StatementLog` entry (pool + normalised SQL
text). Run: `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.api.routes.dashboards.PanelListStatementCountSpec"`,
12 live Output panels, anonymous public viewer, after a warm-up read. Result: `app=0 priv=34`.

All 34 run on the privileged pool in this harness (`OutputHistoryApiHarness` wraps the app pool and the privileged pool;
the route's own admission and panel reads are counted on `priv` there, so `app=0`).

| #     | SQL text (start)                                                                 | Source                                            |
| ----- | -------------------------------------------------------------------------------- | ------------------------------------------------- |
| 1     | `select ... from "dashboards" where "id" = ...`                                  | admission (`authorizeResourceWithSharing`)        |
| 2     | `select exists(select ... from "resource_permissions" where ... 'dashboard' ...)` | admission (public grant check)                    |
| 3     | `select count(1) from "panels" where "dashboard_id" = ...`                       | `panelRepo.findAllByDashboardId` (page total)     |
| 4     | `select "id", "dashboard_id", "title", ... from "panels" ...`                    | `panelRepo.findAllByDashboardId` (page rows)      |
| 5     | `select o.id, o.kind from outputs o join pipelines pl ... where o.id = any(?)`   | HEL-1863 standing statement (`liveOutputKinds`)   |
| 6-33  | 12 x `select ... from "outputs" where "id" = '<uuid>'` (`outputs(row)`)          | `resolveDataAsOf`, one per live Output panel      |
|       | 12 x `select ... from "pipelines" where "id" = ...` (`pipelines(row)`)           | `resolveDataAsOf`, one per live Output panel      |
|       | 4 x `select ... from "outputs" where "id" = ...` (`outputs(row)`)                | `resolveOrphanedControlIds`, panels with controls |
| 34    | `select ... "layout" ... from "dashboards" where "id" = ...`                     | `storedLayoutFor` (`dashboardRepo.findByIdInternal`) |

Total: 4 + 1 + (12 + 12) + 4 + 1 = 34. The design's inference (1 + 12 + 12 + 4 + 1 + 4) is confirmed, with the 4
upstream statements being admission (2) plus panel count and page. The 4 `outputs(row)` reads of
`resolveOrphanedControlIds` are the panels with a dropdown control (i % 3 == 0 over 12 panels); the dropdown cardinality
reads (`OutputControlsValidator.isOrphaned`) issue NO statement in this seed: `seedPipelineWithOutput` stores an Output
with an empty schema, so the control column `team` is absent from it and the control is orphaned by the schema check
before any `node_snapshots` read. The dropdown residual is therefore 0 in the count spec's seed (the design assumed up
to 4 more); a golden-spec dropdown on a column that IS in the schema would add one cardinality read each.

Interleaved statement order in the log: the per-panel reads run concurrently, so the outputs/pipelines rows interleave.

Batched head target (design D5): 4 + 1 + 1 (outputs batch) + 1 (pipelines batch) + 1 = 8, plus one per dropdown
cardinality read that the seed actually triggers (measured at head).
