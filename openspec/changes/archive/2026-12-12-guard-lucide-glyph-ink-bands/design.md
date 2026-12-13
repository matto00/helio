## Context

See proposal.md (Why). HEL-2080 (archive `2026-12-11-fit-home-preview-glyphs`, design.md D5) classifies the glyphs the
Home icon preview can draw by per-axis ink: `WIDE_X_GLYPHS = {ScrollText, Sparkles}`, `WIDE_Y_GLYPHS = {Sparkles,
FileText, ClipboardList}` in `frontend/src/features/home/ui/IconThumbnail.tsx`. The drawn set is
`Object.values(TYPE_ICONS) ∪ Object.values(OUTPUT_KIND_GLYPHS)` (13 distinct glyphs today, incl. `SquareDashed`, which HEL-2082 added after HEL-2080's table; the guard derives the
set, never a count). The HEL-2080 jest pin
(`IconThumbnail.test.tsx`, 156 lines) checks every drawn glyph is classified and the sets match a hand list, but its
own comment says it "cannot see lucide moving a glyph's ink". HEL-2080 measured ink with headless Chromium `getBBox`
over each icon's `__iconData` (centreline box grown by 1 unit per side for the 2-unit stroke); the table is in that
archive's `evidence/ink-bands-lucide-1.86.0.txt`. Main now installs lucide-react 1.89.0 (Dependabot #1446).

CI: `.github/workflows/ci.yml` runs on `pull_request`; `npm test` runs in the sharded `frontend-jest` job. Whether that
job ran (and is required) on Dependabot PRs is to be verified from #1446's real check runs, not assumed.

## Goals / Non-Goals

**Goals:** the classification is re-derived from the installed package on every CI run; the check fails, naming glyph,
axis and ink, when a glyph crosses a band or exceeds 1..23; the 1.89.0 classification is measured and corrected if
needed.

**Non-Goals:** threshold/CSS changes, glyph selection, pinning lucide, Dependabot/auto-merge config changes, any
browser-based CI step.

## Decisions

### D1. Measure in jest from the rendered icon, not a pinned version or a browser test

The guard renders each drawn glyph component (`render(<Icon />)` in jsdom) and reads the rendered SVG children's
geometry attributes. This measures whatever lucide-react is installed, through its public component, with no reliance
on internal module paths (`dist/esm/icons/*.mjs`, `__iconData`). Alternatives: (a) pin the version string plus the
recorded table: fails on every bump, even ones that move nothing, and cannot tell a re-measure was actually done;
(b) a Playwright `getBBox` spec: real geometry but an e2e leg for a static check, and e2e is the slow, flaky part of CI.
jsdom has no `getBBox`, hence D2.

### D2. A small exact SVG bounding-box helper (test-only)

A pure function computes the exact geometric box of each element type lucide emits: `path` (M/L/H/V/C/S/Q/T/A/Z,
absolute and relative; cubic and quadratic extrema from the derivative roots; elliptical arcs via the SVG endpoint-to-
centre conversion, F.6.5, including radius scale-up, with the angle extrema inside the swept range), `circle`,
`ellipse`, `rect` (rx/ry do not change the box), `line`, `polyline`, `polygon`. It fails closed: an unknown element,
an unknown path command, a `transform` attribute or an unparseable number throws, naming it, so a lucide shape change
the helper cannot measure fails CI instead of passing silently. Ink = geometric box grown by half the rendered
`stroke-width` (lucide default 2, read from the rendered `<svg>`), the same method as HEL-2080. Lives under
`frontend/src/test/` (the existing jest-helper directory); no app code imports it, so it never reaches the bundle.
No new dependency (a bbox library would be a Planning escalation; the math is ~150 lines and unit-tested).

### D3. Bands and tolerance

Per axis, with min/max the ink extent in lucide's 24-unit grid and ε = 0.05: `narrow` iff min ≥ 2 − ε and
max ≤ 22 + ε; `wide` iff not narrow and min ≥ 1 − ε and max ≤ 23 + ε; otherwise `unsupported` (would spill even under
the 11 px rule) and the check fails. The derived wide-x set and wide-y set must equal `WIDE_X_GLYPHS` and
`WIDE_Y_GLYPHS` exactly; the failure message lists every mismatching glyph with axis, measured min..max and both the
derived and applied class. ε absorbs float noise only (arc maths), far below the 1-unit band step.

### D4. Validate the helper against real browser geometry, once, as evidence

Before trusting the jest numbers, the executor measures every drawn glyph of the installed 1.89.0 with headless
Chromium `getBBox` (HEL-2080's method) and records both tables side by side; every axis must agree within 0.05 units.
This is also the "measure 1.89.0 against HEL-2080's bands" step. Evidence file:
`openspec/changes/guard-lucide-glyph-ink-bands/evidence/ink-bands-lucide-1.89.0.txt` (plus a copy in
`.concertino/runs/HEL-2098/evidence/`). If 1.89.0 moved any glyph across a band, the sets in `IconThumbnail.tsx` and
the HEL-2080 pin are corrected in this PR and the 390 px Home preview is captured in light and dark (HEL-2080's
seeded scenario) to show the result.

### D5. Red first, and mutation proof that it fails on a band crossing

Red: the band-check test is written and committed first against a deliberately wrong expectation or, if 1.89.0 moved
a glyph, against the real sets. Mutations (each run recorded red as .txt, then reverted): (1) remove a glyph from
`WIDE_X_GLYPHS`; (2) move a real glyph's ink across a band: the guard's glyph source is injectable so a unit test feeds
a synthetic icon whose path reaches x = 1 (narrow -> wide) and one whose ink shrinks inside 2..22 (wide -> narrow), plus
one reaching x = 0.5 (unsupported); (3) an evidenced manual mutation editing the installed lucide `scroll-text` shape
in `node_modules` (restored by `npm ci` afterwards) so the real guard goes red on a real package change. Helper unit
tests cover each element type and path command against hand-computed boxes, including an arc whose extreme lies
between its endpoints.

### D6. CI coverage on Dependabot PRs is proven, not assumed

The executor records, from `gh`, that #1446 (the 1.86.0 -> 1.89.0 bump) ran the `frontend-jest` job, that the new test
file is matched by jest's `testMatch` and lands in a shard (`scripts/run-jest-suites.cjs` partition), and whether
`dependabot-auto-merge.yml` waits on the required `ci-complete` check (so a red guard blocks an auto-merge).

### D7. Files

New: `frontend/src/test/svgInkBox.ts` (+ `svgInkBox.test.ts`), `frontend/src/features/home/ui/
IconThumbnail.inkBands.test.tsx`. Edited: `IconThumbnail.tsx` (comment points to the guard instead of a manual
re-measure). Every new or touched file stays under ~400 lines (split the helper's tests if needed).

## Risks / Trade-offs

- [jsdom attribute reading differs from what the browser draws] -> D4 cross-check against Chromium on 1.89.0.
- [lucide emits a new element type or a transform] -> fail closed with a named error; the fix is to extend the helper.
- [A glyph moves within its band] -> not flagged by design (no behaviour change); only band crossings matter.
- [Round line caps / joins add ink beyond box + stroke/2 at corners] -> same approximation as HEL-2080's accepted
  method; caps at endpoints are exactly +stroke/2, joins of lucide's round-join strokes too.

## Planner Notes

- Self-approved: jest re-measure over version pin (D1); a hand-written test-only bbox helper rather than a new
  dependency (D2); fail-closed on unmeasurable shapes (D2); ε = 0.05 (D3).
- The bands file path in the ticket (`.concertino/runs/HEL-2080/evidence/`) is stale; the file is in the archive.
