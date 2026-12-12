## 1. Red evidence (running app)

- [x] 1.1 Seed the design.md D4 dashboard (>= 14 grid rows; 2-row block with a markdown Output, 3-row metric Output,
  3-row markdown Output, a large block); at 390 px light and dark record each drawn glyph's stroke-inclusive ink box vs
  its block and fill (which spill, by how many px) and confirm design.md's geometry; commit as .txt evidence
- [x] 1.2 Capture 1280 px light and dark screenshots of the same preview (the "before") and record each fill's size

## 2. Tests

- [x] 2.1 Add a Playwright spec per design.md D4 (stroke-inclusive ink inside `.home-iblock`, 16 px SVG, 390 and 1280
  px, light and dark; per-block visibility at 390; every glyph kept at 1280); run on the unchanged code and commit the
  failing run as .txt
- [x] 2.2 Add a jest test pinning the wide-ink glyph set against every glyph in `TYPE_ICONS`/`OUTPUT_KIND_GLYPHS`
  (derived from lucide `__iconData` where importable) and a CSS-text assertion in `HomePage.css.test.ts` pinning both
  thresholds (9.5 px, 11 px); run them red where applicable, then green after 3.x

## 3. Frontend

- [x] 3.1 Tag wide-ink glyphs with `home-thumb__icon--wide` in `IconThumbnail.tsx` (sizing metadata only)
- [x] 3.2 Make `.home-iblock__fill` a named size container (`home-iblock`) with the two `@container` rules of D3 and a
  comment naming `ICON_SIZE.md`, the ink bands and `--thumb-inset`; verify the Playwright spec and jest tests pass
- [x] 3.3 Capture 1280 px light and dark screenshots after the fix and compare with 1.2 (identical)
- [x] 3.4 Run lint, typecheck, format check, the home jest tests and the existing home e2e specs; all green

## 4. Per-axis refinement (design.md D5)

- [x] 4.1 Re-derive every used glyph's x and y ink band from lucide 1.86.0 `__iconData` and record it as .txt evidence
- [x] 4.2 Replace `--wide` with `--wide-x`/`--wide-y` tagging and the three D5 `@container` rules; update the jest pins
- [x] 4.3 Extend the Playwright seed with a 3-row insight Output block; assert D5's 390 outcomes and 1280 unchanged,
  show the updated spec failing on the old CSS (main) as .txt, then passing; re-run 1280 before/after comparison
- [x] 4.4 Re-run lint, typecheck, format check, home jest tests and the home e2e specs; all green
