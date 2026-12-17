Section 7 (D8, AC6: partial appearance writes store no legend). The charts part (sections 1 to 5) is listed in the earlier evaluations.

- `backend/src/main/scala/com/helio/domain/model/ChartAppearance.scala` — `legend: Option[ChartLegend]`, `Default.legend = None`, patch `legend: null` clears
- `backend/src/main/scala/com/helio/services/patchsets/PatchSetApplyRollback.scala` — rollback patch writes explicit `null` for an absent `legend`/`chartType`
- `backend/src/main/scala/com/helio/services/patchsets/PatchSetUndoInverse.scala` — same for undo
- `backend/src/test/scala/com/helio/api/routes/panels/PanelLegendOptionalRoutesSpec.scala` — new: PATCH, updateBatch, create, batch create store no legend; `legend: null` clears; a stored legend is kept
- `backend/src/test/scala/com/helio/api/routes/panels/PanelLegendSeamSpec.scala` — new: real routes pinned to the shared fixtures
- `backend/src/test/scala/com/helio/services/patchsets/PatchSetLegendlessChartRestoreSpec.scala` — new: rollback and undo of an edit that added a legend and a chart type
- `backend/src/test/scala/com/helio/api/protocols/panels/PanelAppearanceWireGoldenSpec.scala` — deliberate golden change (Default has no legend) and a stored-row round trip
- `backend/src/test/scala/com/helio/domain/model/PanelAppearanceMergeSpec.scala`, `.../api/ApiRoutesAppearancePatchSpec.scala`, `.../api/ApiRoutesImportRoundTripSpec.scala` — legend is an `Option`
- `helio-mcp/src/helioApi/panels.ts`, `helio-mcp/src/helioApi/placementAppearance.ts` — completion bases drop `legend`
- `helio-mcp/src/tools/placements.ts`, `helio-mcp/src/tools/write.ts` — tool descriptions
- `helio-mcp/src/helioApi.placementsAppearance.test.ts` — no legend sent unless given
- `schemas/panels/panel-appearance.schema.json` — `legend` leaves `required`; `schemas/panels/panel-appearance-patch.schema.json` — `legend` description
- `shared-test-fixtures/panel-appearance-legend/with-legend.json`, `without-legend.json` — seam fixtures
- `frontend/src/features/panels/ui/panelAppearanceLegend.contract.test.ts` — new: Ajv contract test and render of both fixtures
- `frontend/src/features/panels/ui/buildChartOption.ts` — `== null` check; `frontend/src/theme/appearance.ts` — stale comment
- `.claude/skills/helio-api-contract/SKILL.md` — optional legend and `legend: null`
- `openspec/changes/default-chart-rendering/` — red-run.txt, mutations.md, tasks.md
