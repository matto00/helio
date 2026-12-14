# HEL-2128: Wait for the live grid after the first panel create in four e2e specs

## Description

HEL-2068 found that creating the first panel on an empty dashboard re-mounts the loading skeleton with one stub at the
panel's position. A bare `.react-grid-item` count can then pass on the stub alone, before the real panel exists.

These four specs make that bare count right after the first Add panel on an empty dashboard:

* `e2e/hel1575-reload-after-edit.spec.ts:45`
* `e2e/hel968-multi-root-editor-flow.spec.ts:165`
* `e2e/hel910-pipeline-to-dashboard-flow.spec.ts:260`
* `e2e/hel1392-remount-staleness.spec.ts:59`

None of them reads a box at that point, so today the weak count only proves less than it seems. It does not cause a
false failure.

## Acceptance criteria

- [ ] For each site, confirm the pattern first: hold the panels GET that follows `POST /api/panels` (HEL-2068's probe)
  and show that the bare count resolves inside `.crossfade__skeleton`. Keep that red output as evidence.
- [ ] Replace each confirmed bare count with `waitForPanelGrid(page, n)` from `e2e/support/panelGridReady.ts`. Leave
  unchanged, with a reason, any site the probe does not confirm.
- [ ] Each changed spec passes `--repeat-each=10` with 2 workers.

## Agent notes

origin_kind: followup, origin_ticket: HEL-2068. The probe is in HEL-2068's archived change:
`openspec/changes/archive/2026-12-13-e2e-crossfade-race-sweep/` (`decisions.md`, `sweep.md`, `probe-red.txt`,
`probe-green.txt`). Line numbers are as of f1d7f7a7a; re-derived on 4abc5f5d4: unchanged.
