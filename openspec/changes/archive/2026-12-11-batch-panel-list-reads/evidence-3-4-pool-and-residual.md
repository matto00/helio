# Task 3.4: which pool each batched read uses, and the residual

## Pool per read (measured: PanelListStatementCountSpec's StatementLog, `priv`/`app` labels, 12 and 24 panels)

Head: `app=0 priv=8` for both seeds. In that harness (`OutputHistoryApiHarness`) every statement of the route is on the `priv`
pool. (`TwoUserRlsApiFixture` is a TEST fixture that builds `DbContext(appDb, privilegedDb)` the way `ApiRoutes` does; it is not
production wiring.) In production the pools are the same as before this change, by the repositories' own contracts:

| #   | Statement                                         | Pool                                                        |
| --- | ------------------------------------------------- | ----------------------------------------------------------- |
| 1-2 | dashboard row, public-grant exists (admission)    | unchanged (admission)                                       |
| 3-4 | panels count and page                             | unchanged (`findAllByDashboardId`, `accessAlreadyGranted`)  |
| 5   | standing statement (`liveOutputKinds`)            | privileged (`withSystemContext`), unchanged                 |
| 6   | Outputs batch `OutputRepository.findByIdsInternal`| privileged (`withSystemContext`): same pool as `findByIdInternal`, which it replaces |
| 7   | pipelines batch `PipelineLookupOps.findByIdsInternal` | privileged (`withSystemContext`): same pool as the `findByIdInternal` it replaces |
| 8   | dashboard layout row (`storedLayoutFor`)          | privileged, unchanged                                       |

The batch id sets are the Output ids of the page's panels the standing statement kept live and the pipeline ids of those Outputs:
no new row or column is readable, only fewer statements. A removed panel's Output and pipeline id never enter either statement
(PanelListGoldenSpec's id-set test, killed by mutation 2).

## Dropdown residual

MEASURED (follow-up cycle): with the dropdowns' column `team` declared in each Output's schema, the 4-dropdown seeds cost
`priv=12` at 12 panels and `priv=12` at 24 panels (`PanelListStatementCountSpec`, "the residual dropdown cardinality reads":
8 + one cardinality read per dropdown, equal across panel counts, `app=0`). The residual is one statement per dropdown, never per panel.

The design assumed up to one cardinality read per dropdown control after the batch. Measured: 0 in the empty-schema seeds, because
`seedPipelineWithOutput` stores an Output with an empty schema, so the control column is absent and `isOrphaned` decides without a
read (see evidence-1-1). By the code (`OutputControlsValidator.controlEligible`), a dropdown on a column PRESENT in the Output schema
makes one `node_snapshots` cardinality read per such control; that is not batched here (Non-goal) and was not measured at scale in
this change. The ticket's AC (Outputs and pipelines in a fixed number of statements) is met; the residual is raised as a follow-up
triage item in the report.

> **Correction (2026-12-12, HEL-2091).** The paragraph above says the residual "was not measured at scale in this change". That is
> not accurate for the statement count: the residual WAS measured, 12 statements at 12 panels and 12 at 24 panels with 4
> present-column dropdowns (the pin added in HEL-2081's follow-up cycle, quoted two paragraphs up). The pre-HEL-2081 figure for
> the same 4-dropdown seed is 38 (12 panels) and 62 (24 panels): the table below's base counts 34 and 58 plus the 4 per-dropdown reads,
> derived by arithmetic here, not re-measured. HEL-2091 batched that read: the same seed now costs 9 statements (8 plus one batched
> `node_snapshots` read) for 4 dropdowns and for 8 dropdowns (before HEL-2091: 12 and 16). See
> `openspec/changes/batch-dropdown-cardinality-reads/` (archived under its own dated directory once merged). The original text above is left as written.

## Base and head counts

| seed      | base (a599a03f3) | head |
| --------- | ---------------- | ---- |
| 12 panels | 34               | 8    |
| 24 panels | 58               | 8    |
