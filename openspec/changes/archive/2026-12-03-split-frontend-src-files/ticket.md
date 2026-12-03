# HEL-1947: Wave 3 of the parent file-length cleanup epic: split frontend files over ~400 lines

## Description

Wave 3 of the parent file-length cleanup epic. Split every tracked file under `frontend/src/` that is over the
CONTRIBUTING.md ~400-line limit, with no behaviour change.

## Acceptance criteria

- Re-measure at start (95 files at 7b07fac3d). Record the before and after line counts in the PR.
- Split each file into cohesive units such as components, hooks, selectors and utilities, with no behaviour or visual
  change. Public exports stay importable from their current paths, or every importer is updated in the same PR.
- Typecheck, lint (zero warnings), Prettier and the full frontend jest suite stay green, with the same number of tests
  or more. Test titles are kept. A visual spot-check in both themes covers the most-changed screens.
- Fold in HEL-1885 (buildChartOption), HEL-787 (MobileNavSheet), HEL-795 (PanelList), and the file splits named in
  HEL-1663, HEL-1673 and HEL-1695. Close each as a duplicate of the parent epic, or trim it to its remaining non-split
  scope.

## This run's deliverable: HEL-1965 (sub-wave 3a)

Owner ruling 2026-12-02 (recorded escalation answer): five sub-waves, one PR each, each a child ticket of HEL-1947
(3a HEL-1965, 3b HEL-1966, 3c HEL-1967, 3d HEL-1968, 3e HEL-1969). This run delivers HEL-1965: split every tracked
file under `frontend/src/features/panels/` over the ~400-line limit (26 files, 16,389 lines at 64a64faed), with no
behaviour or visual change. HEL-1947's acceptance criteria and the driver brief's evidence list apply. Also lands
here: HEL-1885 (`buildChartOption.ts`), `PanelList.tsx` (HEL-795, HEL-1695's split part, HEL-1673's PanelList half),
and the outputsService comment fix below. Driver ruling: JSON fixtures and generated jest snapshots are data, not
source (`chartUnchangedPath.main.snapshot.json` here) and are not split.

## Agent notes

- Owner ruling 2026-12-02: area waves, one PR each. Structure only.
- This is the largest wave. If one PR is too big to review or gate in one run, escalate with a proposed split by
  feature folder rather than shipping a partial PR.
- Owner ruling (ticket comment): two frontend comment pointers still name `helio-mcp/src/context.ts` for
  `buildWorkspaceContext` / `fetchAllOutputs`, which moved to `helio-mcp/src/contextBuild.ts`
  (`frontend/src/features/dashboards/services/outputsService.ts:18`, `outputsService.test.ts:2`). Update them in
  whichever sub-wave touches those files, or the first one.
- Never write the parent epic's id in a PR title, PR body, branch name, commit message or Linear comment (a wave-1 PR
  title closed the epic on merge). Closing keyword: `Closes HEL-1947` only, on the PR that finishes the wave.
