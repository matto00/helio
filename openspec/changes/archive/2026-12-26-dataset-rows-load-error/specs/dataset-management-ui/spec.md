## ADDED Requirements

### Requirement: A failed schema load is shown with a retry
The schema editor SHALL show a failed schema request as the shared inline error banner, with a Retry for a failure
classified `error`, instead of a permanent loading message.

#### Scenario: The schema request fails
- **WHEN** the schema request fails and no schema was loaded before
- **THEN** the editor shows an error with Retry, and a successful Retry shows the fields

### Requirement: An unknown row count is not an empty dataset
The schema editor SHALL treat a dataset as empty only when its rows have been loaded and there are none. While the row
count is unknown, removing an existing field SHALL require the explicit confirmation.

#### Scenario: Remove a field after the rows failed to load
- **WHEN** the rows couldn't be loaded and the user removes an existing field
- **THEN** a confirmation names the field and says that the number of rows isn't known, before any request is sent

### Requirement: The schema editor shows the fields of the open dataset
The schema editor SHALL reset when another dataset is opened, so that a save never sends the fields of another dataset.

#### Scenario: Switch between datasets
- **WHEN** the user opens dataset B while the editor shows dataset A
- **THEN** the editor shows B's fields, and Save schema sends B's fields
