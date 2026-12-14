## Why

HEL-2068 showed that the first panel create on an empty dashboard re-mounts the panel-grid loading skeleton with one
stub at the new panel's position. Four specs then assert a bare `.react-grid-item` count, which the stub alone can
satisfy, so the assertion proves less than it reads (no false failure today, a silent weak check).

## What Changes

- Probe each of the four sites (HEL-2068's hold: gate the panels GET after `POST /api/panels`, keep the skeleton
  mounted) and record whether the bare count resolves inside `.crossfade__skeleton`; keep the red output as evidence.
- For each confirmed site, replace the bare count with `waitForPanelGrid(page, n)` from `e2e/support/panelGridReady.ts`.
- Leave any unconfirmed site unchanged, with the probe evidence and reason in `decisions.md`.
- Run each changed spec with `--repeat-each=10 --workers=2`.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Test-only change (e2e waits); no product behaviour changes, so `skip_specs: true`.

## Impact

- `e2e/hel1575-reload-after-edit.spec.ts`, `e2e/hel968-multi-root-editor-flow.spec.ts`,
  `e2e/hel910-pipeline-to-dashboard-flow.spec.ts`, `e2e/hel1392-remount-staleness.spec.ts` (only where confirmed).
- No frontend, backend, schema or migration change.

## Non-goals

- No change to `waitForPanelGrid`, `LIVE_GRID_ITEMS` or the skeleton/crossfade product code.
- No sweep beyond these four sites (HEL-2068's `sweep.md` already classified the rest).
- No change to bare counts that already follow `waitForPanelGrid` (e.g. hel1575's post-reload count).
