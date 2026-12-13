## ADDED Requirements

### Requirement: Folder header rows have one height on every overview table

A folder header row SHALL render at the same height on the sources, pipelines and connectors overview tables, at
1280 px and at 390 px viewport width, in the light and dark themes and in both densities (Comfortable and Compact).
Within one density the three tables' folder header rows SHALL differ by at most 1 px. The sources table's phone
layout with folders (its 840 px table width) and every table's item row height SHALL be unchanged by this requirement
unless the measured cause of the mismatch is the item row itself.

#### Scenario: Sources matches pipelines and connectors at desktop width

- **WHEN** a user with one folder of each kind, each holding one item, opens the sources, pipelines and connectors
  overview pages at 1280 px in the Comfortable density
- **THEN** the folder header row on each of the three tables has the same rendered height, within 1 px

#### Scenario: Heights match at phone width and in Compact density

- **WHEN** the same user opens the three overview pages at 390 px, and again with the Compact density, in the light
  and the dark theme
- **THEN** within each density and width the three tables' folder header rows have the same rendered height, within
  1 px
