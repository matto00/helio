## MODIFIED Requirements

### Requirement: The run result reports source-read truncation
The `POST /api/pipelines/:id/run` response body SHALL carry `sourceTruncated` (boolean),
`sourceAvailableRowCount` (number, present only when a total was actually observed) and
`truncationNotice` (string, present only when the run read partial data), in addition to the existing
`rows`, `rowCount`, `stepRowCounts` and `sourceRowCount` fields. Partial data is a truncated read, or a read of a webhook
source in `incremental` mode that had dropped older rows: the latter also sets `sourceTruncated: true`, although every row
the source holds was read (see `pipeline-run-truncation-reporting`).

`sourceRowCount` SHALL retain its existing meaning — the number of rows actually read into the run —
and SHALL NOT be redefined to mean the available total.

The same fields SHALL be carried by the step-preview run result.

#### Scenario: Truncated run response
- **WHEN** a non-dry run reads 1000 of 3303 available rows
- **THEN** the `200 OK` body carries `sourceTruncated: true`, `sourceAvailableRowCount: 3303`,
  `sourceRowCount: 1000` and a non-empty `truncationNotice`

#### Scenario: Complete run response
- **WHEN** a non-dry run reads every row of its source, and that source has dropped no older rows
- **THEN** the body carries `sourceTruncated: false` and omits `truncationNotice`

#### Scenario: A run over a source that dropped older rows
- **WHEN** a run reads every row held by a webhook source that has dropped older rows
- **THEN** the body carries `sourceTruncated: true`, no `sourceAvailableRowCount` and a `truncationNotice` naming the rows dropped

#### Scenario: Truncation fields are backward compatible
- **WHEN** a client written before this change reads a run response
- **THEN** `rows`, `rowCount`, `stepRowCounts` and `sourceRowCount` are unchanged in name, type and meaning

