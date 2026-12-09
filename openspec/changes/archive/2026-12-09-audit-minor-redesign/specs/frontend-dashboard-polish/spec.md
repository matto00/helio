## MODIFIED Requirements

### Requirement: Polished dashboard shell styling
The system SHALL render the existing dashboard experience with a more polished modern visual shell.

#### Scenario: Dashboard shell uses polished structured layout
- **WHEN** the frontend renders the dashboard page
- **THEN** the app shell presents a structured header, sidebar, and content area with a polished layout
- **THEN** the main dashboard content spans most of the viewport width

#### Scenario: Surfaces use rounded premium styling
- **WHEN** the frontend renders a dashboard's panels in view mode
- **THEN** a panel paints no card background, border or shadow of its own (unless the user chose a panel colour), so its content sits directly on the page canvas
- **AND** popovers, menus and modals keep rounded edges and an opaque surface

#### Scenario: Edit mode shows each panel's extent
- **WHEN** the user is editing the dashboard layout
- **THEN** every panel card paints the surface colour (or the user's panel colour) with a hairline border and rounded corners, so panels read as movable blocks

## REMOVED Requirements

### Requirement: Dot-grid overlay is visible across all theme and background combinations
**Reason**: The dot grid is no longer always on: the work-area canvas is a per-user choice (dots, plain, tonal or grain) that defaults to plain, and no texture is painted over a dashboard background override.
**Migration**: See the canvas-style-preference capability: the canvas style is a stored preference applied as `data-canvas`, and a dashboard background override shows with no canvas texture.
