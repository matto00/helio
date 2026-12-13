## MODIFIED Requirements

### Requirement: Sources feeding a scheduled pipeline, with the soonest run
The same response SHALL include `sources: [{sourceId, sourceName, nextRunAt, pipelineId, pipelineName}]`: one entry per
distinct data source that is a root of at least one pipeline listed in `items` and that the caller can access, carrying
the earliest non-null `nextRunAt` among those pipelines and that pipeline's id and name (`nextRunAt` is null only when every feeding
pipeline's `nextRunAt` is null; ties broken by pipeline name). Entries SHALL be ordered like `items`. A null
`nextRunAt` SHALL be omitted from the entry on the wire, and the response schema SHALL accept an entry without it.

#### Scenario: A source feeding several scheduled pipelines shows the soonest run
- **WHEN** source S is a root of the caller's scheduled pipelines A (next 14:00) and B (next 09:00)
- **THEN** `sources` contains S exactly once, with `nextRunAt` 09:00 and pipeline B

#### Scenario: A source feeding only disabled schedules is absent
- **WHEN** source T feeds only a pipeline whose schedule is disabled
- **THEN** `sources` does not contain T

#### Scenario: A source with no next run validates without nextRunAt
- **WHEN** every pipeline feeding source S has a null `nextRunAt`
- **THEN** S's entry carries no `nextRunAt` key and the response validates against `pipeline-schedule-list-response.schema.json`
