## ADDED Requirements

### Requirement: The Edit settings form shows the row-cap advisory of a re-read
When a save from the Edit settings form is answered with a `rowCapNotice`, the web UI SHALL show that text verbatim as a
warning that stays until the user dismisses it, so that the form closing cannot hide it. When the answer carries no
`rowCapNotice`, or carries `fetchError`, the form SHALL show no row-cap advisory.

#### Scenario: A REST edit over the cap shows the advisory
- **WHEN** the owner changes a REST source's endpoint, confirms the re-read, and the answer carries a `rowCapNotice`
- **THEN** the form closes and the `rowCapNotice` text is shown verbatim as a warning that stays until dismissed

#### Scenario: A Google Sheets edit over the cap shows the advisory
- **WHEN** the owner changes a Google Sheets source's Range, confirms the re-read, and the answer carries a
  `rowCapNotice`
- **THEN** the form closes and the `rowCapNotice` text is shown verbatim as a warning that stays until dismissed

#### Scenario: The form was left while the save was in flight
- **WHEN** the owner leaves the form before the save is answered, and the answer carries a `rowCapNotice`
- **THEN** the `rowCapNotice` text is still shown verbatim as a warning that stays until dismissed

#### Scenario: An edit with nothing to report shows no advisory
- **WHEN** a save is answered with neither `rowCapNotice` nor `fetchError`
- **THEN** the form closes and no advisory is shown

#### Scenario: A failed re-read shows only the read failure
- **WHEN** a save is answered with `fetchError`
- **THEN** the form stays open with that failure and no row-cap advisory is shown
