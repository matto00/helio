## ADDED Requirements

### Requirement: An inactive tab washes as a whole on hover
On a device that can hover, hovering an inactive dashboard tab SHALL wash the whole tab (its name and its close control together). The active tab SHALL get no whole-tab hover wash, because selecting the selected tab does nothing; the close control of any tab MAY wash on its own hover.

#### Scenario: Inactive tab hover
- **WHEN** the pointer is over an inactive tab, on the name or on the close control
- **THEN** the whole tab is washed

#### Scenario: Active tab hover
- **WHEN** the pointer is over the active tab's name
- **THEN** the tab's own background does not change
