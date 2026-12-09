# panel-header-controls-reveal Specification

## Purpose
Keeps flat view-mode panels quiet by revealing a panel's header controls only on hover or keyboard focus, while
keeping them in the tab order and always shown in edit mode and on devices with no hover.

## Requirements

### Requirement: Panel header controls reveal on hover or focus
In view mode on a device that can hover, a panel card's header controls (refresh, fullscreen and the actions menu) SHALL be hidden until the card is hovered or anything inside it has keyboard focus. They SHALL be hidden by opacity only, never by `display` or `visibility`, so they stay in the tab order and tabbing into a card reveals them. They SHALL stay shown while a refresh is running, while an actions menu is open and while a delete confirmation is pending. In layout edit mode, and on a device with no hover (`(hover: none)`), they SHALL always be shown.

#### Scenario: Hidden at rest, shown on hover
- **WHEN** a dashboard is in view mode on a hover-capable device and the pointer is not over a panel
- **THEN** that panel's refresh, fullscreen and actions controls are not visible
- **AND** moving the pointer over the panel shows them

#### Scenario: Keyboard focus reveals the controls
- **WHEN** a keyboard user tabs into a panel
- **THEN** the panel's header controls become visible and reachable

#### Scenario: Kept shown while in use
- **WHEN** a panel is refreshing, its actions menu is open, or a delete confirmation is pending, and the pointer leaves the panel
- **THEN** its header controls stay visible

#### Scenario: Always shown in edit mode and on touch
- **WHEN** the layout is being edited, or the device has no hover
- **THEN** every panel's header controls are visible without hovering
