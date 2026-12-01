## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 2887d3a79f9abad2d52daae6a4b8d27a454af0f9 (change dir untracked, artifacts read from disk).
Owner rulings Q1 to Q3 are settled (verified in .concertino/runs/HEL-1901/events.jsonl lines 4-5). This gate judges only
whether the design implements them soundly.

### What I verified (with evidence)

- Stop logic: `RestPagination.next` (RestPagination.scala) ends `page` on `rowCount == 0 || pageSize.exists(rowCount < _)`,
  `offset` on `rowCount == 0 || rowCount < limit`, and `next_url`/`cursor` on `valueAt == None`, where `valueAt` folds
  absent, `null` and `""` together. This matches design Context. A three-state `lookupPath` is needed and planned.
- Page-one-only detection (Decision 1) does make a short final page after full pages silent: `RestPagedFetch.loop` calls
  `next` once per page with `n`, so gating on `n == 1 && Right(None)` excludes later pages. The design is sound here.
- Fits-on-one-page: the probe at `startPage + 1` or `offset = rows received` returns empty, or the same rows if the
  server ignores the parameter. Both are treated as "none". Sound.
- Guard refusal, non-2xx and parse failure of the probe: `RestRequestIssuer.issuePage` returns `Left` for each
  (guard `Left`, `errorText` `Left`, parse `Left`, `.recover` to `Left("Request failed")`). The design maps every
  `Left` to "none, return page one". Sound.
- Deadline: `RestPagedFetch.fetch` schedules `onDeadline`, which does `result.trySuccess(budgetError)`
  unconditionally (RestPagedFetch.scala:46). `issuePage` bounds only the 2xx body read (`bodyTimeout`). Waiting for
  response headers is bounded by nothing else in this class. See CR2.
- Sink reach: secondaries go through `makeContext.loadSource` and then `loadRowsWithStats` (InProcessPipelineEngine.scala:867).
  The primary, however, is loaded by a direct `engine.loadRowsWithStats(dataSource, dataSourceRepo)` in
  `InProcessExecutionBackend.execute` (InProcessExecutionBackend.scala:55). `SourceSampleService.scala:128` also calls
  `loadRowsWithStats`. `loadRowsWithStats(ds, dataSourceRepo)` has no sink parameter today. See CR5.
- Run outcomes: `PipelineRunExecutor.executeRun` constructs its sinks before the engine call (lines 133-139), and
  `runFuture.transformWith` (after `runAdmitted`) is a single point where success, blocked and failure all settle, for
  dry and real runs. Applying observations there reaches every outcome the spec claims. Sound.
- Run record: `truncatedReadsToJson` and `parseTruncationRecord` (PipelineRunQueries.scala ~155-200) use
  `obj.fields("reads")` with optional siblings. A new optional `pagingStops` key read with a `[]` default is backward
  compatible, and `EmptyTruncationJson` stays parseable. Sound. However, failure paths
  (PipelineRunTerminalWrites.scala:118/203/236, PipelineRunService.scala:242) write `EmptyTruncationJson`, and
  `RunResultResponse` (PipelineProtocol.scala ~285) has no `truncation` record at all. See CR3.
- V151 write path: `updateConfigInternal` uses `ctx.withSystemContext` (privileged pool, RLS bypass). That is right for
  a system-observed status written after an editor-grantee run. V151 is free (latest is V150). `DataSourceRow` / the `*`
  projection and `update` (column-selected update) mean a new nullable column cannot be clobbered by a user PATCH.
  Sound, apart from the guard (CR1).
- `observedAt` guard as specified:
  `WHERE id = ? AND (paging_warning IS NULL OR (paging_warning->>'observedAt')::timestamptz <= ?)`. Clearing writes
  `NULL`, which erases the timestamp. See CR1.
- Signal gate (Decision 3) compared with the owner's recorded Q2 text: the gate is an OR of key presence. An explicit
  `has_more: false` does not veto a present `cursor`/`next` key. See CR4.
- Contracts: `schemas/pipelines/pipeline-run-record.schema.json` `RunTruncationRecord` has `additionalProperties: false`,
  so the planned `pagingStops` schema update is required and is planned. The REST source response is `jsonFormat7` and
  goes to `jsonFormat8` (planned).
- UI targets exist: `features/pipelines/ui/RunHistoryModal.tsx` (truncation badge at :131),
  `features/pipelines/ui/mobile/MobileRunsTab.tsx` (no truncation UI today), `features/sources/ui/SourceListTable.tsx`,
  `features/sources/ui/SourceDetailPanel.tsx`.
- AC coverage: both cases appear in both places (Decisions 1-3, 6, 7, 9). False-positive guards are tasks 4.1/4.2,
  schemas and seam are 4.5/2.6, both themes is 4.8, and a committed red run is 0.1. No AC is left uncovered.

### Verdict: REFUTE

### Change Requests

1. **The `observedAt` guard does not protect the clear direction, so last-written wins after all.**
   (design.md Decision 7, Risks "Concurrent runs"; spec "A write never overwrites a newer `observedAt`")

   Clearing stores `NULL`, so the guard's `paging_warning IS NULL` arm then admits any older observation. The spec's
   own scenario "Warning set then cleared" breaks under the planned fire-and-log write. Run 1 (stopped early) writes
   late. Run 2 (clean) clears first to `NULL`. Run 1's write then passes the `IS NULL` arm and resurrects a stale
   warning. Two overlapping runs (scheduled plus manual, or dry plus real) hit the same race.

   Required:
   - Persist the observation time on a clean read too. Use either a separate `paging_observed_at timestamptz` column
     guarded on by both set and clear, or a jsonb value that keeps `observedAt` with a null reason, with the response
     omitting the warning when the reason is null.
   - Define exactly what `observedAt` is. Prefer the read's own completion instant, captured in `PagingObservation`.
     Settle time is not acceptable, because a slow run that read earlier would win.
   - Add a test to 4.4 in which an older early stop arriving after a newer clean read leaves the warning absent. Add a
     guard-removal mutation for the clear direction to 4.7.

2. **The probe's deadline handling is ambiguous and can unbound the 120 s budget.** (design.md Decision 2; tasks 1.3, 4.1)

   Decision 2 says two things. It says "the loop completes the result with page one before starting the probe's
   budget window". It also says the probe outcome is "folded into `Right(PagedRows(page1, ...))`" and that `onDeadline`
   is guarded so `budgetError` fires "only if not probing". Read the second way, a probe whose server never sends
   headers suppresses the only bound in `RestPagedFetch`. `issuePage` bounds the 2xx body read only. The fetch would
   then wait on Pekko's client idle timeout instead of the total budget, which delays a run that succeeds today.

   Required: state the mechanism unambiguously.
   - While probing, the deadline completes `result` with `Right(PagedRows(page1, truncated = false, pages = 1))` and no
     early stop. It never yields `budgetError` and never does nothing.
   - The probe is not issued unless the deadline has time left.
   - Add a 4.1 test that uses the existing `startTimer` seam and a never-completing probe `issue`. It must prove the
     fetch returns page one, with no early stop and no error, when the timer fires.

3. **The spec and the design disagree on where `pagingStops` appears.**

   - Spec "An early stop is reported on the run record" says the record covers the "live run result and persisted run
     history", one entry "per source that stopped early in that run". `RunResultResponse` has no truncation record,
     and design Non-Goals excludes adding `pagingStops` to it. The proposal also says "Run result ... gain
     `truncation.pagingStops`".
   - Design Decision 6 keeps `EmptyTruncationJson` on failed runs. A run that read a clamped source and then failed
     records `pagingStops: []`, while the source warning is set.

   Required: make proposal, spec and design say one thing. Either:
   - scope the requirement to persisted run history of runs that record truncation (succeeded or blocked), and say
     the live `RunResultResponse` is unchanged; or
   - add the field and the schema. Then state what a failed run's record carries, and test it.

4. **The signal gate lets an explicit "no more pages" signal be overridden.** (design.md Decision 3; spec "signals more pages")

   As specified, `{"has_more": false, "cursor": "abc"}` (a response echoing its current cursor, data fully read) counts
   as "signals more pages". With a misconfigured `cursorPath` it then warns on a source whose data genuinely fits on
   one page. The driver AC calls that a defect, and the owner's Q2 framing was "the same response itself says there is
   more".

   Required:
   - In `signalsMorePages`, a `has_more`/`hasMore` equal to `false` in an inspected object (top level, `links`, `meta`,
     `pagination`) vetoes the key-presence signals. A `Link rel=next` header may still count.
   - Add the case to spec scenarios and to task 4.2 as a no-warn test.

5. **The sink threading does not name the primary read's actual call site.** (design.md Decision 5; task 1.5)

   "Recorded inside `loadRowsWithStats`'s `RestSource` branch" needs a sink parameter on `loadRowsWithStats`, which has
   none today. "Add it to `makeContext` and the `execute` signature" covers secondaries only. The primary is loaded by
   the direct call at InProcessExecutionBackend.scala:55, and `SourceSampleService` (draft-preview sample) calls the
   same method and must not record.

   Required: name all of the following explicitly.
   - The new parameter, optional with no recording by default.
   - Every caller that passes it: `InProcessExecutionBackend.execute` and `makeContext`.
   - The trait change on `PipelineExecutionBackend.execute`, with Spark and `PipelineRunPreview`/`PipelineRunBackfill`
     passing a throwaway sink.
   - That `SourceSampleService` passes none.

   Task 4.3's "primary and join secondary" test then guards both paths.

### Non-blocking notes

- **Red on main must be behavioural, not a compile error.** Tests that construct `PagedRows(..., earlyStop = ...)` or
  read `FetchOutcome.paged` fail to compile on main, which proves nothing. Make the committed red run carry
  behavioural assertions: request count 2 against a stub server, `pagingStops` in the raw run-history JSON, and
  `pagingWarning` in the raw source-list JSON. Keep compile-only reds out of `red-run.txt`.
- The false-positive tests (fits on one page, short final page, no signal, present null) pass on main by construction.
  Label them guards and pair each with the 4.7 mutation that turns it red.
- Do not bump `data_sources.updated_at` when writing `paging_warning`: it is the user-edit time. Say so in Decision 7.
- The fire-and-log write is asynchronous, so 4.4 tests must await or poll the row rather than read it immediately
  after the run returns. Otherwise they are flaky.
- `page` with `pageSize` but no `pageSizeParam`: the server was never told the size. The approved text "when <n> were
  requested" is slightly inaccurate in that case, though the advice is still right. Leave it unless the owner wants
  it changed.
- Multi-root pipelines load roots concurrently (`Future.sequence`), so "primary first" in `pagingStops` holds only if
  the dedupe orders by root position, not by sink arrival. Say which.
- An offset probe against a server that clamps an out-of-range offset to the last rows could false-warn. This is the
  same accepted class as "random order"; it could be listed in Risks.
