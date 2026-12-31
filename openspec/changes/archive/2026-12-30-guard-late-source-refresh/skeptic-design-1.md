## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 54ae81e3b plus the uncommitted change folder and `LateSourceRefreshSpec.scala`. No earlier design report (`prior-reports.sh`: count=0).

### What I verified (with evidence)

- **The fault.** `DataSourceWriteOps.upsertInferredSchema` updates by id only. `evidence/red-late-refresh.txt` shows 2 tests run, 2 failed, each on the
  column assertion (`old_column` / `first_edit_column` instead of `new_column`), not on a fixture error. The spec holds the reply on a latch and uses a
  second repository and pool for the edit, so the order is fixed and the two-instance case is real.
- **Readers and writers table.** I listed every `inferred_schema` write under `backend/src/main`:
  - `upsertInferredSchema` has 14 call sites: REST and the shared SQL helper in `SourceRefreshPreviewOps`, BigQuery, GCS, S3, Snowflake, Twitch,
    `DataSourceRefreshOps`, `CreateSourceEnvelope`, two in the binary creates and three in the CSV/text creates. Tasks 1.2-1.6 cover them all.
  - Webhook: `storeWebhookDelivery` and `writeWebhookSettings` take `lockSource` and re-check the plan or marker. Guarded, as the table says.
  - Dataset writers (`DataSourceRowOps`, `DataSourceAppendOps`, `DataSourceSchemaOps`) lock the source and derive from the declaration.
  - Config writers: only `SourceConfigEditService` calls `update`; `updateConfigInternal` is used by the start-up REST migration alone; a plain rename
    writes no config; patch sets and proposals never edit a source's config. helio-mcp has no source refresh.
  - One row is wrong in its wording, see note 2. It hides no unguarded writer of an editable source.
- **D1.** `withUserContext` is one transaction on the app pool, and `update` already uses `forUpdate` there, so RLS allows it. Under READ COMMITTED the
  waiting select re-reads the edited row. The method locks one row and holds nothing else while it waits, so it cannot take part in a deadlock.
- **D2.** The listed keys match `RestShaping`, the SQL `query` test, `ObjectSourceConfigEdit` (`rowCap` re-reads) and `WarehouseSourceConfigEdit`.
  Every codec used by `rowToDomain`/`domainToRow` is deterministic (the SQL password is not re-encrypted), so the normalised JSON comparison is stable.
- **D3/D4.** Both refresh services audit on `Right` only, so a refused refresh writes no audit row. `fetchError` paths already keep the source on every create.
  The page shows the server's text for both warehouse and other kinds (`columnReadsSlice.ts`, `EmptySchemaAffordance.tsx`, `EditSourceSettings.tsx`),
  and rebases the form on the answered source, which is why `current` is the right one to answer with.
- **Acceptance.** AC1: D1, tasks 1.2, 2.1, 2.3. AC2: the locked comparison, tasks 2.1, 2.2. AC3: D4, tasks 1.3, 1.4, 2.1. The spec delta covers all three.
  The mutations in 2.7 would each turn a named test red.

### Stated selection criterion

"The guard is a comparison on the locked row, in the one write." Chosen "so no caller can skip it", against `updated_at` because "harmless overlaps would
be refused", against a version column because "It would add one thing, refusing a read across an edit and an edit back (D3), which is not wanted", and
against a condition on the config text because it "would refuse for ever" where stored text differs for the same settings.

### Verdict: CONFIRM

### Non-blocking notes

1. **File refreshes: do not take the answer from `Stored(source)`.** D4 and task 1.3 read as if a CSV, text, PDF or image refresh answers with the source
   the write returns. Today those four deliberately answer with the list from BEFORE the refresh (`DataSourceRefreshOps.withPreviousColumns`, then
   `.map(_ => Right(source))`). `openspec/specs/source-read-limits/spec.md` requires it ("SHALL answer with the same column list as before"), and
   `PreviousListAnswerSpec` ("answer with the list from before it, byte for byte") pins it; the new list would also go out unclaimed. The executor must keep
   `Right(source)` for `Stored` there and must not edit that spec to pass. Also, `NotFound` is not "the existing 404" on this path: a source deleted during a
   file refresh answers `200` today (`.map(_.getOrElse(source))`). Either keep that or state the change to 404 in the design.
2. **Table, "A pipeline run ... never a source's".** Not literally true: a run with a write-back step writes a dataset source's rows and
   `inferred_schema` (`RunExecutorSuccessOps` calls `applyWriteBacks`). The conclusion holds, because a dataset has no read settings, but
   correct the row and the sentence "no run or schedule writes a source's columns".
3. **D1 lock wording.** `FOR UPDATE` is stronger than the lock the plain `UPDATE` takes (`FOR NO KEY UPDATE`): it also waits for, and briefly blocks, inserts
   that reference the source (a pipeline root). It stays deadlock-free for the reason above, not because "the update ... locks it anyway".
4. **"The old columns stay."** With two tabs on a BigQuery or Snowflake source, the prefix `ColumnReadNotice` adds can stand above the columns the other tab's
   edit just stored. The reason after it is clear, so this is acceptable; do not claim in the handoff that the prefix is always right.
