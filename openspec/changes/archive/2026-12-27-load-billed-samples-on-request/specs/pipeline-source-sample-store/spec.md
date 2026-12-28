## MODIFIED Requirements

### Requirement: In-memory sample store with capture-once semantics

The client SHALL keep source samples in memory only, keyed by source id. Opening a pipeline page SHALL capture the
sample of each of its sampleable root sources (owned by the caller, or reachable through the pipeline scope per
"Granted sources are sampled through the pipeline scope") that is not billed per read and has nothing cached, exactly
once; later renders, step edits and returning to the page in the same page load SHALL NOT re-fetch. A source that is
billed per read SHALL be captured only when the user asks (see `billed-source-reads`). On a pipeline that uses a billed
source, the join, union and lookup inputs of the steps that read it SHALL be captured too, and of the sources those
steps read, the ones that are not billed SHALL be captured again each time the page opens. A root source
that is not sampleable SHALL NOT be requested. A refresh control SHALL re-fetch that one source on demand. A page reload
SHALL start with an empty store, and signing out SHALL clear it.

#### Scenario: First open captures once
- **WHEN** the pipeline page opens and no sample is cached for its source, which is not billed per read
- **THEN** exactly one sample request is sent for that source

#### Scenario: Billed source
- **WHEN** the pipeline page opens and its source is billed per read
- **THEN** no sample request is sent for that source until the user asks

#### Scenario: Edits do not re-fetch
- **WHEN** the user edits steps on the open pipeline page
- **THEN** no further sample request is sent

#### Scenario: Manual refresh
- **WHEN** the user activates the refresh control on a source
- **THEN** exactly one new sample request is sent and the label's capture age resets

#### Scenario: Reload holds nothing
- **WHEN** the page is reloaded
- **THEN** nothing from the previous store is read from browser storage, and a new first capture is sent for a source that is not billed per read
