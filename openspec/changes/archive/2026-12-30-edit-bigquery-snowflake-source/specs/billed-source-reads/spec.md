## MODIFIED Requirements

### Requirement: A sample is reused only while it is correct

A step, Output, save, source rename or schema refresh SHALL NOT invalidate a billed source's sample. A config edit saved in the app SHALL drop the source's loaded sample and any sample answer still on its way, and SHALL NOT read the source: the editor offers to load the sample again. An edit made elsewhere is seen after the page is reloaded. The samples of the other sources that a step or Output fed by a billed source reads SHALL be captured again each time the page opens. Where rows of a joined source are used, its sample's age and a refresh control SHALL be shown.

#### Scenario: Query edited after a sample was loaded
- **WHEN** a user loads the sample of a BigQuery or Snowflake source, edits the source's query and opens the pipeline again
- **THEN** no old row is shown, the editor offers to load the sample, and the source receives no billed request until the user asks

#### Scenario: Billed kind becomes editable
- **WHEN** a kind with `billedPerRead` starts to accept a config edit, or a further billed kind is added
- **THEN** a backend test fails until it states what an edit of that kind sends to the source

#### Scenario: Joined dataset edited
- **WHEN** a pipeline joins a dataset with BigQuery, its samples are loaded, and the user edits a dataset row and returns to the pipeline
- **THEN** the step rows show the new dataset value and BigQuery receives no request
