## Standing Constraints

## 1. Measure (Frontend)

- [x] 1.1 `cd frontend && nice -n 19 npm ci` in the worktree; record `node_modules/lucide-react/package.json` version (must be 1.89.0)
- [x] 1.2 Measure every drawn glyph of 1.89.0 with headless Chromium getBBox (HEL-2080 method); write evidence/ink-bands-lucide-1.89.0.txt comparing with the 1.86.0 table
- [x] 1.3 If any glyph crossed a band: correct WIDE_X_GLYPHS/WIDE_Y_GLYPHS and the HEL-2080 pin; capture 390 px Home in light and dark (else record "no crossing")
- [x] 1.4 Record from gh that #1446 ran frontend-jest on the Dependabot PR, that new tests match testMatch/shards, and how auto-merge waits on ci-complete

## 2. Guard (Frontend)

- [x] 2.1 Write red tests first (svgInkBox unit tests + IconThumbnail.inkBands.test.tsx); commit the red run as .txt evidence
- [x] 2.2 Implement frontend/src/test/svgInkBox.ts (path incl. arcs/curves, circle, ellipse, rect, line, polyline, polygon; fail closed); unit tests green
- [x] 2.3 Implement the band check over the drawn glyph set with an injectable glyph source and named failure messages; guard green on 1.89.0
- [x] 2.4 Cross-check jest ink against the 1.2 Chromium table (agree within 0.05 per axis); add to the evidence file
- [x] 2.5 Update the IconThumbnail.tsx comment to point at the guard; every new/touched file under ~400 lines

## 3. Tests

- [x] 3.1 Mutations recorded red as .txt: set edit, synthetic narrow->wide, wide->narrow and unsupported icons, real node_modules scroll-text edit (restored by npm ci)
- [x] 3.2 Full frontend gates: lint, typecheck, format:check, full jest suite (3 workers) green
