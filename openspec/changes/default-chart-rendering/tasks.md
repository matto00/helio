## 1. Red first

- [x] 1.1 Write failing unit tests for D1-D5 on the built option (measured shapes: canvas 496x194 and 496x154, the endpoint categories, 8 long names, Goal at 400) and commit the red output as `red-run.txt` in this change directory (verbatim blocks; see its header for which files were main's; the pre-commit hook runs the tests, so the red state was never committed on its own, see the PR)
- [x] 1.2 Turn `/home/matt/Development/helio/.concertino/scratch/HEL-1566/hel1566-repro.spec.ts` (the reproduction script) into `e2e/hel1566-chart-defaults.spec.ts` with assertions; at most 4 pipelines per dashboard (each holds a live event stream and Chromium allows 6 connections per host over HTTP/1.1)

## 2. Legend (D1, D2)

- [x] 2.1 Optional `ChartAppearance.legend`; render-time default without a legend; `appearanceToEChartsOption` fallback
- [x] 2.2 Automatic legend pass, including the overlay and grid-clearance ordering; pie exempt
- [x] 2.3 Check every `defaultChartAppearance` user (Output preview, history chart, live Output, `UsageChart`) renders the intended legend

## 3. Category labels (D3)

- [x] 3.1 `barCategoryLabels.ts`: slot width, wrapping, ellipsis, font retry, horizontal cap, x-axis-name room, value-label room (fractional ticks, a reference line longer than the data), percentage insets (stored left/right legend), cached formatters, with a unit test for each and one tying the fit gap to `textMargin`
- [x] 3.2 Width measurement in 32 px steps, bar charts only, first value read before paint; unit test that a resize inside one step does not rebuild the option and that other chart types never do

## 4. Reference label (D4) and short canvases (D5)

- [x] 4.1 Top clearance after the compact pass, vertical value axis only; fix stale comments
- [x] 4.2 Value-label rows passed instead of the finished cap; tests: 154 px with a line and two-line labels gets no cap, an 81 px one does, and with no extra the cap equals today's at every height from 1 to 200

## 5. Guards

- [x] 5.1 Unchanged-path test: apply only the D7 differences to the expected option; add a case with an explicit stored legend on a single-series chart; list each changed case in `files-modified.md`
- [x] 5.2 Mutation check for each new rule: revert it, see its test fail, restore; record in `mutations.md`
- [x] 5.3 E2E: 4, 5 and 9 rows, light and dark, 1440x720, plus 390x844: legend, every label, no label box outside the canvas or overlapping, full tooltip name, all 5 labels at three canvas widths, plot height (D6), Goal label inside the canvas, 9+ categories, horizontal bars (a stored x-axis name and date categories are covered by the unit tests only)
- [x] 5.4 Existing chart e2e stay green: hel1306, hel1311, hel1351, hel1277, hel1350, hel1305, hel1398, hel1444, hel1304, hel1573 chart entrance (its chart is a bar chart, so it confirms a bar chart does not replay its entrance), hel572
- [x] 5.5 Before/after screenshots into `.concertino/runs/HEL-1566/evidence/`

## Standing Constraints

- [C1] Follow the driver brief `/home/matt/Development/helio/.concertino/scratch/driver/prompts/p1566.txt`, items C1-C14, in full

## 7. Partial appearance writes store no legend (D8, AC6; added 2026-12-17)

- [x] 7.1 Red first, verbatim output appended to `red-run.txt`: backend route tests where a chart write without `legend` stores no legend, on PATCH, batch update, POST create and POST batch create (create charts carry `seriesColors`/`tooltip`/`axisLabels`), and `legend: null` on PATCH clears it; a patch-set test per inverse builder (apply a set that adds a legend to a legend-less chart, undo/roll back, legend absent); helio-mcp client tests where `place_outputs` and `create_content_panel` with a partial chart send no `legend` (`update_panel_appearance` has no completion: assert it stays that way)
- [x] 7.2 Backend: `ChartAppearance.legend: Option[ChartLegend]`, `Default.legend = None`, patch `legend: null` clears; enumerate every writer and reader of a chart appearance in `backend/src/main/scala` and make each pass an absent legend through; existing rows with a legend decode and round-trip unchanged (test with a stored row)
- [x] 7.3 helio-mcp: drop `legend` from both completion bases; update tool descriptions and their tests
- [x] 7.4 Schemas (`panel-appearance.schema.json` required list, any create-request schema, patch schema description) and `.claude/skills/helio-api-contract/SKILL.md`; seam guard: `shared-test-fixtures/panel-appearance-legend/` with/without legend, a backend route spec pinning the real routes to them, a frontend Ajv contract test against the schema (the drift check does not cover this)
- [x] 7.5 A seam test: a panel created and patched through the real routes without a legend renders with the automatic legend in the frontend (no legend on a single series); a panel with a stored legend keeps it
- [x] 7.7 Inverse builders emit explicit `null` for absent `Option` chart fields (D8); stale comments, `== null` checks, `PanelAppearanceWireGoldenSpec` per D8
- [x] 7.8 Archive plan: the echarts-chart-panel and chart-reference-lines deltas were applied to `openspec/specs/` by the first archive and are removed from this change dir (kept in git history and the main specs); only the panel-appearance-settings delta remains, so `openspec archive` applies it normally; the OpenSpec hygiene hook must pass
- [x] 7.9 Backend tests in shards (`nice -n 19 sbt -J-Xmx3g`), helio-mcp tests, affected jest and e2e (`e2e/hel1566-chart-labels-edge.spec.ts` and `e2e/hel1566-chart-defaults.spec.ts`, 14/14 passed, 2 workers, lane DB; run after the legend assertion fix); mutations recorded
