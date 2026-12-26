## ADDED Requirements

### Requirement: A schema change does not carry an unstorable cell along
When a schema change would keep a field and an existing row holds a value in it that a dataset write refuses (stored
before that check existed), the system SHALL reject the change with a `409` naming that field and the number of rows,
and SHALL change nothing. Dropping the field with `confirmDrop: true` SHALL still be possible.

#### Scenario: Renaming a field that holds an old U+FFFF cell
- **WHEN** a dataset has a row stored with U+FFFF in `note` and `note` is renamed
- **THEN** the response is `409` naming the field, not a server error, and the rows and schema are unchanged

#### Scenario: Dropping that field
- **WHEN** the same dataset's `note` field is dropped with `confirmDrop: true`
- **THEN** the change succeeds and the remaining cells are unchanged
