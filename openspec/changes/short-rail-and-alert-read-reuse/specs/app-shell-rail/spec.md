## ADDED Requirements

### Requirement: The rail fits a short window

When the window is too short for the rail at its normal spacing, the rail SHALL reduce the space around and between its
items and SHALL NOT shrink any item: every link and button stays 40px, the avatar control 28px. With the context list
open, a window 400px high SHALL show every rail item without a page scroll. With the "Expand list" control shown,
a window of 440px or less SHALL hide the logo, whose destination the Home item directly below it shares, unless the
logo holds the focus; a window 400px high SHALL then show every other rail item without a page scroll. The
logo SHALL NOT be hidden in any other state. In a window taller than the rail needs at its normal spacing, its layout SHALL NOT change.

#### Scenario: 400px high, list open

- **WHEN** the window is 1280x400 with the context list open, in either theme
- **THEN** the page does not scroll, and every rail item from the logo to the avatar lies inside the window at full size

#### Scenario: 400px high, list collapsed

- **WHEN** the window is 1280x400 with the context list collapsed
- **THEN** the page does not scroll, the logo is neither visible nor in the tab order, and every other rail item, "Expand
  list" included, lies inside the window at full size

#### Scenario: Just tall enough for the logo

- **WHEN** the window is 1280x441 with the context list collapsed
- **THEN** the page does not scroll and every rail item, the logo included, lies inside the window at full size

#### Scenario: The logo has the keyboard focus

- **WHEN** the list is collapsed, the logo holds the keyboard focus and the window becomes 400px high
- **THEN** the logo keeps the focus and stays visible until the focus moves on, and after that the active highlight lies on the active item

#### Scenario: Normal height

- **WHEN** the window is taller than 460px (508px with "Expand list" shown)
- **THEN** the rail keeps its normal spacing
