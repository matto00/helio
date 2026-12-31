## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed: 43d8e89ec9b771141a5722868f8dc403c5c0ff4d against base 37eb84ab5 (resolved live; `origin/main` is an ancestor of HEAD).

### What I verified (with evidence)

**Acceptance criteria**

- **A late refresh never overwrites the columns found for newer settings; red first.** `DataSourceWriteOps.upsertInferredSchema` takes the source as it
  was read, selects the row `FOR UPDATE`, compares the column settings and writes only if they are equal. The red evidence fails on the columns
  themselves (`Vector("old_column") was not equal to Vector("new_column")`). I listed the `inferred_schema` writers in `src/main`: all column reads go
  through this method; the others are the insert, the webhook writes and the dataset writes, which have no late read of editable settings.
- **Two backend instances.** `DbContext.withUserContext` is one transaction, so lock, comparison and write are atomic in the database. Tested with a second
  pool, repository and service, and with an uncommitted edit on another connection (seen waiting through `pg_blocking_pids`).
- **Clear answer.** `409` "This source changed while it was being read; try again". The page shows the server's text on both paths
  (`EmptySchemaAffordance.handleRefresh`, `columnReadsSlice.readColumns`); neither treats a 409 specially. An overlapped edit or create answers `fetchError`
  with the source as it is now. A retry works, because a refresh loads the settings again.

**My own runs**

- Full suite, cited, not repeated (owner's rule of one per code version): 17138 succeeded, 0 failed, 27 canceled, `exit status: 0`, commit 43d8e89ec.
  Log: `/home/matt/Development/helio/.concertino/runs/HEL-2330/gate-logs/backend-test-1798701809918-3291055.log`.
- Targeted specs on HEAD, with a temporary probe spec of mine: 38 succeeded, 0 failed. The probe (removed again) covered what the lane's tests do not:
  - A role with `NOSUPERUSER NOBYPASSRLS`, as in production: the owner's write is stored, an edited source is refused, another user's id gives
    `NotFound`. The new row lock works under row-level security.
  - Five oddly spelled stored REST configs (reordered keys, unknown keys, nulls, six query parameters, the old unmigrated form, nonsense): a read made from
    the row is stored each time, so no old row is refused for ever.
- Guard turned off on HEAD (`ColumnSettings.same` always true): 8 of 48 tests failed, among them the `rest_api`, `sql`, `gcs` and `snowflake` late refreshes, the two
  overlapping edits, the create and the uncommitted edit. File restored; the tree is as I found it.
- Logs: `skeptic-probe.log` and `skeptic-mutation-guard-off.log` in `/home/matt/Development/helio/.concertino/scratch/HEL-2330/`.

**Design points I tried to break**

- "Reads again" from `ColumnSettings` equals the removed `RestShaping` set and the SQL `query` test, so no edit reads more or less than before.
- Deadlock: the transaction locks one row and waits for nothing else. No cycle.
- File refreshes still answer with the list from before (`PreviousListAnswerSpec` passes and is unchanged).
- The last commit's two-step save drops the inferred list before the previous one is read, on the refused path too.
- The contract notes state the 409 and the `fetchError`. No frontend, schema or migration change is needed, so no page was opened.

**Not done:** the `run-gate.sh --spot-check`. The only recorded gate is the full backend suite, which the owner allows once per code version.

### Verdict: CONFIRM

### Non-blocking notes

- Missing spaces: `ObjectSourceConfigEdit.scala:10` (`=Set(`), `ProposalDryRunRestSchemaSpec.scala:151`, `SourceConfigEditReinferSpec.scala:66`. Fix them only if
  another code change is made anyway.
- `DataSourceUpsertInferredSchemaSpec`: the title "answer None for a source the caller cannot write" is out of date (`NotFound`).
- `mutations.md` was recorded on 072f4f239, before the last two code commits. My guard-off run on HEAD repeats its mutation 2; I did not repeat 1, 3 and 4.
- When an edit's read is refused, the form's prefix "The old columns stay" can stand above the second edit's new columns. The reason after it is right.
