## ADDED Requirements

### Requirement: Assembling the workspace context reads each source's column list once within the shared budget
Assembling the workspace context SHALL analyze the caller's pipelines in one batch, reading each source's column list at
most once and holding them under one claim on the shared rows budget, released before the response is built. A pipeline
whose steps together list more than 20,000 columns, or whose sources' column lists do not fit the budget, SHALL degrade to
`steps: []` with a fixed `stepsError` that says its columns are too many to list here; the assembly SHALL still succeed.
Every other pipeline's `steps` SHALL equal those it had before, and a pipeline over sources of ordinary size (20,000 columns
and 640,000 name characters together) SHALL never degrade because the budget is full. The assistant's detail of one
pipeline SHALL follow the same rule: past 20,000 columns its nodes carry no output columns and the `stepsError` says why.

#### Scenario: Pipelines over one very wide source
- **WHEN** the budget is free and the caller owns, over one source with about 657,000 stored columns, a pipeline whose steps
  keep all its columns and one that selects five of them
- **THEN** the assembly succeeds, no whole stored column document is parsed, the selecting pipeline lists its steps' columns
  whose total is at most 20,000, and the other has `steps: []` and the `stepsError`

#### Scenario: The budget is full
- **WHEN** the shared budget has no free capacity and the caller owns ordinary pipelines and one over a very wide source
- **THEN** the ordinary pipelines report their steps, and the wide one has `steps: []` and the `stepsError`

#### Scenario: Several assemblies at once
- **WHEN** three assemblies run at the same time for a caller with five pipelines over a very wide source
- **THEN** all three succeed and the backend does not run out of memory
