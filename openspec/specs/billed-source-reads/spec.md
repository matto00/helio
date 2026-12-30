# billed-source-reads Specification

## Purpose
Keeps the pipeline editor, automatic runs and agent previews from spending a source owner's money on a source that is billed per read
(BigQuery, Snowflake) unless a person asks, and states in one place which source kinds are billed.

## Requirements

### Requirement: Each source kind declares whether a read is billed

Every connector kind SHALL declare `billedPerRead` in its connector metadata, and that SHALL be the only declaration of it. The field SHALL have no default. `bigquery` and `snowflake` SHALL be `true`; `rest_api`, `sql`, `gcs`, `s3`, `csv`, `dataset`, `text`, `pdf`, `image`, `webhook` and `twitch` SHALL be `false`. A data source response SHALL carry `billedPerRead: true` for a billed kind and SHALL omit the field otherwise.

#### Scenario: A new kind without an answer
- **WHEN** a connector kind is registered without stating `billedPerRead`
- **THEN** the backend does not compile, and when it is stated but not listed in the registry test the test fails

#### Scenario: Unknown kind
- **WHEN** the declaration is asked about a kind that is not registered
- **THEN** the answer is that a read is billed

### Requirement: Nothing reads a billed source until a user asks

For a pipeline that uses a billed source as a root or as a join, union or lookup input, opening the pipeline, renaming it, selecting, adding, changing, reordering or undoing a step, saving, finishing a run, and creating or editing an Output SHALL NOT read that source. A run, a dry run, Save & run, a schedule and a hook SHALL read it as they do today.

#### Scenario: Open and edit
- **WHEN** an owner opens such a pipeline, renames it, selects two steps, changes a step, undoes it and opens the Output editor
- **THEN** the source receives no request

#### Scenario: Output created
- **WHEN** an Output whose rows come from the billed source is created on a pipeline that has run before
- **THEN** the source receives no request and the Output is reported as not run yet until the next run

#### Scenario: Other kinds
- **WHEN** the same steps are done on a pipeline that uses no billed source
- **THEN** the page sends the same requests as before this requirement

### Requirement: An automatic run does not read a billed source

The cost verdict SHALL deny an automatic run with reason `remote-fetch` when an enabled join, union or lookup step reads a billed source, as it does for a billed root. A joined source of any other kind, and one that cannot be found, SHALL NOT change the verdict.

#### Scenario: Dataset row written
- **WHEN** a row is written to a dataset whose pipeline joins a BigQuery source, or a delivery arrives at a webhook source of such a pipeline
- **THEN** no run starts, BigQuery receives no request, and analyze reports the pipeline as not auto-runnable

#### Scenario: Free join
- **WHEN** a row is written to a dataset whose pipeline joins a CSV source and is otherwise cheap
- **THEN** the pipeline runs automatically as before

### Requirement: The server refuses unrequested reads of a billed source

A step or Output preview SHALL answer `409` with code `SOURCE_READ_BILLED`, without a read, when the previewed node reads a billed source: a root its dependency closure starts from, or the source input of an enabled join, union or lookup step in that closure. A preview of any other node of the same pipeline SHALL be answered as before, without reading the billed source. `GET /api/data-sources/:id/sample` SHALL answer the same `409` for a billed source unless `load=true` is given. The access checks SHALL come first and SHALL be unchanged.

#### Scenario: Agent previews
- **WHEN** the MCP `preview_outputs` tool is called for an Output fed by a billed source
- **THEN** the source receives no request and the tool returns the text that the pipeline must be run

#### Scenario: Node beside a billed root
- **WHEN** a viewer previews a step fed only by a CSV root of a pipeline that also has a BigQuery root
- **THEN** the answer is `200` with the step's rows and BigQuery receives no request

#### Scenario: Disabled join
- **WHEN** the only step that joins the billed source is disabled and a later step is previewed
- **THEN** the answer is `200` and the billed source receives no request

#### Scenario: Stranger
- **WHEN** a caller without access previews such a pipeline
- **THEN** the answer is `404`, as for any pipeline

### Requirement: A pipeline names its billed sources

`GET /api/pipelines/:id` and `PATCH /api/pipelines/:id` SHALL list in `billedSourceIds` the id of every billed source the pipeline uses, and SHALL omit the field when there is none. Pipeline lists SHALL NOT carry it.

#### Scenario: Joined source
- **WHEN** a pipeline has a CSV root and a step that joins a BigQuery source
- **THEN** `billedSourceIds` holds exactly the BigQuery source's id, also in the answer to a rename

### Requirement: The editor offers to load the sample

Where rows of a billed source would appear and no current sample is loaded, the editor SHALL say that the sample is not loaded and SHALL offer a button whose text says that it reads the source. One press SHALL send one sample request per missing source. The button SHALL be shown to those who may sample the source, and a viewer SHALL see an explanation without a button. A failed load SHALL show the reason and the button, and SHALL NOT be repeated automatically.

#### Scenario: Load once, use everywhere
- **WHEN** the user presses the button once and then selects other steps, changes a step and opens the Output editor
- **THEN** exactly one sample request was sent for that source, and the source card, the step rows, the live Output and the Output editor show rows from it

#### Scenario: Double render
- **WHEN** the page runs under React StrictMode
- **THEN** opening sends no sample request and one press sends exactly one

#### Scenario: Step that does not depend on it
- **WHEN** a pipeline has a CSV root and a BigQuery root and the user selects a step fed only by the CSV
- **THEN** the step's rows are shown as today, without a request to BigQuery

#### Scenario: Viewer
- **WHEN** a viewer grantee opens such a pipeline
- **THEN** the source receives no request, no load button is shown, the last run's rows are shown in the live Output, and steps that do not read the billed source show their rows

### Requirement: A join with a larger source is not shown from a sample

When a step fed by a billed source joins, unions or looks up a source whose sample is truncated, that step and the steps after it SHALL show no rows and SHALL say that their rows are shown after a run and why. The live Output SHALL then show the last run's rows. No load button SHALL be shown for a node that is known to be blocked this way, and the button for a billed joined source SHALL say before the read that a source of more than 1,000 rows gives no joined rows.

#### Scenario: Free joined source too large
- **WHEN** a BigQuery root is joined to a CSV of 12,000 rows and the joined step is selected
- **THEN** the text says why its rows need a run, no load button is shown there, and BigQuery receives no request

#### Scenario: Billed joined source too large
- **WHEN** the user loads the sample of a joined BigQuery table of more than 1,000 rows
- **THEN** the joined step says that its rows are shown after a run, the live Output shows the last run, and steps before the join show their rows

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
