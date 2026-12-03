## Why

At main 64a64faed, 107 tracked source files under `frontend/src/` are over CONTRIBUTING.md's ~400-line limit
(71,187 lines). That is too much for one reviewable PR, so the owner ruled five sub-waves, one PR each, each its own
child ticket. This change is sub-wave 3a (HEL-1965): the 26 over-limit files under `frontend/src/features/panels/`
(16,389 lines). It also lands the panel-file splits already filed as HEL-1885, HEL-795, HEL-1695 and HEL-1673.

## What Changes

- Split the 6 over-limit source modules (`ui/PanelList.tsx` 589, `state/panelsSlice.ts` 580, `hooks/usePanelData.ts`
  527, `types/panel.ts` 520, `state/panelThunks.ts` 479, `ui/buildChartOption.ts` 427) into cohesive sibling modules
  (components, hooks, reducer-case groups, thunk groups, type groups, the chart compact-mode pass). Each original path
  keeps its full export list (re-exports where code moved), so no importer has to change.
- Split the 2 over-limit stylesheets (`ui/PanelContent.css` 534, `ui/grid/PanelGrid.css` 403) into ordered parts with
  the cascade order unchanged and every importer unchanged.
- Split the 18 over-limit jest test files into `<stem>.<topic>.test.ts(x)` parts, every test title, describe chain,
  hook, mock and body moved verbatim; the original file name stays as one of the parts.
- Repoint working name-pinned references (tests and guards that read a moved file's text by path) so they read every
  file the text now lives in; never blind a guard.
- Owner-ruled comment fix: `features/dashboards/services/outputsService.ts:18` and `outputsService.test.ts:2` name
  `helio-mcp/src/context.ts` for `fetchAllOutputs`; it now lives in `helio-mcp/src/contextBuild.ts`.
- Every tracked file under `frontend/src/features/panels/` other than the JSON data fixture
  `ui/chartUnchangedPath.main.snapshot.json` ends at or under 400 lines.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Structure-only refactor: no requirement changes, so `.openspec.yaml` sets `skip_specs: true`.

## Impact

- Code: `frontend/src/features/panels/**`, the tests and guards that read a moved file by path (named in design D5),
  and two comment lines in `features/dashboards/services/`. No backend, schema, migration, CI or release change.
- Test inventory: identical multiset of jest test titles before and after, same count or more.
- Runtime: identical public exports at every original module path; identical built CSS.

## Non-goals

- No behaviour or visual change, no bug fix, no flake fix (a bug found is raised as follow-up triage).
- The other four sub-waves (HEL-1966 to HEL-1969) and every file outside `features/panels/` that is over the limit.
- Not splitting the JSON data fixture (driver ruling, as in wave 2).
- Not closing or trimming any folded Linear ticket (listed for the driver).
