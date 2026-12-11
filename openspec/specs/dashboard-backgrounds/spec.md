# dashboard-backgrounds Specification

## Purpose
Each dashboard can choose a default, flat colour, gradient or texture background that is kept on every backend path, painted in the app and the share view, and kept readable by an always-on scrim on strong backgrounds.

## Requirements

### Requirement: Dashboard background kinds

A dashboard's appearance SHALL support four background kinds: the app default canvas, a flat colour, a soft gradient
(two or three stops with a direction or radial), and a subtle texture (grain or paper). The gradient and texture are
stored as an optional `canvas` object in the appearance, and a present `canvas` SHALL be painted instead of the flat
colours.

#### Scenario: Gradient is kept across reloads and devices

- **WHEN** the owner sets a three-stop radial gradient in the dashboard's appearance settings
- **THEN** the dashboard paints that gradient after a reload and in a second signed-in browser

#### Scenario: Texture replaces a flat colour

- **WHEN** a dashboard with a flat colour is set to the paper texture
- **THEN** the paper texture is painted and the flat colour is not

#### Scenario: Default kind shows the user's canvas style

- **WHEN** a dashboard has no canvas and a transparent background
- **THEN** the user's own canvas style preference is painted

### Requirement: Canvas validation

Every write that accepts a dashboard appearance SHALL reject an invalid `canvas` with `400` naming the field, and
SHALL NOT clamp or coerce it. A stored canvas that does not parse SHALL read as absent.

#### Scenario: Too many stops

- **WHEN** a PATCH sends a gradient with four stops
- **THEN** the response is `400` naming `stops` and the stored appearance is unchanged

#### Scenario: Unknown texture

- **WHEN** an import carries `{"kind": "texture", "texture": "marble"}`
- **THEN** the response is `400` naming `texture`

### Requirement: Backend paths keep the canvas

Duplicate, export/import and patch-set rollback and undo SHALL preserve a dashboard's canvas exactly. An appearance
write without `canvas` SHALL clear it (replace semantics).

#### Scenario: Duplicate carries a gradient

- **WHEN** a dashboard with a gradient is duplicated
- **THEN** the copy has the identical canvas

#### Scenario: Undo restores a prior texture

- **WHEN** a patch-set that changed a textured dashboard's appearance is undone
- **THEN** the texture is restored

### Requirement: Strong-background scrim

A background SHALL be strong in a theme when two resolved gradient stops differ by a contrast ratio of 1.25:1 or
more, or when, at any of its sample points, body text falls below 4.5:1. A flat colour whose body text fails SHALL
count as strong too. When strong, a scrim SHALL be painted behind each top-level panel's content in view mode. On
every dashboard background, the muted, secondary and tone text colours of panels without their own colour SHALL be
adapted to meet 4.5:1 against the background as painted, so every text colour that markdown, table and chart panels
render meets 4.5:1 on every preset in both themes.

#### Scenario: Strong gradient gets a scrim

- **WHEN** a dashboard has a black-to-white gradient
- **THEN** markdown, table and chart panels paint the scrim and their text meets the contrast floors

#### Scenario: Soft preset has no scrim

- **WHEN** a dashboard uses a soft gradient preset that meets the floors bare
- **THEN** no scrim is painted

### Requirement: Pinned cells over a gradient

Pinned table body cells in panels SHALL hide content scrolled beneath them. On a flat or scrimmed-flat card they paint
the panel surface (the scrim composite on a scrimmed card). On a gradient canvas they paint the opaque mean of the
gradient as painted (under the scrim when scrimmed), within the recorded band (half the gradient's own range; the e2e tolerance is `max(3, ceil(band / 2) + 1)` levels, with `band` the range) of the
local gradient colour, and the sticky header and filter row SHALL paint an opaque tint of `--app-surface-soft` over that
mean whose muted text meets 4.5:1.

#### Scenario: Pinned column on a gradient

- **WHEN** a table panel with a pinned column on a gradient dashboard is scrolled horizontally
- **THEN** the pinned cells are within the recorded band of the gradient beside them and the cells beneath them are not
  legible

#### Scenario: Pinned column on a scrimmed flat colour

- **WHEN** a table panel with a pinned column sits on a flat colour that is scrimmed in the current theme
- **THEN** the pinned cells paint the scrim composite, not the bare colour

#### Scenario: Sticky header on a gradient

- **WHEN** a table panel on a gradient dashboard is scrolled vertically
- **THEN** the header is an opaque tint over the gradient's mean, its muted text meets 4.5:1, and rows beneath it are
  not legible

### Requirement: Share view background

`GET /api/dashboards/:id/panels` SHALL carry `dashboardBackground` with exactly `color`, `gridColor` and an optional
`canvas`, and the share view SHALL paint the same background as the app.

#### Scenario: Shared gradient dashboard

- **WHEN** an anonymous viewer opens a shared dashboard that has a gradient
- **THEN** the share view paints the same gradient and the response carries no other appearance or owner field
