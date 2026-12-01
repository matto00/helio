## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `a0baf7345a58e8bf197907e29d2a0d4ffe6c7537` against the live-resolved base `35977bf253442b2ff7df917942d29461479cc0fd` (the merge-base with origin/main `28216fe87`; V151 is still free on origin/main).
Evidence directory: `/home/matt/Development/helio/.concertino/runs/HEL-1901/evidence/.concertino/scratch/HEL-1901/` (persisted with persist-evidence.sh). No claim here depends on file mtimes.

### Phase 1: Spec Review — FAIL

- All ACs are addressed. Both early stops are recorded on the run record (`truncation.pagingStops`) and as a source warning (`pagingWarning`). False-positive guards exist and are labelled. The schemas changed in the same diff, with a seam spec. The UI was checked in both themes (Phase 3). The red run (`red-run.txt`) shows behavioural failures on main, not compile errors.
- The owner rulings are honoured. Keep-page-one: the probe rows are never returned (`RestPagedFetch.scala` `pageOneEnded`). Detection is signal-gated with the `has_more:false` veto (`RestPagination.signalsMorePages`). The approved wording matches the spec byte for byte (`PagingEarlyStop.message`, pinned by the "use the approved wording" test). Clearing works as ruled: Clean clears, Stopped sets, and Inconclusive records nothing (`InProcessPipelineEngine.scala` RestSource branch).
- `workflow-state.md` CONSTRAINTS is `[]`, so there is nothing further to honour.
- **Issue (planning artifacts out of date).** `design.md` Decision 5 still says `PipelineExecutionBackend.execute` gains a `pagingSink` parameter, that `SparkJobSubmitter` accepts and ignores it, and that preview, backfill and sample "pass none (default discard)". The Risks bullet still says "their discard sink drops the result". The implementation does none of this. The sink rides on `TruncationSink.paging` (`AssertionResult.scala:59`). That is a real recording sink in every `TruncationSink`, including the ones `PipelineRunPreview.scala:194,272` and `PipelineRunBackfill.scala:130,147` construct. Only `PipelineRunExecutor` reads it. `tasks.md` 1.6 records the deviation, but `design.md` is the artifact that must describe the final behaviour. See CR1.

Verdict on the deviation itself: it is behaviourally sound. No path other than `PipelineRunExecutor.applyPagingObservations` calls `applyPagingObservationsInternal`. Grep across `backend/src/main` found one caller, and the only reader of `.paging.observations` is the executor and `PipelineRunSupport.pagingStopFacts`. `SourceSampleService.scala:128` uses `loadRowsWithStats`' default `PagingSink.discard`. `DraftPreviewService` never reads a source. I confirmed it at runtime with a throwaway probe spec, run in a detached scratch worktree that has since been removed:
- a step preview of a clamped root sent the probe but did not set the warning, while a real run of the same pipeline did;
- a step preview of a join with a clamped secondary did not set it;
- a step preview of a now-clean source did not clear an existing warning.

All 3 passed (evidence `eval-preview-probe.txt`). The weakness is that "previews never touch the warning" is now a convention, not a structure: the old design made it the default-discard type. Nothing in the suite pins it. See CR2.

### Phase 2: Code Review — FAIL

Gates, run fresh by me in WORKTREE_PATH at the reviewed HEAD:
- `npm run lint`: exit 0. `npm run format:check`: clean. `npm run typecheck`: exit 0.
- `npm test`: root 948/948 and frontend 11222/11222, with 960 suites, exit 0.
- `npm --prefix frontend run build`: exit 0. `node scripts/check-schema-drift.mjs`: in sync. `npm run check:scala-quality`: clean (soft warnings only). OpenSpec hygiene: clean.
- `sbt testFull`: the full backend suite in 10 shards (`HELIO_TEST_SHARD_COUNT=10`, indexes 0-9, each run fresh, `-J-Xmx3g`, `nice -n 19`). 10,884 succeeded and 0 failed. Five tests were cancelled: the `HELIO_MEASURE=1` opt-in measurements, which is expected. Every HEL-1901 spec and every edited guard spec ran in one of the shards: RestPagingEarlyStopSpec, RestPagingEarlyStopRunSpec, RestPagingWarningSpec, PagingSeamSpec, ResourceTagMigrationSpec, DatasetRowsReaderBehaviorPreservingSpec, RestSourceConstructionSiteSpec, PipelineRunHistorySchemaSpec and RestApiConnectorDriverPaginationSpec.

Claims I was asked to verify:
- **Null parent along the next path counts as a legitimate end** (`RestPagination.lookupPath`, `case JsNull => EmptyValue` on an intermediate segment). Accepted. The spec defines "missing" as "the key or a parent along the path does not exist". A parent present with value `null` exists, and it says "no more" the same way the existing `valueAt` (used by `next`) already treats it. Treating it as missing would add a false-positive surface, which the driver ruled is a defect. It is pinned by the `lookupPath` test (`"n.b"` gives EmptyValue). The spec delta does not name the null-parent case explicitly; see Suggestions.
- **`shared-test-fixtures/pipeline-run/run-history-response.json` with `pagingStops: []` added.** This is a genuine contract change, not a fixture edited to pass. `PipelineRunHistorySchemaSpec` seeds its runs with `PipelineRunService.EmptyTruncationJson`. Design Decision 6 deliberately grew that to `{"primaryAvailableRowCount":null,"reads":[],"pagingStops":[]}`. The spec serialises the real route's body and compares it to the file; the file is regenerated only with `HEL1815_WRITE_FIXTURE`. The three terminal records gain `[]` and the queued record gains nothing, which is exactly what the route writes.
- **Flyway-pinned specs.** ResourceTagMigrationSpec (pinned to V93) and DatasetRowsReaderBehaviorPreservingSpec (pinned to V118) each add V151's two nullable columns with a bare `ALTER TABLE`. This follows the existing in-file precedent for `inferred_schema`. Neither spec's assertions changed, so neither guard is weakened.
- **RestSourceConstructionSiteSpec was NOT edited.** The orchestrator's claim that it was is incorrect. The executor kept the exact excluded rehydration text and added `.copy(pagingWarning = ...)` on the next line (`DataSourceRepository.scala:76-77`). The guard and its named exclusion are intact.
- **Mirror mutation ("a stale early stop resurrects a cleared warning"), now run.** In the throwaway worktree I changed the guard to `(${facts}::jsonb IS NOT NULL OR paging_observed_at IS NULL OR paging_observed_at < $at)`, so a set skips the observation-time guard and only a clear stays guarded. `RestPagingWarningSpec` then had 14 passing and 1 failing test, the failure being "GUARD: not resurrect a warning cleared by a newer clean observation" (evidence `eval-mut-mirror.txt`). The guard is failable.

Other review:
- Probe robustness: `RestRequestIssuer.issue` recovers every failure to `Left` (`RestRequestIssuer.scala:91`), so an advisory probe cannot fail the fetch. The deadline completes with page one through `probingPageOne`.
- `applyPagingObservationsInternal` guards set and clear alike on `paging_observed_at`. It is restricted to `source_type = 'rest_api'`, runs on the privileged pool and does not touch `updated_at`. `domainToRow` is used only for insert, so no whole-row update wipes the warning.
- `parsePagingStops` degrades on its own; a malformed value gives absent. I confirmed this live: a seeded `"pagingStops":"garbage"` row read back with the field absent and the rest of the truncation record intact.
- **Issue (DRY, inaccurate comment).** `TruncatedRowCountBadge.tsx:12-13` says "`TruncatedRowCountBadge` and the paged-read early-stop badge are both this [`WarningBadge`]". `TruncatedRowCountBadge` (lines 31-50) still hand-rolls the same `<span className="truncated-row-count-badge" role="img" aria-label title>`, so the comment is false and the markup is duplicated. See CR3.

### Phase 3: UI Review — PASS

The servers ran on 7333/10240 via start-servers.sh, from this worktree, freshly started, and were stopped afterwards with stop-servers.sh. Loopback egress is blocked in dev (`ContentSourceSupport.isBlockedAddress`, no override), so a live clamped run cannot be driven through the UI. I seeded the lane DB with the exact facts the backend writes and read them back through the real routes. The real-run path is covered by the backend run, warning and seam specs above.
- Sources list: a "⚠ Stopped early" badge appears on both warned sources, with the server message as the accessible name, and nothing on the clean source. Checked in dark and light (`sources-list-dark-1440.png`, `sources-list-light.png`) and at 768 and 375. The narrow table crowding at 375 already existed and is not caused by this change.
- Source detail: the warning surface shows the badge, the full message and "Checked N ago". Checked in dark (clamp) and light (missing path) (`source-detail-dark.png`, `source-detail-light.png`).
- Run history modal: one line per stop, the two-stop run rendered correctly, and nothing appears for `[]`, an absent field or a malformed value. Checked in dark and light, and at 375 (`run-history-dark.png`, `run-history-light.png`, `run-history-light-375.png`). `MobileRunsTab` renders the same `RunHistoryList` (`MobileRunsTab.tsx:7,16`).
- Tokens only: `--space-*`, `--text-xs`, `--app-warning-surface`, `--app-radius-sm` and `--app-text*`, all defined in `theme.css`. Icon plus text, never colour alone.
- Console: no errors from this feature. The 404 on `/schedule` (no schedule exists) and the 500 on `/sample` come from the seeded source's nonexistent connector, which is a seed artifact unrelated to this diff.

### Overall: FAIL

### Change Requests
1. **Update `openspec/changes/paged-rest-early-stop-notice/design.md` to the implemented mechanism.**
   - In Decision 5, replace the `PipelineExecutionBackend.execute ... pagingSink` / `SparkJobSubmitter accepts and ignores it` / "pass none (default discard)" bullets. Say instead that the `PagingSink` is carried as `TruncationSink.paging`. Every `TruncationSink` records, and only `PipelineRunExecutor` reads its observations and applies them. Previews and backfill record into a sink nobody reads. `/sample` uses `loadRowsWithStats`' default `PagingSink.discard`.
   - Fix the Risks bullet "their discard sink drops the result" in the same way.
   - Add the mirror-mutation result from this report to `mutations.md`: the guard only on the clear side turned "not resurrect a warning cleared by a newer clean observation" red. That replaces its "not run separately" note.
2. **Pin the spec's "previews, backfill and source samples excluded" with a test**, because the deviation turned it from a structural default into a convention. Add a case to `RestPagingWarningSpec` (or a sibling spec on `PagingRunHarness`) that:
   - (a) runs `service.previewStep` on a clamped root's step and asserts that the probe was sent (`requestsTo("/clamp")` has size 2) but `withWarning(sourceJsonSettled(ds))` is false;
   - (b) on the same source, runs a real run and asserts the warning appears, as a positive control;
   - (c) on a `/toggle` source that carries a warning, runs a step preview after `toggleClamps.set(false)` and asserts the warning is still present.

   I ran exactly this as a throwaway probe and it passes on HEAD. Pair it with a mutation that makes it red: apply observations from the preview's sink in `PipelineRunPreview`.
3. **`frontend/src/features/pipelines/ui/TruncatedRowCountBadge.tsx:31-50`.** Make `TruncatedRowCountBadge` render `<WarningBadge text="⚠ Partial" label={TRUNCATED_ROW_COUNT_LABEL} />`, keeping the existing comment about the margin. That makes the comment at lines 12-13 true and removes the duplicated span. The rendered output is identical (same class, role, aria-label, title and text), so existing tests must stay green unchanged.

### Non-blocking Suggestions
- Spec delta, requirement 2: name the null-parent case explicitly ("a present `null` value, or a `null` object along the path, is a legitimate end"), so the behaviour pinned by `lookupPath` is in the contract.
- `RunHistoryModal.tsx:155`: the `key={`${stop.dataSourceName}-${stop.reason}`}` key would collide for two distinct sources that share a name and a reason. Use the array index or name-reason-index.
- `PagingStoppedEarlyBadge` lives under `features/pipelines/ui/` and is imported by `features/sources/ui/`. If a third consumer appears, consider moving `WarningBadge` to `shared/ui/`.
- Follow-up candidates (report only, do not file): helio-mcp relay of `pagingStops` and `pagingWarning`, already listed in the proposal as deferred while HEL-1911 is in flight.
