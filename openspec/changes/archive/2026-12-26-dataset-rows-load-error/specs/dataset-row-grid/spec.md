## ADDED Requirements

### Requirement: A failed load is shown as an error, never as an empty dataset
The grid SHALL show a failed request for a dataset's rows or schema as the shared inline error banner, and SHALL show the
empty-dataset message only when the server has answered with no rows. A failure classified `error` SHALL offer a Retry that
repeats the request that failed; a `forbidden` or `not-found` failure SHALL offer no Retry. Rows already on screen SHALL stay.

#### Scenario: The first load fails
- **WHEN** the first request for a dataset's rows fails
- **THEN** the grid shows an error that says the rows couldn't be loaded, with Retry
- **AND** it does not show "This dataset has no rows yet."

#### Scenario: Retry succeeds
- **WHEN** the user activates Retry and the request succeeds
- **THEN** the error is gone and the rows are shown

#### Scenario: An empty dataset
- **WHEN** the server answers with no rows
- **THEN** the grid shows "This dataset has no rows yet." and no error

#### Scenario: A further page fails
- **WHEN** the user activates Next or Prev and that request fails
- **THEN** the rows and the page number on screen stay, and an error says which page couldn't be loaded
- **AND** Retry requests that page, not the page on screen

#### Scenario: A refresh fails with rows on screen
- **WHEN** a refresh fails while rows are shown
- **THEN** the rows stay and the error is shown

#### Scenario: The schema request fails
- **WHEN** the request for the dataset's schema fails and no schema was loaded before
- **THEN** the grid shows an error with Retry, not a permanent loading message

#### Scenario: An older request fails late
- **WHEN** a request fails after a newer request for the same dataset has succeeded
- **THEN** no error is shown

### Requirement: A change that was saved is never reported as failed
The grid SHALL report the outcome of a save separately from the outcome of the reload that follows it.

#### Scenario: A row is added and the reload fails
- **WHEN** a new row is saved and the request that reloads the rows fails
- **THEN** the new-row form closes, and the error says that the row was added and the rows couldn't be reloaded

#### Scenario: A conflict's current value can't be loaded
- **WHEN** an edit or delete is refused as stale and the request for the row's current value fails
- **THEN** the grid says that the change was not applied and that the current value couldn't be loaded

### Requirement: Rows are not added while the dataset's rows could not be loaded
While a load has failed and no rows are on screen, the grid SHALL NOT let the user start a new row. A new-row form that is
already open SHALL keep its values.

#### Scenario: Add row after a failed first load
- **WHEN** the first load failed
- **THEN** "Add row" is marked disabled and does not open the form
- **AND** it works again once the rows have been loaded

### Requirement: Opening another dataset starts a fresh grid
The grid SHALL NOT carry an open form, an error or an edit from one dataset to another.

#### Scenario: Switch while a request is running
- **WHEN** the user opens dataset B while a request for dataset A is running, and that request then fails
- **THEN** the grid of B shows B's rows and no error of A
