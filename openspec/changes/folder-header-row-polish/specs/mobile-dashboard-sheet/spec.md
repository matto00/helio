## ADDED Requirements

### Requirement: The phone sheet's Unfiled title lines up with the folder rows

In the phone navigation sheet grouped by folder, the "Unfiled" group title SHALL share the folder header rows' left
edge and text inset: the left edge of the Unfiled title's first glyph box SHALL be within 0.5 px of the left edge of a
folder header's leading chevron, and the title row SHALL have the same left edge and height as a folder header row.

#### Scenario: Unfiled title aligns with a folder chevron

- **WHEN** a user with one folder holding one item and one unfiled item opens the navigation sheet for that section at
  390 px
- **THEN** the "Unfiled" title row's left edge equals the folder header row's left edge, and the title text's left
  edge is within 0.5 px of the folder chevron's left edge
