## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 2887d3a79f9abad2d52daae6a4b8d27a454af0f9. The change dir is untracked, so I read the artifacts from disk.
I treated the owner answers Q1 to Q3 as settled (events.jsonl lines 4-5, read verbatim): keep-page-one, signal-gated,
and "it clears the next time a run reads that source without stopping early".

### What I verified (with evidence)

- **Round-1 CRs.** I re-judged these from the code rather than ticking them off.
  - The observed-at guard now covers set and clear. It uses a separate `paging_observed_at` column, captured at fetch
    completion (Decision 7), and the 4.4 stale-set test is planned. This is sound.
  - Probe-deadline mechanism (Decision 2). `onDeadline` (RestPagedFetch.scala:46) can complete `result` with page one
    when `probingPageOne` is set, and the loop's later `result.tryComplete` (line 93) is then a no-op. This is sound.
  - The signal gate's `has_more:false` veto is now specified. Sink threading names the real primary call site
    (InProcessExecutionBackend.scala:55), `makeContext.loadSource` (InProcessPipelineEngine.scala:867) and
    `SourceSampleService.scala:128`. Other `executeTree` callers (DraftPreviewService:188) are covered by the default.
- **Stop logic.** RestPagination.scala:201-206 ends `page` only when `pageSize` is set and the page is short, so
  "page with pageSize set" is the right precondition. `valueAt` (210-219) folds absent, null and "" together, so the
  three-state `lookupPath` is needed and is planned.
- **The cap path returns before `next`** (RestPagedFetch.scala:75). A page one over the cap is never probed. Sound.
- **Probe false-positive analysis.**
  - Fits-on-one-page: page 2, or offset = rows received, returns empty.
  - Server ignores the paging parameter: the probe returns the same rows, which the design treats as no early stop.
  - Short final page after full pages: no check, because detection is gated on `n == 1`.
  - None of these warn.
- **Run outcomes vs persistence.** `onBlockedRun` (PipelineRunTerminalWrites.scala:222-236, called from
  PipelineRunExecutor.scala:412) takes no truncation reads and writes `EmptyTruncationJson`. Only
  `onDryRunSuccess` (TerminalWrites:165) and the succeeded write (PipelineRunSucceededWrites.scala:259) call
  `truncatedReadsToJson`. See CR1.
- **Engine REST branch** (InProcessPipelineEngine.scala:813-831). Every REST read goes through `connector.fetch`. With
  no `pagination`, the driver takes the non-paged branch (RestApiConnectorDriver.scala:293-297), so under Decision 4 it
  is `paged = false`, records no observation, and can never clear a warning. See CR2.
- **Existing spec `openspec/specs/pipeline-run-truncation-reporting/spec.md`.**
  - Lines 164-166 say a persisted run SHALL NOT store a pre-rendered notice string. The notice is recomposed on read
    by the single composer.
  - Lines 184-190 say a pre-capability row is "not recorded", distinct from "complete".
  - `pagingStops` lives in that same `truncated_reads` object. See CR4.
- **Red-on-main coverage.** Tasks 4.3 (run history) and 4.4 (source warning) name only the clamp case. The path case
  appears only in 4.2, which tests new pure functions and so fails on main only as a compile error. See CR3.
- **Contracts.**
  - `RunTruncationRecord` has `additionalProperties: false` (pipeline-run-record.schema.json:72-91), so the schema
    edit is required. It is planned.
  - helio-mcp's `contextDetailsSeam.test.ts` loads that schema only for the `AssertionSummary` `$ref`, so a required
    `pagingStops` does not reach helio-mcp, which is HEL-1911's area.
  - `RestSourceResponse` is `jsonFormat7` (DataSourceProtocol:680), and the planned `jsonFormat8` is right.
- **Run-level infrastructure.** `RestPaginatedRunSpec.scala` and `RestPagedFetchDeadlineSpec.scala` already exist, so
  stub-server request counts and the `startTimer` seam are available for behavioural reds.
- **Migrations.** V151 is free: the latest is V150, and no sibling worktree has a V151 today.
- **UI targets.** `RunHistoryModal.tsx` (truncation badge at :131), `mobile/MobileRunsTab.tsx`, `SourceListTable.tsx`
  and `SourceDetailPanel.tsx` all exist.

### Verdict: REFUTE

### Change Requests

1. **Blocked runs: the artifacts promise behaviour the named code path does not have, and leave the choice open.**
   - Design Decision 6 says `pagingStops` is "Written by the paths that already persist `truncatedReads` (succeeded,
     blocked and dry-run success)". The spec says the same ("succeeded, blocked, dry run").
   - In fact a blocked run is persisted as `failed` with `EmptyTruncationJson` (PipelineRunTerminalWrites.scala:233-236).
     It never persists `truncatedReads`.
   - An implementer can read this two ways: thread `pagingStops` into `onBlockedRun`, or treat blocked like failed.

   Required: pick one and say it in design, spec and tasks.
   - Recommended: blocked is like failed (`pagingStops: []`, same as its `reads: []`), with the early stop visible on
     the source warning. This keeps HEL-873's existing blocked-run rule.
   - If you choose to write it on blocked runs instead, name the `onBlockedRun` signature change and add a 4.3 test
     for it.

2. **Stale or flickering source warning: "a clean read" is defined wrongly in two directions.** (Decision 4 `paged`,
   Decision 7, spec "An early stop is a warning on the source's status".) The owner approved "clears the next time a
   run reads that source without stopping early".
   - (a) **Stuck warning.** A user acts on a warning by removing `pagination` (or by editing the source so the next
     read takes the non-paged branch). Every later read is then `paged = false` and records no observation. The
     warning ("Paging stopped after page 1...") then stays on that source permanently, and no run can clear it. This
     contradicts the approved clearing rule.
     Required: record an observation (a clear) for every successful REST-source read in a recording run, not only for
     paged reads. Alternatively, clear the warning when a config write changes or removes `pagination`. State which,
     and add a 4.4 test: warning set, pagination removed, a run, then the warning is absent.
   - (b) **Inconclusive probe clears a valid warning.** Page one is short and the probe fails (404, 429 — HEL-1013
     never retries a 429 — transport error, or the deadline).
     - Decision 2 maps that read to "no early stop", and `paged = true`, so it clears an existing warning.
     - That run also returned only page one, for the same suspected reason, so this is not a read "without stopping
       early". It is unknown.
     - The result is a warning that disappears for exactly the runs where the server misbehaved.
     Required: an inconclusive probe makes no observation and leaves the warning unchanged. This can be a third
     outcome on the carrier, e.g. `pagingCheck: Clean | Stopped | Inconclusive`. Add a 4.4 test: warning set, a run
     whose probe 404s, then the warning is still present.

3. **The path case (`next_path_missing`) has no end-to-end test and no behavioural red on main.**
   - Task 4.3 says "primary and join secondary clamp appear in run-history `pagingStops`". Task 4.4's tests are not
     tied to a case and read as clamp-only.
   - The path case's only tests are in 4.2. They call `earlyStopCheck`/`signalsMorePages`, which do not exist on main,
     so their red is a compile error. Decision 10 forbids that as red evidence.
   - The ticket requires "Both cases produce the notice in both places" and a red run on main.

   Required:
   - Add a run-level path-case test: a cursor or next_url source with a misconfigured path and a more-pages signal,
     run through `RestPaginatedRunSpec`-style stub serving. It asserts the `next_path_missing` entry in raw
     run-history JSON and `pagingWarning` (reason `next_path_missing`) in the raw source-list JSON.
   - Include it in the committed behavioural `red-run.txt`.

4. **The persisted shape conflicts with the existing `pipeline-run-truncation-reporting` requirements, and the
   artifacts do not address it.**
   - **Pre-rendered string.** `pagingStops` goes into the same `truncated_reads` object, and the spec entry carries
     `message`. pipeline-run-truncation-reporting/spec.md:164-166 forbids storing a pre-rendered notice string there:
     the notice is recomposed on read by the one composer, so persisted and live text cannot drift. Decision 6 does
     not say whether `message` is persisted.
     Required: persist only the structured facts (`dataSourceId`/`dataSourceName`, `reason`, `rowsRead`,
     `requestedPageSize`, `returnedPageSize`, `path`) and recompose `message` on read in `parseTruncationRecord` via
     `PagingEarlyStop`'s single composer. Say so in Decision 6.
     Do the same for `paging_warning` jsonb: store `reason` plus the facts, not `message`, and compose `message` in
     the response. Otherwise an owner-approved wording change leaves old warnings in the old text.
   - **Old rows.** A row written before this change reads back as `pagingStops: []`, which claims "no early stop" for
     a run where detection did not exist. Lines 184-190 of the same spec forbid exactly that collapse of "not
     recorded" into "complete" for truncation facts.
     Required: either make `pagingStops` absent for a pre-change row (not recorded; optional in the schema; the UI
     renders nothing), or state in design.md why `[]` is acceptable for this field and add a MODIFIED delta to
     `pipeline-run-truncation-reporting` that records the exception. Do not leave the conflict silent.

### Non-blocking notes

- **Mutation pairing is incomplete against Decision 10's "each guard paired".** Task 4.7 has no mutation for:
  - the present-null guard (fold null into absent in `lookupPath`);
  - the probe-404 and never-answering-probe guards (treat a probe `Left` or timeout as a clamp);
  - the `maxRequests: 1` guard (probe regardless).

  Add them, or label those tests as unpaired.
- **Deadline ordering.** Set `probingPageOne` before the `deadline.timeLeft > 0` check and the probe `issue`, not
  after. Otherwise there is a narrow window where the timer fires between page one's success and the flag being set,
  and the fetch yields `budgetError`. Today's code has a similar race, but the design should not widen it.
- **Late observations are lost.** `Future.sequence` over roots fails fast, so a sibling read that completes after the
  run settles records into the sink after `applyPagingObservationsInternal` has run, and that observation is dropped.
  This is acceptable, but say so.
- **Proposal Impact** still lists "any run-result schema carrying `truncatedReads`", while the design leaves
  `RunResultResponse` unchanged. Drop that line.
- **V151 is free today.** Re-check at merge: sibling lanes (HEL-1010, HEL-547) may also add migrations.
- For the UI (3.3): use the existing shared warning/badge treatment, as with the HEL-873 `TruncatedRowCountBadge`,
  rather than a one-off chip. This will be judged at the final gate in both themes.
