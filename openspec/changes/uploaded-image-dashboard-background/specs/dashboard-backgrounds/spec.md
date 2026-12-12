## MODIFIED Requirements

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

## ADDED Requirements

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
