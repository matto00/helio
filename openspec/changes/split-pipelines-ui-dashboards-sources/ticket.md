# HEL-1967: Wave 3c: split pipelines ui subfolders, dashboards and sources files over 400 lines

## Description

Sub-wave 3c of the frontend file-length cleanup wave (the parent epic; never write its id in a PR title, PR body
except the one "Part of" line the driver specified, branch name, commit message or Linear comment). Owner ruling
2026-12-02: five sub-waves, one PR each.

Split every tracked file over the ~400-line limit in the `frontend/src/features/pipelines/ui/` subfolders,
`features/dashboards/` and `features/sources/` (29 files, 16,301 lines at 64a64faed; re-measured at 0af9138a6: the
same 29 files, 16,300 lines), with no behaviour or visual change. The parent wave's acceptance criteria and evidence
list apply.

Also lands here: `dashboardsSlice.ts` (608 lines), the dashboardsSlice split half of a tidy ticket (HEL-1673 item 2;
its other items are NOT in scope, and the PR must not write its id or a closing keyword for it).

Excluded (driver ruling): generated jest snapshots (`outputEditor/__snapshots__/OutputEditorSheet.openingState.test.tsx.snap`,
557) and JSON fixtures.

## Acceptance criteria (the parent wave's, as they apply to 3c)

- Re-measure at start. Record the before and after line counts in the PR.
- Split each file into cohesive units such as components, hooks, selectors and utilities, with no behaviour or visual
  change. Public exports stay importable from their current paths, or every importer is updated in the same PR.
- Typecheck, lint (zero warnings), Prettier and the full frontend jest suite stay green, with the same number of tests
  or more. Test titles are kept. A visual spot-check in both themes covers the touched screens (dashboards, sources,
  pipeline editor).
- Every tracked file in scope ends at or under ~400 lines, except the excluded snapshot; every new file is at or under
  400 lines.

## Agent notes

- Scope is the 3c group of the parent inventory (`the parent wave's inventory run directory in the main checkout): the pipelines `ui/`
  subfolders (not the files directly in `ui/`, which were 3b), `features/dashboards/**`, `features/sources/**`. Out of
  scope: `shared/`, `app/`, `theme/` (3d), the smaller feature folders and landing CSS (3e).
- Reuse 3a's and 3b's confirmed method and tooling: archives `openspec/changes/archive/2026-12-03-split-frontend-src-files/`
  and `openspec/changes/archive/2026-12-03-split-pipelines-state-files/`, proof scripts in the main checkout's
  the parent wave's run `evidence/scratch/` directory and `.concertino/runs/HEL-1966/evidence/`, helper
  `frontend/src/test/readCssWithImports.ts`.
- The outputsService comment-pointer item from the parent's agent notes is already done at base (both files name
  `helio-mcp/src/contextBuild.ts`).
- PR title: "HEL-1967 Split pipelines ui, dashboards and sources files over 400 lines (wave 3c)". PR body: "Closes
  HEL-1967" and the one "Part of <parent>" line the driver specified, nothing else naming the parent. No committed
  file in this change writes the parent's id.
