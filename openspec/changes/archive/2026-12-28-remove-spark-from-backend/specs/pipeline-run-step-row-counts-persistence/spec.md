## MODIFIED Requirements

### Requirement: Runs record per-step row counts
When a run writes its terminal result, the run's per-step row counts SHALL be stored on its `pipeline_runs` row (`step_row_counts`, JSONB, step id to count) and on the pipeline (`last_run_step_row_counts`), under the same conditions as the existing row counts and in the same statement as each sibling: the run row's `row_count` and the pipeline's `last_run_row_count`. Every path that writes those counts as NULL (failed, write-back failed, blocked, pre-execution failure, the reaper) SHALL write the new columns as NULL too. A dry run's run row SHALL leave `step_row_counts` NULL, and a dry run SHALL NOT change `last_run_step_row_counts` (dry runs never update the pipeline's last-run fields). Rows written before this change keep NULL (not recorded); no backfill.

#### Scenario: Succeeded run records counts
- **WHEN** a 3-step pipeline run succeeds
- **THEN** its run row and the pipeline both hold a count for each of the 3 steps

#### Scenario: Failed run clears the pipeline's counts
- **WHEN** the latest run of a pipeline fails or is reaped
- **THEN** `last_run_step_row_counts` is NULL, like `last_run_row_count`

