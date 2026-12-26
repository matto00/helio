## ADDED Requirements

### Requirement: A pipeline write refuses values a dataset could not read back
An `upsertsource` write, into an existing dataset or a new-source target, SHALL fail the run when a cell or, for a
new-source target, a column name could not be read back from the dataset. The failure SHALL name the row and the field
(for a name, its position) and SHALL NOT quote the value. Nothing SHALL be committed: no rows, no new dataset, no change
to the step's target.

#### Scenario: A new-source target receives U+FFFF
- **WHEN** the first run of a step with a new-source target writes a row whose `note` holds U+FFFF
- **THEN** the run fails with a message naming row and field, no dataset exists, and the step still has its new-source
  target

#### Scenario: An existing dataset receives U+FFFF
- **WHEN** a replace-mode write into an existing dataset has a row whose `note` holds U+FFFF
- **THEN** the run fails with the same message and the dataset keeps its rows
