## Context

Paging ends in `RestPagination.next` (`backend/src/main/scala/com/helio/domain/connectors/RestPagination.scala`):
`page` ends on `rowCount == 0 || pageSize.exists(rowCount < _)`, `offset` on `rowCount == 0 || rowCount < limit`, and
`next_url`/`cursor` on `valueAt(path) == None`, where `valueAt` folds absent, `null` and `""` together. The loop
(`RestPagedFetch.fetch`) returns `PagedRows(rows, truncated, pages)`; `RestApiConnectorDriver.fetchPaged` maps it to
`FetchOutcome`; `InProcessPipelineEngine.loadRowsWithStats` maps that to `SourceReadStats`; secondaries record into
`TruncationSink` via `makeContext.loadSource`. `PipelineRunSupport.truncationFields`/`truncatedReadsToJson` build and
persist `pipeline_runs.truncated_reads` as a JSON object `{primaryAvailableRowCount, reads}`;
`PipelineRunQueries.parseTruncationRecord` reads it back into `RunTruncationRecord` with `truncated = reads.nonEmpty`.
No data-source response carries any status field today (`DataSourceProtocol.RestSourceResponse`, `jsonFormat7`).
Owner answers (events.jsonl, 2026-12-01): keep-page-one, signal-gated, wording and clearing rule approved.

## Goals / Non-Goals

**Goals:** both early stops detected on page one with no false positive; reported on the run record and as a source
warning; contracts, seam fixture and UI in both themes.

**Non-Goals:** see proposal (no continued paging, no page-2+ detection, no single-request paths, no helio-mcp relay,
no `pagingStops` on the live `RunResultResponse`).

## Decisions

1. **Detection lives in the loop, decided only at page one.** `RestPagination` gains a pure
   `earlyStopCheck(p, first, pageOneRows, json, headers)` and a pure `probeUri(p, first, pageOneRowCount)`;
   `RestPagedFetch` calls them only when `n == 1` and `next` returned `Right(None)`. Pages 2+ keep today's behaviour,
   which is what makes a legitimately short final page silent. `valueAt` stays as is for `next`; a new three-state
   `lookupPath` (Absent | EmptyValue | Value) serves the path check so a present `null`/`""` is not "missing".
2. **Clamp probe is advisory, counted and deadline-bounded.** Issued only if `pageOneRows.nonEmpty`, short versus
   `pageSize`/`limit`, cap not exceeded, `maxRequests >= 2`, and `deadline.timeLeft > 0`. Probe URI: `page` =
   `startPage + 1` with the same size param (`withParam` on `first`); `offset` = `offset = pageOneRows.size` (not
   `limit`). It goes through the same `issue(req, sameOrigin, bodyTimeout)` with `reapplyAuth`. Mapping: rows non-empty
   and `!= pageOneRows` → `Stopped(clamp)`; empty or equal → `Clean`; any `Left`, parse failure or deadline →
   `Inconclusive` (page one returned, no error). A short, non-empty page one whose probe is skipped (`maxRequests` 1, or
   no time left) is also `Inconclusive`. Every other ending is conclusive: an empty page one, or a full page one (which
   continues paging; the read is `Clean` unless it fails), a page one already over the row cap (`Clean`; ordinary
   truncation is reported), or a probe answer. `probingPageOne` is set only on the probe path, never on a full page
   one that continues paging, so a deadline on page 2+ still yields the budget error (a 4.7 mutation covers this). Mechanism: immediately after page one is accepted, and before the
   time-left check and the probe `issue`, the loop sets a `probingPageOne: AtomicReference[Option[PagedRows]]` to page one's result; the
   `onDeadline` runnable completes `result` with that `Right(PagedRows(page1, truncated = false, pages = 1))` (no early
   stop, `Inconclusive`) when it is set, and with `budgetError` otherwise. So the 120 s budget still bounds the whole fetch (a probe
   whose server never answers ends at the deadline with page one), and a probe can never turn a fetch that succeeds
   today into a failure. Tested through the existing `startTimer` seam with a never-completing probe `issue`.
3. **Signal gate.** `RestPagination.signalsMorePages(headers, json)`: true if `linkNext(headers).isDefined`; otherwise,
   over the inspected objects (top level and its `links`/`meta`/`pagination` objects): if any holds `has_more` or
   `hasMore` equal to `false`, false (an explicit "no more" vetoes key presence); else true if any holds
   `has_more`/`hasMore == true` or a known next key (`PagingBodyKeys` minus `has_more`/`hasMore`) whose value is not
   `null`/`false`/`""`. Distinct from `looksPaged` (key existence), which stays unchanged for create/infer.
4. **Carrier types.** `PagingEarlyStop(reason, rowsRead, requestedPageSize: Option[Int], returnedPageSize: Option[Int],
   path: Option[String])` in `domain/connectors`; its `message` is composed by one function (approved wording, spec)
   and is never persisted. `PagingCheck` is a three-state ADT: `Clean | Stopped(stop) | Inconclusive`. `PagedRows`
   gains `check: PagingCheck`; `FetchOutcome` and `SourceReadStats` gain `pagingCheck: Option[PagingCheck] = None`
   (default keeps SQL/static/CSV callers unchanged). `RestApiConnectorDriver.fetch` sets `Some(check)` on the paged
   branch and `Some(Clean)` on the non-paged branch (a REST read with no `pagination` is a read without an early stop,
   which is what clears a warning after the user removes `pagination`). A failed fetch yields no outcome, so no check.
5. **One sink, threaded to both read sites.** New `PagingSink` (pattern of `TruncationSink`) records
   `PagingObservation(dataSourceId, dataSourceName, check: Clean | Stopped(stop), observedAt: Instant)`, where
   `observedAt` is `Instant.now()` taken when that read's fetch future completes. `Inconclusive` records nothing, so an
   inconclusive probe leaves an existing warning untouched. Threading, all with a default so no caller is forced to
   record:
   - `InProcessPipelineEngine.loadRowsWithStats(ds, repo, pagingSink: PagingSink = PagingSink.discard)` records in its
     `RestSource` branch from `outcome.pagingCheck`.
   - The sink is carried as `TruncationSink.paging`, so the backend trait, `SparkJobSubmitter` and every test backend keep
     their signatures. `InProcessExecutionBackend.execute` passes `truncationSink.paging` to the root loads, and
     `engine.executeTree` passes it to `makeContext`, whose `loadSource` passes it on (secondaries).
   - Every `TruncationSink` records, but only `PipelineRunExecutor` reads its observations and applies them
     (`applyPagingObservationsInternal` has that one caller). `PipelineRunPreview` and `PipelineRunBackfill` build a
     sink nobody reads, and `SourceSampleService` uses `loadRowsWithStats`' default `PagingSink.discard`, so previews,
     backfill and samples never set or clear a warning. This is a convention, not a type default, so
     `RestPagingPreviewSpec` pins it, paired with a mutation.
   - A root read that completes after a sibling root already failed the run (`Future.sequence` fails fast) records after
     the observations were applied, and is dropped. Accepted: the next run observes again.
6. **Run record: persisted history, structured facts only.** `RunTruncationRecord` gains
   `pagingStops: Option[Vector[PagingStopResponse]]`, emitted as an array when recorded and absent when not.
   - Persisted as a `pagingStops` key in the same `truncated_reads` JSON object (no migration), holding only facts:
     `dataSourceId` (persisted for deduplication, not returned), `dataSourceName`, `reason`, `rowsRead`, `requestedPageSize`, `returnedPageSize`, `path`.
   - `parseTruncationRecord` parses `pagingStops` in its own `Try` (a malformed value degrades only that field to
     absent, never the record's existing truncation facts) and recomposes each entry's `message` on read with `PagingEarlyStop`'s composer, exactly as
     the truncation `notice` is recomposed (pipeline-run-truncation-reporting, "Truncation survives the session").
   - A row written before this change has no `pagingStops` key and reads back with the field absent (not recorded),
     never `[]` ("An unrecorded truncation signal is never reported as complete"); the UI renders nothing for it.
   - Built from the sink's `Stopped` observations: deduplicated by source id, the lowest-position root's source first,
     then the rest by `dataSourceName`. Written by the two paths that persist `truncatedReads` today: succeeded
     (`onRunSuccess`, unblocked) and dry-run success.
   - Blocked and failed runs keep the existing rule: `onBlockedRun` and every failure path write
     `EmptyTruncationJson`, which gains `"pagingStops": []` so new blocked/failed rows read `[]` like their
     `reads: []`. Their early stops are visible on the source warning.
   - The live `RunResultResponse` is unchanged. `truncated`, `reads` and `notice` are untouched.
7. **Source warning (V151).** `V151__data_source_paging_warning.sql` adds two nullable columns to `data_sources`:
   `paging_warning jsonb` (facts only: `reason`, `rowsRead`, `requestedPageSize`, `returnedPageSize`, `path`; no
   message) and `paging_observed_at timestamptz`. `DataSourceRepository.applyPagingObservationsInternal(obs)` writes
   per observation on the privileged pool (`ctx.withSystemContext`, like `updateConfigInternal`):
   `SET paging_warning = <facts or NULL>, paging_observed_at = ? WHERE id = ? AND (paging_observed_at IS NULL OR
   paging_observed_at < ?)`, guarding set and clear alike. It does not touch `updated_at` (user-edit time). Called from
   `PipelineRunExecutor` in the `runFuture.transformWith` settle point (success, blocked, failure; dry and real),
   fire-and-log: a failed write is logged at WARN and never changes or delays the run outcome. The response field
   `RestSourceResponse.pagingWarning: Option[PagingWarningResponse]` (`reason`, `message`, `observedAt`) is set only
   when `paging_warning` is non-null, with `message` composed at read time by the same composer (`jsonFormat8`);
   domain `RestSource` reads both columns.
8. **Contracts and seam.** `pipeline-run-record.schema.json`: `RunTruncationRecord.pagingStops` (optional: absent = not recorded) plus a
   `PagingStopResponse` def. `data-source.schema.json`: optional `pagingWarning` on the REST subtype. A backend spec
   drives a real run and the real data-source list route and writes/asserts `shared-test-fixtures/paging/*.json`
   byte-for-byte (the `AskSeamSpec` pattern); frontend tests parse those same fixtures. `check-schema-drift.mjs`
   must still pass.
9. **UI.** Run history: `RunHistoryModal` and `MobileRunsTab` render, per run with `pagingStops`, a warning line
   (icon + text, never colour alone) with each entry's `message`, reusing the shared warning/badge treatment of the
   HEL-873 `TruncatedRowCountBadge` rather than a one-off. Sources: a "Stopped early" badge in the same shared
   treatment in `SourceListTable`'s row, and the full `message` plus `observedAt` (relative time)
   in `SourceDetailPanel`. Tokens and components per DESIGN.md; checked in light and dark.
10. **Red-first evidence is behavioural.** `red-run.txt` holds failing assertions against main's behaviour, never
   compile errors: request count 2 against a stub server; for BOTH cases (clamp and `next_path_missing`, each driven as
   a real run against `RestPaginatedRunSpec`-style stub serving) the entry in raw run-history JSON and `pagingWarning`
   in raw source-list JSON. False-positive tests pass on main by construction: they are labelled guards and each is paired with
   a mutation that turns it red. Source-warning tests poll the row (the write is asynchronous).

## Risks / Trade-offs

- One extra request for a small page/offset source whose single page is short. Accepted: it is what removes the
  false positive, and it is skipped when `maxRequests` is 1.
- A server that ignores the page parameter but returns different rows per call (e.g. random order) could warn falsely.
  Accepted, rare; the warning text tells the user what to check.
- Signal-gated misses a misconfigured path on an API with no recognisable signal (owner accepted).
- The probe lives in `RestPagedFetch`, so pipeline preview, backfill and `/sample` loads also send it on a short
  page one; the sink they build is never read (samples use the discard sink). Accepted: one extra request on those paths, no behaviour change.
- One extra privileged-pool write per REST source per recording run (the observation). Small; fire-and-log.
- A bare `cursor` key in the signal list (owner-approved Q2 text) can be an echo of the current position on some APIs;
  with `has_more` absent and a misconfigured path, such a single-page source could warn. Accepted per the owner's list;
  an explicit `has_more: false` still vetoes.
- V151 is free at 2887d3a79; re-check at merge (HEL-1010/HEL-547 lanes may add migrations).
- Concurrent runs: the `paging_observed_at` guard makes last-observed win, never last-written, in both directions.
- An offset probe against a server that clamps an out-of-range offset to its last rows could false-warn (same
  accepted class as random order).
- `page` with `pageSize` but no `pageSizeParam`: the server was never told the size, so "were requested" is slightly
  loose; the advice still holds (owner-approved wording, left as is).

## Planner Notes

- Self-approved: probe at `offset = rows received`; equal-rows probe counts as "ignores paging"; probe failures are
  advisory; dry runs set/clear the warning; previews/backfill do not; no `pagingStops` on helio-mcp (HEL-1911 owns
  that package now); fire-and-log source write.
- Migration number V151 confirmed free (latest V150 on 2887d3a79).
