## MODIFIED Requirements

### Requirement: The preview table shows rows after the selected step with column types
The preview table SHALL show the rows returned for the selected step by the step preview endpoint, with each column header carrying the column name and its type from analyze, the row count, the step's schema-diff chips and its output-schema chips. A disabled step SHALL show that rows pass through unchanged and SHALL NOT fetch. A rejected preview SHALL show its named reason. For a step that reads a source billed per read, the table SHALL instead show the rows evaluated in the browser over the loaded sample, or offer to load it, and SHALL send no step-preview request (see `billed-source-reads`). For any other step, opening the page SHALL issue exactly one step-preview request for the initially selected step, including under React StrictMode. While a draft exists (see `pipeline-draft-mode-ui`) the table SHALL instead show the selected step's draft rows computed in the browser, with its live, updating or stale state, and SHALL send no step-preview request; Discard returns to the saved preview without a request.

#### Scenario: One preview request on open
- **WHEN** the page is opened under React StrictMode
- **THEN** exactly one step-preview GET is issued for the selected step

#### Scenario: Column types in the header
- **WHEN** step 1 outputs a numeric `duration_s` column
- **THEN** its header shows `duration_s` and its type

#### Scenario: Draft rows without a request
- **WHEN** a user edits the selected step's config
- **THEN** the table shows the recomputed rows and no step-preview request is sent
