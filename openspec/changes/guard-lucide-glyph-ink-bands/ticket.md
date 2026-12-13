# HEL-2098: Re-measure Home preview glyph ink when lucide-react is upgraded

## Description

Found while delivering HEL-2080.

HEL-2080 hides a Home preview glyph when its block is too small. Most glyphs hide under a 9.5 px fill. Glyphs whose ink
is wide on one axis also hide under 11 px on that axis. Which glyphs count as wide was measured from lucide-react
1.86.0 shapes:

* wide horizontally: ScrollText, Sparkles;
* wide vertically: Sparkles, FileText, ClipboardList.

Jest catches a new glyph that nobody classified. It does not catch a lucide upgrade that changes the shape of an
existing glyph, which could make a glyph spill again or hide it when it does not need to.

## Acceptance Criteria

* A lucide-react upgrade cannot pass CI without re-checking the wide-glyph sets. For example, a test re-measures each
  glyph's ink from the installed package and compares it with the recorded bands, or a test pins the lucide version
  together with the recorded measurements.
* The check fails when a glyph's ink moves across a band, and a mutation shows that.

## Driver brief (claims to verify, not facts)

* Dependabot already bumped lucide-react 1.86.0 -> 1.89.0 on main (e2d6bd2e1, #1446), so the HEL-2080 sets are now
  unverified against the installed package. First measure the installed 1.89.0 glyphs against HEL-2080's bands. If any
  glyph crossed a band, fix the classification in this PR and show the 390 px Home preview in both themes.
* The guard must run in CI on a Dependabot PR: check where Dependabot PRs' CI runs and that this test is in it.
* Measure only from the worktree's fresh `npm ci` (the main checkout's node_modules held a stale lucide 1.75.0).

## Agent Notes

Measurements: `openspec/changes/archive/2026-12-11-fit-home-preview-glyphs/evidence/ink-bands-lucide-1.86.0.txt` (the
ticket cites `.concertino/runs/HEL-2080/evidence/`; the file is in the archive). Archive design.md D5.
