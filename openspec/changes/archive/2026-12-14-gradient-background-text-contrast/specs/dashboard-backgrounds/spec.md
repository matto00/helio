## ADDED Requirements

### Requirement: Text outside panels on a custom background

The text that sits directly on a dashboard's background outside its panels (the empty state, the phone refresh line,
the phone dashboard chip row, and the cross-filter indicator with its Clear button) SHALL paint over an opaque theme
background plate, with no canvas layer between the plate and the text, on a dashboard with a window colour, gradient,
texture or image background, so its text meets 4.5:1 regardless of the background beneath. The cross-filter indicator
SHALL keep its accent wash, laid over the plate. A dashboard with only a grid colour SHALL give the same plate to the
text surfaces inside its panel list (these surfaces and the panel-list error banner). On the default background (no
window colour, no grid colour, no canvas) these surfaces SHALL be unchanged.

#### Scenario: Surfaces on the strongest gradients

- **WHEN** a dashboard has one of the strongest gradient presets for the active theme, or an authored black-to-white
  gradient, in either theme
- **THEN** the empty state, phone refresh line, phone chip row, cross-filter indicator text and its Clear button each
  meet 4.5:1 against the darkest and lightest pixels of an ink-free region of their own plate

#### Scenario: Grid-colour-only dashboard

- **WHEN** a dashboard has only a grid colour (no window colour, no canvas) and its panel list fails to load
- **THEN** the error banner lays its error wash over an opaque theme background plate and its text meets 4.5:1

#### Scenario: Default background unchanged

- **WHEN** a dashboard has the default background
- **THEN** none of these surfaces paints a plate, and each renders exactly as before this change
