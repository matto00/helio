# Mutations (task 2.7)

Each was applied to commit 072f4f239, run, and reverted; `git diff` was empty afterwards. Logs are the whole sbt output, in
`/home/matt/Development/helio/.concertino/scratch/HEL-2330/`.

| Mutation | Test that went red | Failing line | Log |
| --- | --- | --- | --- |
| 1. No lock (`forUpdate` removed) | `DataSourceUpsertInferredSchemaSpec`: "should wait for an edit another connection has not committed, then write nothing" | `expected SettingsChanged, got Stored(...)` (`DataSourceUpsertInferredSchemaSpec.scala:112`) | `mutation-1-no-lock.log` (3 passed, 1 failed) |
| 2. No comparison (`if (true)`) | 9 tests: the late refresh of `rest_api`, `sql`, `gcs`, `s3`, `bigquery` and `snowflake`, the two overlapping edits, the create edited during its read, the uncommitted edit | for example `None was not equal to Some("This source changed while it was being read; try again")` (`LateSourceRefreshSpec.scala:110`) | `mutation-2-no-comparison.log` (68 passed, 9 failed) |
| 3. Whole-config comparison | `LateSourceRefreshSpec`: "should keep the columns the read found, for the row cap" | `Some("This source changed while it was being read; try again") was not equal to None` (`LateSourceRefreshSpec.scala:133`) | `mutation-3-whole-config.log` (6 passed, 1 failed) |
| 4. The edit's own source answered instead of `current` | `LateSourceRefreshSpec`: the second edit's answer, and the create's answer | `"/slow-edit" was not equal to "/new"` (`:113`), `"/slow-create" was not equal to "/new"` (`:152`) | `mutation-4-edit-own-source.log` (5 passed, 2 failed) |
