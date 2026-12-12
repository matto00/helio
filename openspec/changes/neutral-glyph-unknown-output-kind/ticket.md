# HEL-2082: Neutral Home preview glyph for removed or unknown-kind Output panels

## Description

Found while delivering HEL-2048.

The Home preview falls back to the chart glyph when an Output panel's kind is unknown. That includes removed panels, which carry no `outputKind`. As a result, a removed panel looks like a chart.

## Acceptance Criteria

- Removed Output panels and panels with an unknown kind show a neutral glyph, distinct from all seven kind glyphs and legible in both themes.
- Live Output panels keep their kind glyph.
- A test covers the removed case and the unknown-kind case.

## Driver notes (claims to verify, not facts)

- Owner ruling 2026-12-11: part of the polish batch; follows up HEL-2048.
- HEL-2080 (dda48edb4) made `.home-iblock__fill` a size container and hides glyphs in small blocks, using per-axis "wide ink" sets (`WIDE_X_GLYPHS`/`WIDE_Y_GLYPHS` in `IconThumbnail.tsx`) measured on lucide-react 1.86.0 (design.md D5 in `openspec/changes/archive/2026-12-11-fit-home-preview-glyphs/`). The new neutral glyph must be classified in those sets from its measured ink (the jest unclassified-glyph check fails otherwise). Measure on the lucide version the worktree installs after `npm ci`, not the main checkout's stale node_modules.
- Check the result in the running app at 390 and 1280 px, both themes, capturing removed, unknown-kind and live Output panels.
- Merge main before the final gate. Any file this PR creates or grows past ~400 lines is split in this PR.
