## ADDED Requirements

### Requirement: Preview glyphs stay inside their blocks

A glyph in a Home shelf card's icon preview SHALL be drawn only when its block's rendered fill is large enough for that
glyph's ink in each axis: at least 9.5 px in an axis where the glyph's ink spans 2..22 of lucide's 24-unit grid, and at
least 11 px in an axis where it spans 1..23; otherwise that block SHALL show no glyph. A drawn glyph's visible ink,
stroke included, SHALL lie inside its block. A drawn glyph SHALL keep its standard 16 px size at every viewport width;
it SHALL NOT be scaled down.

#### Scenario: Thin story blocks on a phone
- **WHEN** Home is shown at 390 px wide, in light or dark theme, for a dashboard whose 14-row preview has an eligible
  2-row block with a markdown Output glyph, an eligible 3-row block with a metric Output glyph, an eligible 3-row block
  with a markdown Output glyph and an eligible 3-row block with an insight Output glyph
- **THEN** the 2-row block and the 3-row insight block show no glyph, the 3-row metric and markdown blocks show their
  glyphs, and every glyph that is drawn is 16 px with its ink inside its block

#### Scenario: Desktop previews unchanged at 1280 px
- **WHEN** Home is shown at 1280 px wide, in light or dark theme, for the same dashboard
- **THEN** every block that carried a glyph before this change still carries it, each glyph is 16 px with its ink
  inside its block, and the preview renders as it did before this change
