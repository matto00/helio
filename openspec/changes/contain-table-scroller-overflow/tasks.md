## Standing Constraints

- [C1] The guard's discovery output is the authoritative table-scroller inventory: every table scroller it finds is measured, audited, contained (or justified) and classified; a hand list is only a starting point.

## 1. Measurement and probe (before any CSS edit)

- [x] 1.1 `cd frontend && nice -n 19 npm ci`; create lane DB helio_hel1026; start servers with DATABASE_URL exported in the same command; verify /health
- [x] 1.2 Seed wide content (80+ char names, enough rows) for pipelines, sources, connectors; verify rows render on each list
- [x] 1.3 Measure `main.app-content` scrollWidth/clientWidth/scrollLeft at 375/390/430 px, light+dark, rule present and live-removed; commit raw `measurements.txt`
- [x] 1.4 Probe the mechanism (absolute descendants vs table intrinsic width) with the rule removed, starting with `.usage-card__table-scroll` (`.sr-only` caption); commit raw probe output
- [x] 1.5 Measure all eight uncontained table scrollers (design.md Context; plus `.markdown-panel` if classified a table scroller) against their host surface; commit raw output (source detail panel = hel2010 surface: a failure there is a finding)

### Frontend

## 2. Containment

- [x] 2.1 Audit absolute/sticky descendants of every uncontained table scroller (incl. `.panel-content--table` sticky cells and HEL-2029 backdrop-filter path); record findings
- [x] 2.2 Add `position: relative` to each uncontained table scroller (or the D2 alternative with reason); verify by re-measuring per 1.5
- [x] 2.3 Replace the ConnectorsPage.css HEL-1022 paragraph with a <=2-line probe-confirmed note; verify the "tracked separately" text is gone
- [x] 2.4 Screenshot each touched surface before/after in light and dark (StrictMode on), incl. a table panel on a dashboard background; verify no element moved and the usage card's sticky header still pins

### Tests

## 3. Guard

- [x] 3.1 Write `frontend/src/shared/ui/tableScrollerContainment.css.test.ts` (discovery of overflow/-x/-y/-inline/-block incl. two-value shorthand, parser self-tests, TABLE/NON_TABLE classification with content-naming reasons, mixed-content rule); commit its red run (before 2.2) as .txt, naming every uncontained table scroller
- [x] 3.2 Mutation: remove containment from pipelines, sources, connectors scrollers one at a time and add a fake unclassified `overflow-y: auto` scroller; commit each red output; restore
- [x] 3.3 Mutation: remove `position: relative` from `.pipeline-list-table__scroll`, run `e2e/hel2078-folder-header-pinned.spec.ts` (2 workers, lane DB); commit red, restore, commit green (green under mutation = finding per D3)
- [x] 3.4 Run full lint, typecheck, format:check and the full frontend jest suite (3 workers); verify green
