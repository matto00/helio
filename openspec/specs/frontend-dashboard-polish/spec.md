## Purpose
Defines the frontend dashboard chrome polish requirements: visual structure, interaction styling,
and the foundation for future appearance customization.

## Requirements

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

### Requirement: Flexible panel grid foundation
The system SHALL provide a frontend panel-grid foundation that can support future freely placed and resizable dashboard panels.

#### Scenario: Panels render inside a reusable grid layout
- **WHEN** the frontend renders dashboard panels
- **THEN** panels render inside a reusable grid layout foundation instead of a plain static list

### Requirement: Restrained interaction styling
The system SHALL avoid heavy component-library-style click animations while keeping interactions clear and polished.

#### Scenario: Interactive dashboard controls remain low-motion
- **WHEN** the user interacts with dashboard selection controls or theme controls
- **THEN** the UI uses restrained hover, focus, and active states without splashy click animations

### Requirement: Foundation for future appearance customization
The system SHALL keep styling modular so future user-configurable appearance controls can reuse the same theme foundation.

#### Scenario: Styling foundations remain customization-ready
- **WHEN** future tickets add dashboard and panel appearance customization
- **THEN** they can build on the existing tokenized theme foundation instead of replacing the styling system

### Requirement: Dashboard header shows count and add controls only
The dashboard panel-list header SHALL show only the panel-count chip and the add-panel (+) button
when a dashboard is selected. Zoom controls SHALL NOT appear in the header.

#### Scenario: Dashboard header is simplified when dashboard is selected
- **WHEN** a dashboard is selected
- **THEN** the panel-list header shows only the panel-count chip and the add-panel (+) button
- **THEN** zoom controls are NOT in the header; they appear in the floating zoom widget

### Requirement: Grid background alpha is tuned for legibility in both themes
The `resolveDashboardGridBackground` function SHALL apply alpha values that make the grid
surface subtly distinguishable from the surrounding app shell background in both themes.

#### Scenario: Grid background alpha differs between dark and light themes
- **WHEN** `resolveDashboardGridBackground` is called with the same appearance in dark vs light theme
- **THEN** the returned rgba alpha values differ to account for the luminance difference between themes
