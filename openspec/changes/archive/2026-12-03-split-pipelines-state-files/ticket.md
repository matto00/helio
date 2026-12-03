# HEL-1966: Wave 3b: split features/pipelines state, hooks, types, services and top-level ui files over 400 lines

## Description

Sub-wave 3b of the frontend file-length cleanup wave (the parent epic; never write its id in a PR title, PR body,
branch name, commit message or Linear comment). Owner ruling 2026-12-02: five sub-waves, one PR each.

Split every tracked file over the ~400-line limit in `frontend/src/features/pipelines/` state, hooks, types, services
and the top-level `ui/` files (20 files, 16,819 lines at 64a64faed; re-measured at a6aaa3a54: 20 files, 16,818
lines), with no behaviour or visual change. The parent wave's acceptance criteria and evidence list apply.

Excluded (driver ruling): JSON fixtures such as `state/__fixtures__/nodeCapabilitiesParity.json`.

## Acceptance criteria (the parent wave's, as they apply to 3b)

- Re-measure at start. Record the before and after line counts in the PR.
- Split each file into cohesive units such as components, hooks, selectors and utilities, with no behaviour or visual
  change. Public exports stay importable from their current paths, or every importer is updated in the same PR.
- Typecheck, lint (zero warnings), Prettier and the full frontend jest suite stay green, with the same number of tests
  or more. Test titles are kept. A visual spot-check in both themes covers the most-changed screens (the pipeline
  editor and detail pages).
- Every tracked file in scope (state/, hooks/, types/, services/, and the files directly in ui/) ends at or under ~400
  lines, except the excluded JSON fixture; every new file is at or under 400 lines.

## Agent notes

- The exact file list is the 3b group: `frontend/src/features/pipelines/{state,hooks,types,services}/**` plus files
  directly in `ui/` (not ui/ subfolders, which are sub-wave 3c, HEL-1967). Re-measured inventory in design.md.
- Reuse sub-wave 3a's confirmed method (HEL-1965, archived at
  `openspec/changes/archive/2026-12-03-split-frontend-src-files/`) and its proof scripts in the main checkout's
  `.concertino/runs/HEL-1947/evidence/scratch/`.
- PR title: "HEL-1966 Split features/pipelines state and services files over 400 lines (wave 3b)". The PR body says
  "Closes HEL-1966" and "Part of" the parent epic by id only in that one phrase as the driver specified; nothing else.
