# Changed files (run 1: backend, backend tests, schemas; run 2: the page)

## Backend

- `backend/src/main/scala/com/helio/api/routes/pipelines/PipelineRunSubscribers.scala` — new: the one record of subscribers, keyed by pipeline, all adds and removes through `compute` (D2; closes the subscribe race)
- `backend/src/main/scala/com/helio/api/routes/pipelines/PipelineRunRegistry.scala` — `subscribeMany` (lasting, terminal-only, 256 buffer that fails); single subscriptions as before
- `backend/src/main/scala/com/helio/api/routes/pipelines/DashboardRunEventsRoutes.scala` — new: `POST /api/run-events`, check, register, read, send; 20 per account
- `backend/src/main/scala/com/helio/api/routes/pipelines/DashboardRunEventsStream.scala` — new: frames, the access state of an open stream, heartbeat, reopen, end
- `backend/src/main/scala/com/helio/api/routes/pipelines/JointReadRoutes.scala` — new: `POST /api/run-reads`, dispatch through the real routes, NDJSON, 20 s per read, limits
- `backend/src/main/scala/com/helio/api/routes/pipelines/RunSharingHttp.scala` — new: capped JSON body, 429 with `Retry-After`, release however a streamed answer ends
- `backend/src/main/scala/com/helio/api/routes/pipelines/DashboardRunRouteGroup.scala` — new: mounts both; builds the Output and Pipeline routes for the tree and for joint reads alike
- `backend/src/main/scala/com/helio/api/protocols/pipelines/RunSharingProtocol.scala` — new: the two request bodies, strict parsing
- `backend/src/main/scala/com/helio/api/ApiRoutesTree.scala` — mounts the group (399 lines)
- `backend/src/main/scala/com/helio/api/http/AuthDirectives.scala` — `credentialRecheck` (session or PAT, no last-used write)
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineLookupOps.scala` — `accessibleIds`, one query
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineRunReadOps.scala` — newest succeeded and newest finished run per pipeline, one query
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunService.scala` — delegate for the above
- `backend/src/main/scala/com/helio/services/ratelimit/AccountSlots.scala` — new: N at once per account
- `backend/src/main/scala/com/helio/services/ratelimit/ReadBudget.scala` — new: token bucket, injected clock
- `backend/src/main/scala/com/helio/services/ratelimit/ReadPlaces.scala` — new: 3 reads at work per account

## Contracts

- `schemas/pipelines/run-events-request.schema.json`, `run-events-frame.schema.json`, `run-reads-request.schema.json`, `run-reads-line.schema.json` — new
- `scripts/check-schema-drift/case-classes.mjs` — the frame and line schemas have no case class (a `oneOf`, and another route's bytes); specs validate real output against them

## Tests

- `backend/src/test/scala/com/helio/api/SharedRunApiSpec.scala` — new, whole route tree on RLS: snapshot cases, hidden ids, refusals, byte equality of every read kind, one count of the general limit
- `backend/src/test/scala/com/helio/api/routes/pipelines/DashboardRunEventsAccessSpec.scala` — new: access while open, lifetime, 20 streams
- `backend/src/test/scala/com/helio/api/routes/pipelines/JointReadLimitsSpec.scala` — new: budget, 2 requests, 3 reads, 503, closed connection
- `backend/src/test/scala/com/helio/api/routes/pipelines/PipelineRunRegistrySpec.scala` — the subscribe race and the shared subscription
- `backend/src/test/scala/com/helio/api/routes/pipelines/PipelineRunCrossInstanceSpec.scala` — a shared subscription on another instance

## Frontend (run 2)

- `frontend/src/features/panels/services/runEventStream.ts` — new: the one stream per page (settle, make-before-break, silence, backoff, 100 ids each, `reopen`)
- `frontend/src/features/panels/services/pipelineRunFanout.ts` — on top of it, same public functions; the fallback reads; reads cancelled for an unwatched pipeline
- `frontend/src/features/panels/services/pipelineRunRecord.ts`, `pipelineRunMemory.ts`, `pipelineRunEntry.ts` (new) — snapshot rules, first sight by age, adopted runs remembered
- `frontend/src/features/panels/services/runAnnounceGate.ts` — new: joined announcements (D9)
- `frontend/src/services/runReadBatch.ts`, `runReadErrors.ts`, `readLines.ts` — new: joined reads, 429 repeat (D10, D11)
- `frontend/src/services/updatesDelayed.ts`, `app/dashboardMeta/UpdatesDelayedNotice.tsx`, `RefreshFact.tsx`, `DashboardMetaRow.css` — "Updates delayed"
- `frontend/src/features/panels/state/outputMetaCache.ts`, `columnWatch.ts` (new), `hooks/useOutputMeta.ts` — carry-over, 60 s re-read, changed columns (D12)
- `frontend/src/features/panels/state/panelPageThunk.ts`, `hooks/usePanelData.ts`, `ui/PanelCardBody.tsx`, `ui/PanelCard.tsx`, `ui/grid/MobilePanelStack.tsx`, `ui/grid/story/StoryMemberBody.tsx` — the refresh path's rows read is joinable; a run queues a refresh; the card does not claim "updated" while delayed
- `features/pipelines/services/outputService.ts`, `pipelineService.ts`, `features/panels/history/outputHistoryService.ts`, `outputHistoryCache.ts`, `insight/insightService.ts` — the five read functions go through `runReadGet`
- `frontend/src/shared/session/sessionModuleStateAllowlistApp.ts` — two subscriber sets
- `e2e/hel2269-run-while-stream-opens.spec.ts` — holds `POST /api/run-events`; six pipelines became twenty, every card checked
- `e2e/support/hel2288.ts`, `hel1575-dashboard-tabs.ts` — match the routes the page now uses
- `shared-test-fixtures/run-sharing/`, `runSharing.seam.test.ts`, `SharedRunSeamSpec.scala` — the seam
- `.claude/skills/helio-api-contract/SKILL.md`, `docs/live-draft-preview.md`, `routes/pipelines/README.md` — contracts

## Run 3: opening a dashboard (tasks 3.7, 5.9)

- `frontend/src/services/openingReads.ts` (new) — metadata, summary and history reads of an opening own dashboard in one request; any whole failure sends them singly
- `frontend/src/services/runReadItems.ts` (new) — what both collectors share, moved out of `runReadBatch.ts`
- `frontend/src/services/runReadBatch.ts` — hands a read outside a run window to the opening collector
- `frontend/src/features/panels/state/applyPanelReadScopes.ts` — starts the opening window, only on an own dashboard
- `frontend/src/services/openingReads.test.ts`, `features/panels/state/panelThunks.openingReads.test.ts`, `SharedRunApiSpec.scala` — tests
- `e2e/support/runRecords.ts` (new) — a spec's seeded runs made a minute old; `hel1575-dashboard-tabs.ts` uses it and counts a joined rows read as a rows read
- `e2e/hel1681-refresh-control.spec.ts`, `hel1738-refresh-during-first-load.spec.ts` — "ran no pipeline" no longer matches the two new routes
- `e2e/hel1744-insight-panel-author-and-public-viewer.spec.ts` — counts a joined insight read

## Run 4: the three change requests of `evaluation-1.md`

- `features/panels/services/pipelineRunFanout.ts`, `pipelineRunRecord.ts` — a dropped run asks for a new stream; a queued run is not marked known before it is announced
- `features/panels/hooks/dashboardReads.ts` (new), `ui/grid/PanelGrid.tsx` — joining is asked for: the dashboard's cards (context) and the meta row (by name); `runReadGet` defaults to the single request
- the five read services, `useOutputMeta.ts`, `usePanelRunRefresh.ts`, `useDashboardMeta.ts`, `useInsight.ts`, `useOutputHistory.ts`, `StoryLayout.tsx` — pass `join`
- `state/outputMetaCache.ts`, `history/outputHistoryCache.ts` — a caller that did not ask is never handed a joined read still in flight
- `insight/usePipelineOwnership.ts` — a cancelled read is not remembered
- `services/runReadBatch.ts` — "Updates delayed" goes once no refused batch waits or is being repeated
- `services/pipelineRunMemory.ts` — keeps the newest 8 succeeded and 8 other run ids per pipeline
- tests: `pipelineRunFanout.swap`, `.otherReaders`, `pipelineRunMemory`, `runReadBatch.notice`, `usePipelineOwnership.cancelled`, `PanelGrid.openingJoin`

## Run 5: the change request of `evaluation-2.md`

- `services/runReadBatch.ts`, `runReadItems.ts` — only a re-read after a run (asked in the turn that opened the window, and every joinable rows read) waits out a refused batch; a mount read goes on its own
- `state/outputMetaCache.ts`, `history/outputHistoryCache.ts` — a mount with nothing to show is not handed a read that waits out a refusal
- `insight/useInsight.ts` — the read after a run reopens the window, so it still waits
- `app/dashboardMeta/DashboardMetaFacts.tsx`, `DashboardRefreshLine.tsx`, `DashboardMetaRow.css` — "Updates delayed" shows with no refresh time held
- tests: `runReadBatch.mountRead`, `pipelineRunFanout.mountRead`, `UpdatesDelayedNotice.noFact`; one assertion in `runReadBatch.test.ts` changed (an equal mount read no longer joins the waiting batch)

## Run 6: large reads cost more, and the filter check is remembered (D13)

- `db/migration/V178__node_snapshot_versions.sql` — one version per saved table, RLS forced, granted to `helio_privileged`
- `pipelines/NodeSnapshotVersions.scala` (new), `NodeSnapshotRepository.scala` — the write raises the version first in its transaction; `distinctValueCountCapped` remembers under the mark (version, id of row 0)
- `pipelines/RememberedCounts.scala` (new) — shared counts, bounded at 5,000, failures not kept
- `pipelines/NodeSnapshotSizeOps.scala` (new), `api/routes/pipelines/JointReadPrice.scala` (new) — the price, from the highest `row_index`, only for accessible pipelines
- `JointReadRoutes.scala`, `DashboardRunRouteGroup.scala`, `services/ratelimit/ReadBudget.scala` — weigh after taking the place; a dear request passes a full bucket and is paid back
- `scripts/dev-data/target.cjs`, `selftest/graphs.mjs` — the new table is on the pipeline teardown list
- API contract skill; tests `NodeSnapshotVersionsSpec`, `JointReadPriceSpec`, `JointReadPriceApiSpec`, `JointReadLimitsSpec`, `RlsPolicyGuardSpec`, `FlywayNonSuperuserAssertions`
- merge of `origin/main` (`98de750f1`): the HEL-1744 browser spec takes main's matrix and keeps the joint-read count

## Run 8: the change request of `skeptic-final-1.md` (tests only)

- `DashboardRunEventsOrderSpec.scala` (new, the reviewer's) — a run that finishes while the latest runs are read is on the stream
- `design.md` "For HEL-2258" — item 4 names the right spec files; item 5 names the order spec

## Run 9: the change requests of `skeptic-final-2.md`, and a sweep of D1 to D13 (tests only)

- `NodeSnapshotStepVersionsSpec.scala`, `DashboardRunEventsOpeningSpec.scala` (new, the reviewer's)
- new page tests: `runRefreshWiring.test.tsx`, `readLines.test.ts`, `dashboardReads.test.tsx`; cases added to eight existing test files and to `JointReadLimitsSpec`, `NodeSnapshotVersionsSpec`
- `test-map.md` (new): rule, test, file, and what has no test; `design.md` "For HEL-2258" item 4 names the step tests
- `SharedRunDefaultsSpec.scala` (new) and a row-level-security case in `JointReadPriceApiSpec`
- `measurements.md`: a section added by the driver

## Run 10: the change request of `evaluation-6.md` (tests and notes only)

- `services/runSharing.rules.test.ts`, `JointReadBoundsSpec.scala` (new, the evaluator's); `test-map.md` rows for their rules
- `design.md` "For HEL-2258" item 6 (the driver's); `measurements.md` last section, three wordings

## Run 11: the change request of `skeptic-final-3.md`

- `features/panels/services/runEventStream.ts` — a stream is accepted at its first byte, an opening has 25 s (the only product change)
- `pipelineRunFanout.held.test.ts` (new); `pipelineRunFanout.fallback.test.ts` — one wait of 120 s is now 39 s, short of the silence limit
- `design.md` D8, `specs/panel-run-refresh`, `test-map.md`, `measurements.md` "Held-back streams"

## The old fan-out tests: where each rule lives now

Old titles that did not change are still in the same file and are not listed. `removed-tests.json` is the checked list.

| Old test (file: title)                                                        | The rule now                                                                                     |
| ----------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------ |
| besideStream: all 8 (the comparison read beside a stream)                     | Behaviour removed. The stream sends the record first; "every run once, baseline never back" is in compare, snapshot and scopedRefetch |
| compare: a plain page load tells nobody, with two reads                       | compare: ... with no read beside the stream                                                      |
| compare: a running run is not adopted by either read, so its event tells      | compare: a running run is not in the snapshot, so its event tells                                |
| compare: a refused stream reads once per attempt, and a run found is told     | compare: a run found while the stream is refused is told; fallback: after 3 failures            |
| compare: a reconnect reads once                                               | Behaviour removed (no read beside the stream)                                                    |
| compare: an id known only from a live event is compared with                  | compare: a run known only from a live event is compared with the next snapshot                   |
| compare: not before 500 ms; leaving during the delay                          | Behaviour removed: a stream no longer ends at a run                                              |
| compare: the event tells at once: only the reopening waits                    | compare: the event tells the listeners at once, with no timer advanced                           |
| compare: two pipelines ... each reopened 500 ms later                         | compare: two pipelines whose runs end together are each told once                                |
| compare: a run that ends during the delay is told once                        | compare: a run that ends while there is no stream is told once, from the next snapshot           |
| streamGap: first ever run, the read before the stream found %s                | streamGap: first ever run, when the watching began there was %s                                  |
| test: reconnects after a succeeded event while a listener remains             | Behaviour removed; test: keeps listening after a succeeded event                                 |

New rules are in `pipelineRunFanout.snapshot.test.ts`, `pipelineRunFanout.fallback.test.ts`, `runReadBatch.test.ts`,
`PanelCard.runRefresh.test.tsx`, `outputMetaCache.afterRun.test.ts` and `PanelCard.notOwnedNoRunRequests.test.tsx`.

## Run 12: the change request of `skeptic-final-4.md` and the owner's second point

- `frontend/src/features/panels/services/pipelineRunRecord.ts` — a run that a late first look of the fallback finds is told
- `frontend/src/features/panels/services/runEventStream.ts` — a stream is accepted only at its whole first message

## Every changed file (against main `74798d572`, checked one by one before the squash)

- `.claude/skills/helio-api-contract/SKILL.md`
- `backend/src/main/resources/db/migration/V178__node_snapshot_versions.sql`
- `backend/src/main/scala/com/helio/api/routes/pipelines/JointReadPrice.scala`
- `backend/src/main/scala/com/helio/api/routes/pipelines/README.md`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotSizeOps.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotVersions.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/RememberedCounts.scala`
- `backend/src/test/scala/com/helio/api/JointReadPriceApiSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/pipelines/DashboardRunEventsOpeningSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/pipelines/DashboardRunEventsOrderSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/pipelines/JointReadBoundsSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/pipelines/JointReadPriceSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/pipelines/SharedRunDefaultsSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/pipelines/SharedRunSeamSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/FlywayNonSuperuserAssertions.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/RlsPolicyGuardSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotStepVersionsSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotVersionsSpec.scala`
- `docs/live-draft-preview.md`
- `e2e/hel1681-refresh-control.spec.ts`
- `e2e/hel1738-refresh-during-first-load.spec.ts`
- `e2e/hel1744-insight-panel-author-and-public-viewer.spec.ts`
- `e2e/hel2269-run-while-stream-opens.spec.ts`
- `e2e/support/hel1575-dashboard-tabs.ts`
- `e2e/support/hel2288.ts`
- `e2e/support/runRecords.ts`
- `frontend/src/app/dashboardMeta/DashboardMetaFacts.tsx`
- `frontend/src/app/dashboardMeta/DashboardMetaRow.css`
- `frontend/src/app/dashboardMeta/DashboardMetaRow.scopeSwitch.test.tsx`
- `frontend/src/app/dashboardMeta/DashboardRefreshLine.tsx`
- `frontend/src/app/dashboardMeta/RefreshFact.tsx`
- `frontend/src/app/dashboardMeta/UpdatesDelayedNotice.noFact.test.tsx`
- `frontend/src/app/dashboardMeta/UpdatesDelayedNotice.test.tsx`
- `frontend/src/app/dashboardMeta/UpdatesDelayedNotice.tsx`
- `frontend/src/features/panels/history/outputHistoryCache.test.ts`
- `frontend/src/features/panels/history/outputHistoryCache.ts`
- `frontend/src/features/panels/history/outputHistoryService.ts`
- `frontend/src/features/panels/history/useOutputHistory.ts`
- `frontend/src/features/panels/hooks/dashboardReads.test.tsx`
- `frontend/src/features/panels/hooks/dashboardReads.ts`
- `frontend/src/features/panels/hooks/useDashboardMeta.test.tsx`
- `frontend/src/features/panels/hooks/useDashboardMeta.ts`
- `frontend/src/features/panels/hooks/useOutputMeta.ts`
- `frontend/src/features/panels/hooks/usePanelData.ts`
- `frontend/src/features/panels/hooks/usePanelRunRefresh.test.ts`
- `frontend/src/features/panels/hooks/usePanelRunRefresh.ts`
- `frontend/src/features/panels/insight/insightService.ts`
- `frontend/src/features/panels/insight/useInsight.ts`
- `frontend/src/features/panels/insight/usePipelineOwnership.cancelled.test.tsx`
- `frontend/src/features/panels/insight/usePipelineOwnership.ts`
- `frontend/src/features/panels/services/pipelineRunEntry.ts`
- `frontend/src/features/panels/services/pipelineRunFanout.besideStream.test.ts` (removed)
- `frontend/src/features/panels/services/pipelineRunFanout.cleanEnd.test.ts`
- `frontend/src/features/panels/services/pipelineRunFanout.compare.test.ts`
- `frontend/src/features/panels/services/pipelineRunFanout.fallback.test.ts`
- `frontend/src/features/panels/services/pipelineRunFanout.held.test.ts`
- `frontend/src/features/panels/services/pipelineRunFanout.mountRead.test.tsx`
- `frontend/src/features/panels/services/pipelineRunFanout.origin.test.ts`
- `frontend/src/features/panels/services/pipelineRunFanout.otherReaders.test.ts`
- `frontend/src/features/panels/services/pipelineRunFanout.remount.test.ts`
- `frontend/src/features/panels/services/pipelineRunFanout.scopedRefetch.test.ts`
- `frontend/src/features/panels/services/pipelineRunFanout.snapshot.test.ts`
- `frontend/src/features/panels/services/pipelineRunFanout.streamGap.test.ts`
- `frontend/src/features/panels/services/pipelineRunFanout.swap.test.ts`
- `frontend/src/features/panels/services/pipelineRunFanout.test.ts`
- `frontend/src/features/panels/services/pipelineRunFanout.trailingSlash.test.ts`
- `frontend/src/features/panels/services/pipelineRunMemory.test.ts`
- `frontend/src/features/panels/services/pipelineRunMemory.ts`
- `frontend/src/features/panels/services/runSharing.seam.test.ts`
- `frontend/src/features/panels/state/applyPanelReadScopes.ts`
- `frontend/src/features/panels/state/columnWatch.ts`
- `frontend/src/features/panels/state/outputMetaCache.afterRun.test.ts`
- `frontend/src/features/panels/state/outputMetaCache.ts`
- `frontend/src/features/panels/state/panelPageThunk.ts`
- `frontend/src/features/panels/state/panelThunks.openingReads.test.ts`
- `frontend/src/features/panels/test/pipelineRunFanoutHelpers.ts` (removed)
- `frontend/src/features/panels/test/runServerMock.ts` (removed)
- `frontend/src/features/panels/test/runStreamHarness.ts`
- `frontend/src/features/panels/test/runStreamMock.ts`
- `frontend/src/features/panels/ui/PanelCard.notOwnedNoRunRequests.test.tsx`
- `frontend/src/features/panels/ui/PanelCard.runRefresh.test.tsx`
- `frontend/src/features/panels/ui/PanelCard.tsx`
- `frontend/src/features/panels/ui/PanelCardBody.tsx`
- `frontend/src/features/panels/ui/grid/MobilePanelStack.tsx`
- `frontend/src/features/panels/ui/grid/PanelGrid.openingJoin.test.tsx`
- `frontend/src/features/panels/ui/grid/PanelGrid.tsx`
- `frontend/src/features/panels/ui/grid/story/StoryLayout.tsx`
- `frontend/src/features/panels/ui/grid/story/StoryMemberBody.tsx`
- `frontend/src/features/panels/ui/runRefreshWiring.test.tsx`
- `frontend/src/features/pipelines/services/outputService.ts`
- `frontend/src/features/pipelines/services/pipelineService.ts`
- `frontend/src/services/openingReads.test.ts`
- `frontend/src/services/openingReads.ts`
- `frontend/src/services/readLines.test.ts`
- `frontend/src/services/readLines.ts`
- `frontend/src/services/runReadBatch.mountRead.test.ts`
- `frontend/src/services/runReadBatch.notice.test.ts`
- `frontend/src/services/runReadBatch.origin.test.ts`
- `frontend/src/services/runReadBatch.test.ts`
- `frontend/src/services/runReadBatch.ts`
- `frontend/src/services/runReadErrors.ts`
- `frontend/src/services/runReadItems.ts`
- `frontend/src/services/runSharing.rules.test.ts`
- `frontend/src/services/updatesDelayed.ts`
- `frontend/src/test/runReadsMock.ts`
- `schemas/pipelines/run-events-frame.schema.json`
- `schemas/pipelines/run-events-request.schema.json`
- `schemas/pipelines/run-reads-line.schema.json`
- `schemas/pipelines/run-reads-request.schema.json`
- `scripts/dev-data/selftest/graphs.mjs`
- `scripts/dev-data/target.cjs`
- `shared-test-fixtures/run-sharing/run-events-frames.json`
- `shared-test-fixtures/run-sharing/run-events-request.json`
- `shared-test-fixtures/run-sharing/run-reads-lines.json`
- `shared-test-fixtures/run-sharing/run-reads-request.json`

## Records

- `openspec/changes/shared-run-event-stream/measurements.md` — before and after; C4 applies to case (b)
- `openspec/changes/shared-run-event-stream/red-run/` — raw output of the red runs
