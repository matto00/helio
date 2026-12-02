## Skeptic Report — design gate (round 3, skeptic-design-3.md)

I reviewed at HEAD 2887d3a79f9abad2d52daae6a4b8d27a454af0f9. The change dir is untracked, so I read the artifacts from
disk. I treated the owner answers as settled. They are in `.concertino/runs/HEL-1901/events.jsonl` (escalation.answered,
2026-12-01): keep-page-one, signal-gated, and the wording plus clearing rule approved. I judged the artifacts afresh
against the code. I did not use round 2's change requests as a checklist.

### What I verified (with evidence)

- **Stop logic and the need for three-state lookup.**
  - In `RestPagination.scala:201-206`, `page` ends only on `rowCount == 0 || pageSize.exists(rowCount < _)` and `offset`
    ends on `rowCount < limit`. So "page with pageSize set" or "offset" is the right precondition for a clamp.
  - `valueAt` (210-219) folds absent, null and "" into one result, so the planned `lookupPath` is required.
- **Loop seams.** `RestPagedFetch.scala`:
  - The cap path returns before `next` (line 75), so a page one over the cap is never probed.
  - `next == Right(None)` at line 79 is the single place for the `n == 1` check.
  - `onDeadline` (46) completes `result` via `trySuccess`, and the loop's later `tryComplete` (93) becomes a no-op. The
    `probingPageOne` mechanism in Decision 2 works on that basis.
  - Page one completing after the deadline still hits `Right(_) if overdue => budgetError` (68) before page one is
    "accepted". So the existing "deadline passes during the final page" scenario is preserved.
- **False-positive analysis (Q1/Q2).**
  - Data that fits on one page: the probe's page 2, or `offset = rows received`, comes back empty.
  - A server that ignores the paging parameter returns equal rows, which is treated as Clean.
  - A short final page after full pages is never checked, because the check runs only at `n == 1`.
  - A present null or "" is a legitimate end.
  - `has_more:false` vetoes.
  - None of these warn. The remaining residual classes are disclosed as accepted risks: random order, and an offset
    clamped to the last rows.
- **Engine and sink threading.**
  - `InProcessExecutionBackend.scala:55` holds the root loads. `InProcessPipelineEngine.scala:867` (`makeContext.loadSource`)
    holds the secondaries. The REST branch is at 813-831.
  - Callers of `backend.execute`:
    - `PipelineRunExecutor:272` is the only one that should record.
    - `PipelineRunPreview:198,279` and `PipelineRunBackfill:130,147` take the default discard.
    - `SourceSampleService:128` calls `loadRowsWithStats` directly and takes the default.
  - `SparkJobSubmitter` implements the trait (line 30).
  - Decision 5 covers all of these.
- **Clearing on a read without `pagination`.** `RestApiConnectorDriver.fetch` (290-297) has a non-paged branch,
  including the `fetchOverride` case. Decision 4 sets `Some(Clean)` there, which implements the approved clearing rule
  after a user removes `pagination`.
- **Persistence.**
  - `onBlockedRun` (TerminalWrites:222-236) and the failure paths write `EmptyTruncationJson` (PipelineRunService:335).
  - Only `onDryRunSuccess` (165) and `PipelineRunSucceededWrites:259` call `truncatedReadsToJson`. Decision 6 matches.
  - `EmptyTruncationJson` is also used by `OrphanedRunReaper:29` and the Spark-rejection path (PipelineRunService:242).
    Those rows gain `[]` too, which is consistent with their `reads: []`.
- **Source write.**
  - `updateConfigInternal` (DataSourceRepository:387-390) is a working precedent for a privileged-pool projection
    update.
  - Every `data_sources` update is a column projection, never a full-row `*` update, so no write path can clobber the
    new columns.
  - The only triggers on `data_sources` are `AFTER DELETE` and `BEFORE TRUNCATE` (V128:89-95, V132:212-215). An
    `UPDATE` of the paging columns fires nothing.
  - V151 is free: the latest migration is V150.
- **Contracts.**
  - `RunTruncationRecord` is `additionalProperties: false` (pipeline-run-record.schema.json:72-91). The REST subtype of
    data-source.schema.json is also closed (205). So both schema edits are required, and both are planned.
- **Existing specs.**
  - pipeline-run-truncation-reporting:164 says no pre-rendered string is persisted. This is honoured: facts only, and
    the message is composed on read.
  - Its 184-190 say "not recorded" must not collapse into complete. design.md Decision 6 honours this, but the delta
    spec does not (CR1).
  - rest-source-pagination "Paging has a total time budget": see the non-blocking note.
- **Red on main is achievable behaviourally.**
  - On main, the stub request count is 1, not 2.
  - Raw run-history JSON and raw source-list JSON have no `pagingStops` or `pagingWarning` key.
  - Both the clamp and `next_path_missing` cases are planned as real runs (4.3, 4.4, Decision 10).
  - `RestPaginatedRunSpec`, `RestPagedFetchDeadlineSpec` (the `startTimer` seam) and `AskSeamSpec` exist to model on.
  - `pagingStops`, `pagingWarning` and "Stopped early" have zero hits on main.
- **UI targets exist:**
  - `RunHistoryModal.tsx`
  - `mobile/MobileRunsTab.tsx`
  - `SourceListTable.tsx`
  - `SourceDetailPanel.tsx`
  - `TruncatedRowCountBadge.tsx`, already shared by four surfaces

### Verdict: REFUTE

Both change requests are small text fixes. The design itself is sound.

### Change Requests

1. **The delta spec contradicts itself, and design.md, on pre-change rows.** In
   `specs/rest-source-pagination/spec.md`, requirement "An early stop is reported on the run record":
   - Line 82 says: "A record written before this change has no `pagingStops` (not recorded), never `[]`."
   - Line 86-87 says: "A persisted record written before this change reads back with `pagingStops: []`."

   The second sentence is a leftover from before round 2. It also contradicts design Decision 6, task 4.3 ("old row
   absent") and pipeline-run-truncation-reporting:184-190. This spec is the contract that gets archived into
   `openspec/specs/`, so an implementer or evaluator could follow either sentence.
   Required: delete the line 86-87 sentence.

2. **The outcome is undefined when page one is short but the probe is not issued.** This decides whether a warning gets
   cleared. Design Decision 2 and the spec issue the probe only when `maxRequests >= 2` and time is left. They say what
   happens when a probe fails (Inconclusive), but not what `PagingCheck` a short, non-empty page one gets when the
   probe is skipped:
   - with `maxRequests: 1`;
   - with no time left.

   Two readings are possible:
   - "Clean" (no early stop recorded). This clears an existing warning on a read that, like a failed probe, could not
     tell.
   - "Inconclusive". This leaves the warning in place.

   Task 4.1 only says maxRequests 1 "do not [warn]", and the 4.7 mutation "probe at maxRequests 1" does not pin down
   the clear side. Under the approved rule ("clears the next time a run reads that source without stopping early"), a
   short page one that was never probed is unknown, not clean.

   Required:
   - State the check for every page-one termination in Decision 2 and the spec:
     - short, non-empty, probe skipped → Inconclusive (recommended);
     - empty page one, a full page one that continued, a cap stop, or any read reaching page 2 → Clean.
   - Add a 4.4 case: a warning is set, the source's `maxRequests` is set to 1, a run returns a short page one, and the
     warning is still present.

### Non-blocking notes

- **A bare `cursor` key as a more-pages signal is the weakest member of the signal set.** Some APIs echo the current
  position as `cursor`, not the next one. Such a single-page source, with a correctly configured path that the API omits
  at the end, would false-warn. Consider limiting the key-presence signal to next-named keys (`next*`, `next_cursor`,
  `nextCursor`) plus `has_more`/`hasMore: true`. If you keep `cursor`, list it under Risks.
- **An existing GUARD test will need editing.** `RestApiConnectorDriverPaginationSpec.scala:282` asserts
  `out shouldBe FetchOutcome(out.rows, truncated = false, availableRowCount = Some(2L))` for the no-config branch.
  Decision 4's `pagingCheck = Some(Clean)` breaks that case-class equality.
  - Name this expected edit in tasks.md. Otherwise the evaluator may read it as a fixture-changed-to-pass symptom.
  - The behavioural claim in rest-source-pagination "A source with no paging config is unchanged" (one request,
    identical rows and truncation fields) still holds.
- **Isolate the `pagingStops` parse.** `parseTruncationRecord` (PipelineRunQueries) wraps the whole decode in one
  `Try`, and any failure degrades the entire record to "not recorded". Parse `pagingStops` in its own `Try`, degrading
  to absent with a log line, so a malformed paging entry never erases the run's existing truncation facts.
- **Clarify the time-budget requirement.** rest-source-pagination "Paging has a total time budget" says a paged fetch
  fails if "all of its pages have not completed" by the deadline. The new requirement makes an outstanding probe
  succeed with page one instead.
  - The ADDED text carves this out, but a one-line MODIFIED clarification would keep the archived spec free of tension:
    the probe is not a page, and the budget-failure rule applies to pages only.
- **Decide `dataSourceId` on the wire.** The spec lists the `PagingStopResponse` entry fields without `dataSourceId`.
  Design persists it for de-duplication. State whether it appears on the wire, so the schema and the seam fixture agree.
- **Write volume.** Every REST read in every run now writes its `data_sources` row, because clean observations store
  `paging_observed_at`. That is one privileged-pool UPDATE per REST source per scheduled run. This is acceptable, but
  say so under Risks.
- **Probe deadline edge.** Keep the `probingPageOne` set strictly before the `timeLeft` check and the probe `issue`, as
  Decision 2 already says. The 4.1 never-answering-probe test via `startTimer` is the right proof.
