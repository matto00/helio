## ADDED Requirements

### Requirement: Pulled rows use the same store
The rows a SQL source syncs SHALL be held in the store of accumulated rows, under the same limits on rows, bytes and memory, the same merge of columns and the same notice of dropped rows as a webhook source's. When a sync takes rows out and adds others, the source's
column types SHALL be those of the merge, also when no older row is left. A pulled row SHALL start no auto-run by itself.

#### Scenario: Past the row limit
- **WHEN** a sync takes a SQL source past the row limit
- **THEN** the oldest rows are dropped in the same transaction, and the next run says how many
