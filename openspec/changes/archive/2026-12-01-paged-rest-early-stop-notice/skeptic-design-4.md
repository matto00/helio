## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed the artifacts as they stand at HEAD 2887d3a79f9abad2d52daae6a4b8d27a454af0f9: ticket.md, proposal.md,
design.md, specs/rest-source-pagination/spec.md and tasks.md, which are uncommitted in the change dir. I checked them
against the live code, against openspec/specs/rest-source-pagination/spec.md and against
openspec/specs/pipeline-run-truncation-reporting/spec.md. The owner answers come from events.jsonl lines 4-5
(escalation.raised / escalation.answered, HEL-1901-1796147269182-d803c6).

### What I verified (with evidence)

**The owner answers are implemented as given**
- Q1 keep-page-one. The spec says "In every case the fetch SHALL return page one's rows only; probe rows are never
  returned". The proposal says "The run keeps page one's rows only". No continued paging appears anywhere.
- Q2 signal-gated, with the owner's key list.
  - Spec signal list: `Link rel=next`, `has_more`/`hasMore` true, and `next`, `next_url`, `nextUrl`, `next_page`,
    `nextPage`, `cursor`, `next_cursor`, `nextCursor`, each with a non-null/false/empty value. They are checked at the
    top level and under `links`/`meta`/`pagination`.
  - That is exactly the key list in the raised question.
  - The added `has_more: false` veto only narrows the warning, which is in the direction of fewer false positives.
  - A present `null`/`""` is a legitimate end (three-state `lookupPath`). The live `valueAt`
    (RestPagination.scala, "absent, null and an empty string are all no value") stays unchanged for `next`.
- Q3 wording and clearing rule.
  - Both message templates in the spec match the approved text, with placeholders substituted.
  - The approved clearing rule is "clears the next time a run reads that source without stopping early". The design
    implements it as: a Clean observation clears; Inconclusive records nothing; a failed read records nothing.

**False positives**
- A source whose data fits on one page: the probe returns 0 rows, so the read is Clean (scenario included).
- A legitimately short final page: detection runs only at `n == 1` after `next` returns `Right(None)`. Live
  `RestPagedFetch.loop` has that exact seam.
- A server that ignores the paging parameter: equal probe rows are treated as Clean.
- A probe failure, a skipped probe or a deadline: Inconclusive, with no warning and no clear.
- The known residual risks are disclosed under Risks: random-order servers, offset clamping, and a bare `cursor` echo.
  The last is accepted per the owner's list.

**Feasibility against the live code (each claim checked)**
- `RestPagination.next` stop conditions match Decision 1's description (RestPagination.scala `next`).
- `RestPagedFetch` has the `startTimer` seam, `onDeadline`, `result.tryComplete` and `issue(req, sameOrigin, bodyTimeout)`.
  - The probingPageOne mechanism is therefore implementable.
  - The loop's later `tryComplete` is a no-op once the deadline has completed `result` with page one.
- `FetchOutcome` (ConnectorDriver.scala:54) and `SourceReadStats` (InProcessPipelineEngine.scala:66) both take
  defaulted extra fields cleanly.
- The paged/non-paged split is at RestApiConnectorDriver.scala:291-296.
- The guard named in task 1.4a exists at RestApiConnectorDriverPaginationSpec.scala:282.
- Threading the sink is feasible:
  - Root loads go through InProcessExecutionBackend.scala:55.
  - Secondaries go through `makeContext.loadSource` (InProcessPipelineEngine.scala:866).
  - The only callers of `backend.execute` are PipelineRunExecutor:272, PipelineRunPreview:198/279 and
    PipelineRunBackfill:130/147. SourceSampleService:128 calls `loadRowsWithStats` directly.
  - These are exactly the sites the design names.
- The settle point `runFuture.transformWith` exists (PipelineRunExecutor). Dry and real runs share it.
- Blocked runs and write-back failures write `EmptyTruncationJson` (PipelineRunTerminalWrites.scala:118/203/236).
  Dry-run success writes `truncatedReadsToJson` (line 165). This matches Decision 6's write sites.
- Changing the `EmptyTruncationJson` literal is safe for existing tests: they compare against the constant, not a
  hard-coded string. The `{"reads":[]}` literals in PipelineRunStepRowCountsRlsSpec read back with `pagingStops`
  absent, which is correct.
- `parseTruncationRecord` (PipelineRunQueries.scala:155) is one whole-record `Try`. The plan to parse `pagingStops` in
  its own `Try` is needed and is stated.
- V151 is free:
  - The latest migration on both 2887d3a79 and origin/main (35977bf25, now including HEL-1010 and HEL-1911) is V150.
  - The design already flags re-checking at merge.
- The UI targets exist: RunHistoryModal, MobileRunsTab, SourceListTable, SourceDetailPanel and the shared
  TruncatedRowCountBadge.
- The `AskSeamSpec` normalisation pattern replaces ids and instants with placeholders, so a byte-for-byte paging
  fixture is achievable even though `observedAt` is volatile.

**No conflict with existing specs**
- pipeline-run-truncation-reporting:
  - Facts are persisted and the message is recomposed on read (the line 164 rule).
  - Old rows read as absent, never `[]` (the line 184 rule).
  - Failed and blocked runs carry `[]`, like `reads: []` (the line 190/222 deliberate simplification).
  - `truncated`, `reads`, `notice` and the MCP surface are untouched.
- rest-source-pagination:
  - The existing exact-request-count scenarios are untouched, because every one has a full page one: "Multi-page
    fetch", the proposal carryover "exactly three requests" with `pageSize: 2` and 2-row pages, and the request-bound
    scenario. The probe only fires on a short, non-empty page one.
  - I found no existing test with a short page one on `page`/`offset` style. I grepped backend tests, e2e and
    helio-mcp for page/offset configs; all use full first pages.
  - The "total time budget" requirement applies to pages. The ADDED text carves the probe out explicitly ("The probe
    is not a page").

**The planned tests can go red on main**
- Each red assertion is behavioural and compiles on main, because it uses only existing APIs:
  - clamp request count 2 against a stub (main makes 1);
  - raw run-history JSON `pagingStops` for both cases (absent on main);
  - raw source-list JSON `pagingWarning` for both cases (absent on main).
- The `RestPaginatedRunSpec` and `RestPagedFetchDeadlineSpec` harnesses exist.
- False-positive tests pass on main by construction. They are labelled as guards and paired with mutations
  (task 4.7).

**Round-3 Change Requests are resolved**
- The contradictory pre-change-rows sentence is gone from the spec.
- A skipped probe is now Inconclusive in both the design and the spec, with a `maxRequests: 1` scenario plus 4.4 and
  4.7 coverage.

### Verdict: CONFIRM

### Non-blocking notes
- **The probe also fires outside pipeline runs.** Detection lives in `RestPagedFetch`, so `PipelineRunPreview`,
  `PipelineRunBackfill` and `SourceSampleService` also send the probe for a short page one. These are paged loads via
  `loadRowsWithStats`. Their discard sink drops the result, but the extra request is still made. The spec says "During
  a pipeline run ... the fetch SHALL issue exactly one probe".
  - Either gate the probe on a real sink (or pass a flag from the driver), or add one line under Risks or Non-goals
    saying those paths also send the advisory probe and ignore it.
  - Either is acceptable. Leaving it unstated invites an evaluator to flag it.
- **Set `probingPageOne` only on the probe path.** Decision 2's mechanism should state that it is never set on a full
  page one that continues paging. Otherwise a deadline during page 2+ would return page one instead of the
  budget error, which breaks the existing budget requirement. A 4.7 mutation for this would make the guard failable.
- **Task 0.1 and Decision 10 disagree in scope.** Task 0.1 says "Write group 4's tests against main". Decision 10
  scopes the committed red run to the backend behavioural assertions. Frontend tests (4.6) against missing types or
  fixtures can only fail to compile or load on main. Say in 0.1 that the red file covers the Decision 10 set.
- **Edge case: a page one already over the row cap reads as Clean.** That needs `pageSize`/`limit` above the cap with
  a clamping server. This read clears a warning while the run reports ordinary truncation. That is acceptable, but
  worth one line in Decision 2's "every other ending is conclusive" list.
