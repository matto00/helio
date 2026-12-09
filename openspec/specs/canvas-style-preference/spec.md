# canvas-style-preference Specification

## Purpose
A per-user choice of how the main content area of every page is drawn (dots, plain, tonal or grain), stored with the user's
preferences and applied before first paint so the page never flashes the wrong canvas.

## Requirements

### Requirement: Canvas style is a stored user preference

The user preferences resource SHALL carry an optional `canvas` field whose value is one of `dots`, `plain`, `tonal` or
`grain`. `PATCH /api/users/me/preferences` SHALL accept `canvas` set to one of those values (stored), set to `null`
(cleared), or absent (unchanged). Any other value SHALL be refused with `400` and nothing SHALL be written. A user with no
stored value SHALL be served without `canvas` and the client SHALL treat that as `plain`.

#### Scenario: Setting a canvas style

- **WHEN** a signed-in user sends `PATCH /api/users/me/preferences` with `{"canvas": "grain"}`
- **THEN** the response and every later read of the user's preferences carry `"canvas": "grain"`

#### Scenario: Clearing the canvas style

- **WHEN** a user with a stored canvas style sends `{"canvas": null}`
- **THEN** the stored value is removed and the client falls back to `plain`

#### Scenario: Unknown value refused

- **WHEN** a user sends `{"canvas": "stripes"}`
- **THEN** the server answers `400` and the stored preferences are unchanged

### Requirement: Canvas style is applied before first paint

The web client SHALL set `data-canvas` on the document root to the user's canvas style (`plain` when unset) before the
first paint, from the last known value, and SHALL update it when the preference changes. The canvas style SHALL apply to the
main content area of every page (dashboards, Home, Settings, list pages); a dashboard with its own background override
SHALL show that background with no canvas texture.

#### Scenario: Default for an existing user

- **WHEN** a user who has never chosen a canvas style opens a dashboard
- **THEN** the main content area is plain, with no dot texture

#### Scenario: Choosing dots in Settings

- **WHEN** the user picks "Dots" in Settings, Appearance, Canvas
- **THEN** `data-canvas="dots"` is set at once and the dot texture shows in the main content area on the next load without a flash

#### Scenario: Edit-mode grid guide

- **WHEN** a dashboard is in edit mode on any canvas other than `dots`
- **THEN** a neutral grid guide shows one dot per gutter crossing; on the `dots` canvas the guide is hidden
