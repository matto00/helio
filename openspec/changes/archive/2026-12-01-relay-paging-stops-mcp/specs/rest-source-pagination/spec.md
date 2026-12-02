## MODIFIED Requirements

### Requirement: The agent surface carries paging config and signals

The agent tool surface SHALL forward a REST source's `pagination` unchanged on source creation and on inline pipeline REST roots. It SHALL relay `pagingNotice` and `pagesFetched` to the agent. It SHALL also relay HEL-1901's early-stop signals: the run-pipeline tool's result SHALL carry `pagingStops` exactly as the persisted run record for that run's `runId` carries `truncation.pagingStops` (entries unchanged, `[]` when the record has none), and SHALL omit `pagingStops` when it is not known (the record has no `pagingStops` or no `truncation`, the run has no `runId`, the record is not found, or the run-history read fails); a failed run-history read SHALL NOT fail or alter the rest of the run result. The source-list tool and the workspace context's data-source entries SHALL carry a REST source's `pagingWarning` unchanged when the source has one and omit it otherwise. The tool descriptions SHALL state what `pagingStops` and `pagingWarning` mean and that an absent `pagingStops` is not the same as `[]`.

#### Scenario: Agent creates a paged source
- **WHEN** the agent's create-REST-source tool is called with a `pagination` object
- **THEN** the backend create request carries the same `pagination` object

#### Scenario: A run whose source stopped early
- **WHEN** the agent runs a pipeline and the run's persisted record carries a `page_size_clamped` or
  `next_path_missing` entry in `truncation.pagingStops`
- **THEN** the run-pipeline tool's result carries that entry in `pagingStops`, `message` included, unchanged

#### Scenario: A clean run and an unknown run
- **WHEN** the run's record carries `pagingStops: []`
- **THEN** the result carries `pagingStops: []`
- **WHEN** the record has no `pagingStops`, or the run-history read fails
- **THEN** the result has no `pagingStops` key and every other field is as it would be without this relay

#### Scenario: A source with a paging warning
- **WHEN** a REST source carries `pagingWarning`
- **THEN** the source-list tool's entry and the workspace context's data-source entry carry the same `pagingWarning`,
  and a source without one carries no `pagingWarning` key
