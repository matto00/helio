## ADDED Requirements

### Requirement: Panel-list error banner on a custom background

When a dashboard's panel list fails to load, its error banner SHALL keep its error wash and lay it over an opaque theme
background plate, with no canvas layer between the two, on a dashboard with a window colour, gradient, texture or
image background, so its text, icon and Retry label meet 4.5:1 regardless of the background beneath. On the default
background (no window colour and no canvas) the banner SHALL be unchanged.

#### Scenario: Banner on the worst gradient

- **WHEN** the panel list of a dashboard with a strong gradient background fails to load, in either theme, at 1280 or
  390 px
- **THEN** the banner's pixel under its text is the theme background plus the error wash, and the banner's text meets
  4.5:1 against it

#### Scenario: Banner on a texture

- **WHEN** the panel list of a dashboard with a grain or paper texture fails to load
- **THEN** the banner paints no texture under its wash, and its text meets 4.5:1 against the darkest and lightest
  pixels of its padding

#### Scenario: Default background unchanged

- **WHEN** the panel list of a dashboard with the default background fails to load
- **THEN** the banner paints exactly as before this change
