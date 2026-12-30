## MODIFIED Requirements

### Requirement: Writes and runs invalidate reused data

An Output update or delete, a write to the Output's pipeline, or a successful run of that pipeline observed by the client
SHALL invalidate the held rows for the affected Outputs, so the next mount fetches fresh data. An Output update or delete and a write to the
pipeline SHALL also invalidate the held metadata. A successful run SHALL invalidate held metadata that was read 60 seconds ago or longer; metadata that
was read more recently, and was valid immediately before the run was observed, MAY be used until it is 60 seconds old and SHALL then be read again.
A run SHALL NOT make metadata usable that a write had invalidated.

#### Scenario: Output edit then remount shows fresh metadata

- **WHEN** an Output's config or kind is changed through the app and its panel then remounts
- **THEN** the panel issues a fresh metadata request and renders the edited configuration

#### Scenario: Edit, then a run, then remount

- **WHEN** an Output or its pipeline is edited, the pipeline then runs successfully, and the panel then remounts
- **THEN** the metadata shown was read after the edit

#### Scenario: A run that succeeded while no card was mounted is picked up on remount

- **WHEN** rows were fetched, the cards unmounted, the bound pipeline's run succeeded without this client observing it,
  and the cards remount within 30 seconds
- **THEN** a rows request is issued and the new rows render

#### Scenario: Pipeline re-run then remount shows fresh rows

- **WHEN** a pipeline run succeeds and a panel bound to one of its Outputs then remounts
- **THEN** the panel issues a fresh rows request and renders the new rows
