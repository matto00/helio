## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed: 43d8e89ec9b771141a5722868f8dc403c5c0ff4d against base 37eb84ab5 (resolved live).

### Phase 1: Spec Review — PASS
Issues: none.
- AC1 (a late refresh never overwrites newer columns): comparison on the locked row in `DataSourceWriteOps.upsertInferredSchema`. The red
  evidence fails on the column assertion (`old_column` instead of `new_column`), not on a fixture fault.
- AC2 (two instances): the check is in the write's transaction. Tested with a second repository, pool and service, and with an uncommitted edit on
  another connection, proved waiting through `pg_blocking_pids`.
- AC3 (clear answer): `409` with the text; an overlapped edit or create answers `fetchError` with the source as it is now.
- All tasks are done as written. No frontend, schema or migration change. `CONSTRAINTS` is empty.

### Phase 2: Code Review — PASS
Gate `backend-test`, run once by me on 43d8e89ec (not reused): 17138 succeeded, 0 failed, 27 canceled, exit status 0, 2542 s. The new tests ran in it.
Log: `/home/matt/Development/helio/.concertino/runs/HEL-2330/gate-logs/backend-test-1798701809918-3291055.log`.
No frontend file changed, so the frontend gates do not apply.

The four points I was asked to judge:
- **Unguarded writers: none for a source with editable read settings.** I listed the `inferred_schema` writers in `src/main`. Every reader goes through
  `upsertInferredSchema`, which now takes the source and not an id. The rest are inserts, the webhook writes and the dataset writes, which decide under
  the row lock. `updateConfigInternal` (start-up migration) writes no columns.
- **Refused for ever: no.** Both sides go through the same deterministic codec. For a stored row the read and the locked row decode the same text, so
  they are equal whatever its old spelling. Only a create passes an in-memory source; it takes one extra decode and encode first.
- **Row lock.** `withUserContext` is one transaction, which locks this one row and then updates it, so it holds no other row while it waits: no cycle. A
  waiting write holds one pool connection, as the plain `UPDATE` did before. New: `FOR UPDATE` also waits for a transaction that inserts a
  reference to the source; those are short.
- **Kinds' tests: deterministic.** The edit runs inside the stub's answer (or the SQL resolver) and `LateRead` checks that it ran. The REST tests use latches.
  The stub `script` fields are `@volatile`.

Also checked: "reads again" from `ColumnSettings` equals the removed `RestShaping` set and the SQL `query` test. The two-step save keeps the
`NotFound` and busy answers as they were. File refreshes keep answering with the list from before. The mutation logs match `mutations.md`; I did not
repeat a mutation. Test rules: backend specs only, no browser test, no removed test.

Issues: none blocking.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change. The page shows the server's text already.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- Missing spaces: `ObjectSourceConfigEdit.scala:10` (`=Set(`), `ProposalDryRunRestSchemaSpec.scala:151` (`source,Vector(`),
  `SourceConfigEditReinferSpec.scala:66` (`stored(ds),Vector(`). Not worth another full suite run alone.
- `DataSourceUpsertInferredSchemaSpec`: the title "answer None for a source the caller cannot write" now asserts `NotFound`.
