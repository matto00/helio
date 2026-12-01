## 0. Red first (commit before implementation)

- [x] 0.1 Write the design Decision 10 backend behavioural tests against main; commit that red run as `red-run.txt` here

### Backend

## 1. Detection and carriers

- [x] 1.1 `RestPagination`: `lookupPath` (three-state), `signalsMorePages`, `probeUri`, `earlyStopCheck` (pure)
- [x] 1.2 `PagingEarlyStop` with the approved message composer (domain/connectors)
- [x] 1.3 `RestPagedFetch`: page-one check, advisory probe (counted; deadline completes with page one), `earlyStop`
- [x] 1.4 `PagingCheck` (Clean/Stopped/Inconclusive; skipped probe = Inconclusive) on carriers; non-paged REST = Clean
- [x] 1.4a Update the whole-result equality guard at `RestApiConnectorDriverPaginationSpec.scala:282` for `pagingCheck` (a carrier-shape change, not a fixture changed to pass)
- [x] 1.5 `PagingSink`/`PagingObservation` (observedAt = fetch completion); optional param on `loadRowsWithStats`
- [x] 1.6 Thread the sink: `InProcessExecutionBackend` root loads + `executeTree`/`makeContext`; preview/backfill/sample read none. DEVIATION from design Decision 5 (same behaviour): the `PagingSink` rides on the `TruncationSink` the backend trait already carries (`truncationSink.paging`), so the trait, `SparkJobSubmitter` and nine test backends keep their signatures; only `PipelineRunExecutor` reads it

## 2. Run record and source warning

- [x] 2.1 `RunTruncationRecord.pagingStops` (facts persisted, message composed on read, absent for old rows); `EmptyTruncationJson` gains `[]`
- [x] 2.2 `V151__data_source_paging_warning.sql` (nullable `paging_warning jsonb`, `paging_observed_at timestamptz`)
- [x] 2.3 `applyPagingObservationsInternal`: guard both directions on `paging_observed_at`, no `updated_at` bump
- [x] 2.4 `PipelineRunExecutor`: apply observations after the engine settles (all outcomes, dry and real), fire-and-log
- [x] 2.5 `RestSourceResponse.pagingWarning` (omitted when unset)
- [x] 2.6 Schemas: `pipeline-run-record.schema.json`, `data-source.schema.json`; `check-schema-drift.mjs` passes

### Frontend

## 3. UI

- [x] 3.1 Types: run truncation `pagingStops`, REST source `pagingWarning`
- [x] 3.2 `RunHistoryModal` + `MobileRunsTab`: per-run "Stopped early" warning line with messages (icon + text)
- [x] 3.3 `SourceListTable` warning chip; `SourceDetailPanel` message + observed time; DESIGN.md tokens, both themes

### Tests

## 4. Tests

- [x] 4.1 Paging specs: clamp (page, offset) warns; fits-on-one-page, short final page, equal-rows probe, probe 404, never-answering probe via `startTimer`, maxRequests 1 do not
- [x] 4.2 Path specs: absent + signal warns (next_url, cursor); no signal, `has_more:false` + cursor, present null, page-2 absent do not
- [x] 4.3 Run spec: clamp (primary, join secondary) and next_path_missing (cursor) in raw run-history JSON; blocked/failed `[]`; old row absent; `truncated`/`reads` unchanged
- [x] 4.4 Source warning spec (poll the row): clamp and path cases set it, clean run clears, pagination removed clears, probe 404 keeps, maxRequests 1 short page keeps, failed read keeps, stale set after newer clear stays absent, dry run sets, `updatedAt` unchanged
- [x] 4.5 Seam spec writes/asserts `shared-test-fixtures/paging/*.json`; frontend tests parse them
- [x] 4.6 Frontend tests: run history (desktop + mobile) and sources list/detail render the warning; absent renders nothing
- [x] 4.7 Mutations recorded, each turning a guard red: no probe, no signal gate, no has_more veto, no equal-rows check, no clear-side guard, no page-one-only check, probingPageOne set on a full page one, null folded into absent, probe Left/timeout as clamp, probe at maxRequests 1, Inconclusive recorded as Clean
- [x] 4.8 UI check of list, detail and run history in light and dark themes (screenshots in the main checkout scratch dir)

## Standing Constraints

UI check 2026-12-01 (running app on 7333, light and dark): screenshots of the sources list, source detail and run history are kept in .concertino/runs/HEL-1901/evidence/ of the main checkout.
