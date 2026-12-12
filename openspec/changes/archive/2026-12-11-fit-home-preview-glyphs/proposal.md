## Why

On a phone the Home shelf cards are narrow, so a two-row story block in the icon preview renders only a few pixels tall,
but its glyph is always drawn at the fixed 16 px icon size. The glyph spills over the block's edges and the gaps between
blocks (HEL-2080, found in HEL-2048; the block eligibility rule is HEL-2030's, in grid units, not pixels).

## What Changes

- A preview glyph is drawn only when its block's rendered fill leaves room for the glyph's own ink: at least 9.5 px on
  both axes for every glyph, plus at least 11 px only on the axis where that glyph's ink spans 1..23 of lucide's 24-unit
  grid (width for ScrollText and Sparkles, height for Sparkles, FileText and ClipboardList); otherwise that block shows no
  glyph (hide-when-too-small, design.md D1, D2 and D5).
- The glyph size itself does not change (16 px wherever drawn). The 1280 px preview, and anything wider, renders exactly
  as before. Below that, a glyph hides where its ink overruns its block today or sits within a small stated margin of
  it: narrow glyphs, and ScrollText on a 2-row block, at about 1101-1120 px (1135 with a scrollbar); the wide-y glyphs
  (Sparkles, FileText, ClipboardList) on 2-row blocks up to about 1215 px (1230) (design.md D2 and D5).
- A Playwright guard measures every drawn glyph's ink against its block at 390 px and 1280 px in both themes.

## Capabilities

### New Capabilities

### Modified Capabilities
- `home-page`: adds a requirement that every preview glyph stays inside its block at every width.

## Impact

- `frontend/src/features/home/ui/HomePage.glance.css`, `IconThumbnail.tsx` (per-axis sizing modifier classes only),
  `HomePage.css.test.ts`, a jest test pinning the per-axis wide-ink glyph sets. New Playwright spec under `e2e/`.
- No backend, schema or API change.

## Non-goals

- Changing which blocks are eligible in grid units (`iconBlocks.ts` thresholds) or the icon cap.
- Which glyph a panel gets, including removed or unknown-kind panels (HEL-2082).
- Any change to the plain `LayoutThumbnail` fallback.
