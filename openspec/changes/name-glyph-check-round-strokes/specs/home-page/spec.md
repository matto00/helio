## MODIFIED Requirements

### Requirement: Preview glyph ink classes are re-checked against the installed icon package

The per-axis ink class of every glyph the Home shelf card's icon preview can draw (narrow: ink within 2..22 of
lucide's 24-unit grid; wide: ink within 1..23 but reaching past 2..22) SHALL be re-derived, on every CI run, from the
icon shapes of the lucide-react version actually installed, with the ink taken as each glyph's geometry plus half its
stroke width. The CI run SHALL fail when a glyph's derived class on either axis differs from the class the preview
applies to it, and SHALL fail when a glyph's ink reaches outside 1..23 on either axis. This check SHALL run in the CI
job that runs for dependency-update pull requests, so an icon package upgrade that moves a glyph's ink across a band
cannot pass CI unchanged. Because geometry plus half the stroke width is the ink only for round line caps and round
line joins, the check SHALL fail when any drawn shape's effective line cap or line join is not round (a shape's own
attribute overriding the one on its `<svg>`; absent on both counts as the SVG initial value, which is not round).
Every refusal the check raises while measuring a glyph (an unexpected grid, a shape with its own stroke width, a
non-round cap or join, or a shape it cannot measure) SHALL name that glyph.

#### Scenario: An upgrade leaves every glyph in its band
- **WHEN** CI runs with an installed lucide-react whose drawn glyphs keep their recorded per-axis bands
- **THEN** the ink check passes

#### Scenario: An upgrade moves a glyph's ink across a band
- **WHEN** a drawn glyph's ink on one axis moves from within 2..22 to reaching 1 or 23, or from reaching 1..23 back
  within 2..22, and its class in the preview is unchanged
- **THEN** the ink check fails and names the glyph, the axis, its measured ink and the class it expected

#### Scenario: An upgrade makes a glyph's ink wider than any band
- **WHEN** a drawn glyph's ink reaches outside 1..23 on either axis
- **THEN** the ink check fails and names the glyph and axis

#### Scenario: A glyph is refused before it is measured
- **WHEN** a drawn glyph is not on lucide's 24-unit grid, or one of its shapes sets its own stroke width
- **THEN** the ink check fails with a message that names the glyph

#### Scenario: A glyph's line caps or joins are not round
- **WHEN** a drawn glyph's line cap or line join is not round, whether set on its `<svg>`, overridden on a shape, or
  absent everywhere
- **THEN** the ink check fails and names the glyph and the attribute
