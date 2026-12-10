## ADDED Requirements

### Requirement: Group members are not missing from a breakpoint

A panel that is a member of a group SHALL be treated as placed by its group, not as a live panel missing from the
grid, by the client's layout resolution, the client's repair detection and the server's repair validation. A
breakpoint whose only "missing" panels are group members SHALL NOT be repairable, and a repair that would insert a
group member into the grid SHALL be rejected.

#### Scenario: Opening a dashboard with a group sends no repair
- **WHEN** the owner opens a dashboard whose stored layout holds a group item and no items for its members
- **THEN** the client sends no layout repair and the members are not drawn as their own grid items

#### Scenario: A repair inserting a member is refused
- **WHEN** a repair request adds an item for a panel that is a member of a group
- **THEN** the server answers `400` and the stored layout is unchanged
