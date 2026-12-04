# HEL-1968: Wave 3d: split shared, app and theme files over 400 lines

## Description

Sub-wave 3d of the frontend file-length cleanup (the parent epic; its id is never written in any committed file, PR,
branch, commit or Linear comment). Owner ruling 2026-12-02: five sub-waves, one PR each.

Split every tracked file over the ~400-line limit in `frontend/src/shared/`, `app/` and `theme/` (20 files, 14,113
lines at 64a64faed; re-measured identical at 8774fe15e), with no behaviour or visual change. The parent epic's
acceptance criteria and evidence list apply.

Also lands here: HEL-787 (`MobileNavSheet.tsx`, now in `shared/chrome/`, 465 lines), plus `DataGrid` and
`App.test.tsx`.

## Acceptance criteria

- Every one of the 20 in-scope files ends at or under ~400 lines (`wc -l` after Prettier), and every new file is at or
  under 400 lines. Generated jest snapshots and JSON fixtures are excluded (none exist over 400 in scope).
- Structure only: no behaviour or visual change. A bug found while splitting becomes a follow-up triage escalation,
  never an inline fix.
- Evidence: identical jest test-title multiset (same or more tests); every original module path keeps its export
  surface; typecheck, lint (zero warnings), Prettier and full jest green; visual spot-check in both themes against the
  running app; e2e specs covering the touched code pass; StrictMode proof for every split component; byte-identical
  production CSS for every split stylesheet.
- HEL-787 folded in: `MobileNavSheet.tsx` split (structure only), its gesture / focus-trap / session-flag interlock
  ordering and shared state preserved and proven (existing tests, mobile nav e2e, a StrictMode render).
- Folded in (owner 2026-12-03): four stale line citations repointed at the rule each means, after this PR's own splits
  land: `DESIGN.md:1988` and `:1990`, `e2e/hel1003-actions-menu-keyboard-reach.spec.ts:141`,
  `docs/contrast-audit.md:212`. Doc/comment only.
- Before/after line counts recorded in the PR.

## Agent notes

- The exact file list is the 3d group of the parent epic's inventory (main checkout
  `.concertino/runs/<parent>/evidence/`). Re-measured at 8774fe15e: the same 20 files, 14,113 lines.
  `landing/landing.css` (615) is not in shared/app/theme and belongs to 3e.
- PR title: "HEL-1968 Split shared, app and theme files over 400 lines (wave 3d)". The PR body says "Closes HEL-1968"
  and the single "Part of" line the driver specified, nothing else naming the parent.
