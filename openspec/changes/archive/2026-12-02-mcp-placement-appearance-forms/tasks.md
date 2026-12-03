## Standing Constraints

## 1. Red first (helio-mcp)

- [x] 1.1 Write failing handler tests: place_outputs item appearance in the batch body (absent when not given; a placement with appearance {chart:{legend:{...}}} sends a chart with no chartType and axisLabels x/y label ""); create_content_panel form body; update_dashboard appearance-only (both keys required)/name-only/neither; commit the red run as .txt
- [x] 1.2 Rewrite scheduleTools.test.ts:214-222 into the positive update_dashboard drift guard (fields, replace semantics, return shape; keep the half asserting layout is NOT advertised as accepted); add drift tests for place_outputs appearance and create_content_panel form (names config.dataSourceId, never top-level dataSourceId); add a <=4096-char assertion for each of the three descriptions; include in the red commit

## 2. Implementation (helio-mcp)

- [x] 2.1 place_outputs: schema + handler + HelioApi.placeOutputs forward per-item appearance via a new placement normalization that never sets chart.chartType unless supplied (NOT withCompleteChartAppearance); 1.1 tests pass
- [x] 2.2 create_content_panel: add "form" to tool/handler/HelioApi types; document the POST /api/panels form keys from FormPanelConfig/FormFieldSpec AllowedKeys (config.dataSourceId binding); title updated; 1.1/1.2 pass
- [x] 2.3 update_dashboard: optional name + strict appearance object requiring both background and gridBackground, neither-supplied rejected; HelioApi.updateDashboard sends only supplied keys; description constant rewritten; correct dashboards.ts:97 comment; 1.1/1.2 pass
- [x] 2.4 The new <=4096 assertions pass and every other existing description test stays green

## 3. Verification against the real backend

- [x] 3.1 Lane DB, real backend: form create valid -> 201; missing config.dataSourceId/undeclared field/bad control/non-dataset source -> 400; unknown or foreign source -> 404; missing fields -> record outcome; MCP error text carries class, status and reason; record transcripts
- [x] 3.1b Real backend: place_outputs with appearance {chart:{legend:...}} on a bar Output stores no chart.chartType and its WHOLE stored chart object equals place-then-update_panel_appearance's; record transcript
- [x] 3.2 Confirm on the real backend that PATCH appearance replaces the whole object (omitted key -> transparent) and that update_dashboard + get_dashboard round-trips; record transcript
- [x] 3.3 Verify UI parity: locate the frontend write of PATCH /api/dashboards/:id appearance and the list read get_dashboard uses; set via API, confirm in the running UI; record evidence (API-through-proxy by the executor: ui-parity.txt; the real-browser confirmation is the evaluator's: eval-ui-parity.txt and screenshots)
- [x] 3.4 Mutation runs: revert each 2.x change in turn and confirm its test goes red; record

## 4. Enumeration

- [x] 4.1 Write mcp-surface-enumeration.md (method, excluded route groups named with reasons, every user-callable route field vs MCP tool, addressed/deferred with reason); persist via persist-evidence.sh

## 5. Tests

- [x] 5.1 Full helio-mcp suite, lint, typecheck green; no file grown past ~400 lines
