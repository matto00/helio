# dashboard-backgrounds Specification

## Purpose
Each dashboard can choose a default, flat colour, gradient, texture or uploaded-image background that is kept on every backend path, painted in the app and the share view, and kept readable by an always-on scrim on strong backgrounds; an image background may only name an upload the dashboard owner owns.

## Requirements

### Requirement: Dashboard background kinds

A dashboard's appearance SHALL support five background kinds: the app default canvas, a flat colour, a soft gradient
(two or three stops with a direction or radial), a subtle texture (grain or paper), and an uploaded image shown in
`cover` or `contain` mode. The gradient, texture and image are stored as an optional `canvas` object in the appearance,
and a present `canvas` SHALL be painted instead of the flat colours. An image canvas SHALL reference its upload by bare
upload id, never by URL.

#### Scenario: Gradient is kept across reloads and devices

- **WHEN** the owner sets a three-stop radial gradient in the dashboard's appearance settings
- **THEN** the dashboard paints that gradient after a reload and in a second signed-in browser

#### Scenario: Texture replaces a flat colour

- **WHEN** a dashboard with a flat colour is set to the paper texture
- **THEN** the paper texture is painted and the flat colour is not

#### Scenario: Default kind shows the user's canvas style

- **WHEN** a dashboard has no canvas and a transparent background
- **THEN** the user's own canvas style preference is painted

#### Scenario: Uploaded image in cover mode

- **WHEN** the owner uploads an image and chooses it as the background with `cover`
- **THEN** the dashboard paints that image covering the canvas after a reload

#### Scenario: Uploaded image in contain mode

- **WHEN** the owner switches an image background to `contain`
- **THEN** the whole image is visible and the canvas around it is the theme background

### Requirement: Canvas validation

Every write that accepts a dashboard appearance SHALL reject an invalid `canvas` with `400` naming the field, and
SHALL NOT clamp or coerce it. An image canvas whose `uploadId` is not a canonical UUID, or whose `fit` is not `cover`
or `contain`, SHALL be rejected the same way. A stored canvas that does not parse SHALL read as absent.

#### Scenario: Too many stops

- **WHEN** a PATCH sends a gradient with four stops
- **THEN** the response is `400` naming `stops` and the stored appearance is unchanged

#### Scenario: Unknown texture

- **WHEN** an import carries `{"kind": "texture", "texture": "marble"}`
- **THEN** the response is `400` naming `texture`

#### Scenario: Unknown fit

- **WHEN** a PATCH sends an image canvas with `"fit": "stretch"`
- **THEN** the response is `400` naming `fit` and the stored appearance is unchanged

#### Scenario: Image given as a URL

- **WHEN** a PATCH sends an image canvas whose `uploadId` is `/api/uploads/image/<id>` or any non-UUID string
- **THEN** the response is `400` naming `uploadId`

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
`canvas`, built field by field from the stored appearance, and the share view SHALL paint the same background as the
app. An image canvas SHALL carry exactly `kind`, `uploadId` and `fit`, and the share view SHALL load the image through
the public `GET /api/uploads/image/:id` route, which serves only the upload whose id it is given.

#### Scenario: Shared gradient dashboard

- **WHEN** an anonymous viewer opens a shared dashboard that has a gradient
- **THEN** the share view paints the same gradient and the response carries no other appearance or owner field

#### Scenario: Shared image dashboard

- **WHEN** an anonymous viewer, a share-token viewer or a signed-in grantee opens a shared dashboard that has an image
  background
- **THEN** the response's canvas has exactly `kind`, `uploadId` and `fit`, and the share view paints that image

### Requirement: Image background ownership

Every write that persists a dashboard appearance (PATCH by the owner or an editor, import, duplicate, patch-set apply,
rollback and undo) SHALL accept an image canvas only when its upload is owned by the dashboard's owner, checked on the
server at that write and never taken from the client. A failure SHALL be a `400` naming `uploadId` with one fixed
message that is the same whether the upload does not exist or belongs to another user, and SHALL write nothing.

#### Scenario: Another user's upload is refused

- **WHEN** the owner PATCHes an image canvas whose `uploadId` names an upload owned by a different user
- **THEN** the response is `400` naming `uploadId`, with the same message as for an id that does not exist, and the
  stored appearance is unchanged

#### Scenario: Editor cannot attach their own upload

- **WHEN** an editor grantee PATCHes an image canvas naming an upload the editor owns
- **THEN** the response is `400` naming `uploadId` and the stored appearance is unchanged

#### Scenario: Viewer learns nothing about an upload id

- **WHEN** a viewer grantee PATCHes an image canvas naming the owner's upload, another user's upload or a missing id
- **THEN** each response is the same `403` and nothing is written

#### Scenario: Editor keeps the owner's image

- **WHEN** an editor grantee PATCHes the appearance and resends the stored image canvas unchanged
- **THEN** the write succeeds

#### Scenario: Import of someone else's image background

- **WHEN** a user imports an export whose image canvas names an upload they do not own
- **THEN** the import is refused with `400` naming `uploadId` and no dashboard is created

#### Scenario: Duplicate keeps the image

- **WHEN** the owner duplicates a dashboard with an image background
- **THEN** the copy has the identical image canvas

#### Scenario: Undo restores a prior image

- **WHEN** a patch-set that changed an image-background dashboard's appearance is undone
- **THEN** the image canvas is restored

### Requirement: Always-on scrim over an image

An image background SHALL always count as strong in both themes, so the panel scrim is painted on every image
background in view mode, and body, muted, secondary and tone text of panels without their own colour SHALL meet 4.5:1
against the scrim composited over any image pixel, from pure black to pure white.

#### Scenario: Scrim over a dark image

- **WHEN** a dashboard has a near-black image background in light theme
- **THEN** markdown, table and chart panels paint the scrim and their text meets 4.5:1 against the painted pixels

#### Scenario: Scrim over a light image

- **WHEN** a dashboard has a near-white image background in dark theme
- **THEN** markdown, table and chart panels paint the scrim and their text meets 4.5:1 against the painted pixels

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
