## ADDED Requirements

### Requirement: Overview group headers are one 44 px row under the touch gate and match the Unfiled header

On the sources, pipelines and connectors overview tables, a folder header row SHALL keep a disclosure control at least
44 px tall under the touch gate (`max-width: 768px` or a coarse pointer), and SHALL NOT add the density row padding on
top of that 44 px disclosure: at 390 px viewport width the folder header row SHALL be the 44 px disclosure row plus its row border and 0.5 px of
hit-region compensation (at most 46 px), the same height in both
the Comfortable and Compact densities and both themes. Above the touch gate the folder header row SHALL keep its
density-driven height. While a folder header shows its rename input or delete confirm, its controls SHALL keep the density inset around them
(the 44 px row applies to the resting header only). The vertical inset of a table's extra rows (a folder's message row, an item's Move to picker
row and failed-move message row) SHALL be unchanged under the touch gate. The Unfiled group header SHALL have the same rendered height as a folder header row on the same
table (within 1 px) at 1280 px and 390 px, in both densities and both themes. Item row heights SHALL be unchanged.

#### Scenario: Phone folder header is the 44 px row in both densities

- **WHEN** a user with a folder holding one item on each of the three overview tables opens them at 390 px, in the
  Comfortable and then the Compact density, in the light and the dark theme
- **THEN** each table's folder header row is the 44 px disclosure row plus its 1 px row border and 0.5 px of hit-region
  compensation (45 to 45.5 px measured; at most 46 px), identical in both densities, and its disclosure control is at
  least 44 px tall

#### Scenario: Desktop folder header keeps its density height

- **WHEN** the same user opens the three tables at 1280 px with a fine pointer
- **THEN** the folder header row heights are the ones recorded before this change (within 1 px) in each density

#### Scenario: Unfiled header matches a folder header

- **WHEN** a table shows a folder and the Unfiled group, at 1280 px and at 390 px, in either density and theme
- **THEN** the Unfiled group header row and the folder header row have the same rendered height within 1 px
