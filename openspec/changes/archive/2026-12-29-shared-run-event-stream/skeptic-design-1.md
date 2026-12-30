## Skeptic Report — design gate (round 1, skeptic-design-1.md)

### What I verified (with evidence)
Read at commit 43f1d4a9e, plan files uncommitted. No code was run; every finding is by reading.

- **Current cost and flow match the plan's Context**: `pipelineRunFanout.ts`, `pipelineRunRecord.ts`, `usePanelRunRefresh.ts`, `useDashboardMeta.ts`,
  `useOutputHistory.ts`, `useInsight.ts`. The registry does end every subscriber at a terminal event and has the G4 race (`PipelineRunRegistry.scala`).
- **Scoped tokens are kept out**: `confineScopedToken` allows only a first path segment `hooks`, so both new routes answer 403. The CSRF check covers both POSTs.
- **`Retry-After` is readable cross-origin**: `ApiRoutesServiceWiring.scala:341` exposes it, so D11 can work in production.
- **Session re-check is safe**: `findValidSession` is a pure read with no sliding expiry. The PAT path has a read without `touchLastUsed`.
- **Access predicate**: `findByIdShared` is owner or a named `pipeline` grant of any role. D4 describes it correctly.
- **`succeeded` is published after the rows are stored**, and history is in the same transaction (`RunSucceededWritesChain.scala`), so history's delayed
  retry does not fire on a normal success. The 840 reads for charts add up (360 rows + 360 history + 120 summaries).
- **Handover contract (part1-handover.md section 4)**: one `refs` map keyed by pipeline, lasting entries kept, a 15 s bound. Satisfied by D2 and D4.
- **Dispatch through the real routes (D6)**: the five shapes match `OutputRoutes` and `PipelineRoutes`; `Page.MaxLimit` clamping and 400/404 bodies come along.
- **AC coverage**: every criterion in `ticket.md` has a task. Five have a hole, below.

### Stated selection criterion
none stated as a single criterion. The nearest text is the Goals line: "20 pipelines over HTTP/1.1; under 120 requests a minute for 1, 3 and 10 pipelines
every 5 s; a source change on screen within 10 s then (HEL-2258's promise); access no weaker than today's; HEL-2273's gaps not worse; old page with new
server and the reverse work." The approach itself (one SSE stream, joint fetch) is an owner decision recorded in the ticket.

### Verdict: REFUTE

The architecture is sound. The points below are places where the plan as written does not reach its own numbers or criteria.

### Change Requests

1. **Joined announcements (D9) throw away the Output metadata that D12 relies on.** `fetchOutputMeta` (`state/outputMetaCache.ts`) remembers the GLOBAL
   `currentInvalidationSequence()` at the start and deletes its result from the cache if any invalidation of any pipeline happened meanwhile. `announce()` calls
   `invalidatePipeline(id)` and then that pipeline's listeners, which start the metadata read. When the gate announces A, B and C in one turn, B's and C's
   invalidations drop A's metadata, and C's drops B's. Only the last pipeline's is ever held. So D12's "held metadata read less than 60 s ago" is not
   there for the others and they read again at every announcement: up to 12 a minute per Output instead of 1, against the new requirement "at most
   twice in that minute". A return to the dashboard (HEL-1575) then also reads metadata and rows again. This is rare today, because runs are announced one by one.
   State in D9 that the gate invalidates every waiting pipeline first and only then tells any listener (or make the check per Output). Add a jest case with
   two or more pipelines in one announcement that asserts the metadata of ALL of them is held afterwards.

2. **D12 does not say which held metadata may be marked valid again, and the obvious reading serves settings that a write had invalidated.** A held entry can be stale because of
   `invalidateOutput`, `invalidateAll` or a pipeline edit in this tab, not only because of a run. Setting its generation to the current one after a run revives
   it. The user edits the pipeline (new column), the pipeline runs, they return to the dashboard: the card takes the pre-edit schema, and a mounted card never
   takes the later re-read. Required:
   a. Only an entry that was valid immediately before this run's invalidation may be kept. Add a test: edit, then run, then remount gives a fresh read.
   b. `openspec/specs/panel-data-remount-reuse` says "a successful run of that pipeline observed by the client SHALL invalidate the held metadata and
      rows ... so the next mount fetches fresh data". D12 contradicts it and no delta is planned. Add the delta.
   c. Say how the re-read after 60 s travels. By D10 a read outside the 500 ms after an announcement goes singly, so 10 pipelines with 3 panels send about 30
      extra requests a minute on top of the 30 joint ones. Two such tabs reach 120. Let these re-reads join the next refresh or open a window of their own.

3. **The snapshot can still lose a successful run, which breaks "a dashboard that reconnects catches up on runs it missed".** D3 sends one run per pipeline,
   the newest TERMINAL one by `started_at`.
   a. If a run succeeded while the page had no stream and a failed run or a dry run came after it, the snapshot names the later one. `announce()` tells
      no rows listener about a failed run and nobody about a dry run, so the cards keep the old rows until the next success. An editor's dry run is enough.
   b. Two overlapping runs: the one that started first finishes last, while the page is away. The newest by `started_at` is the one the page already knows.
   This is not one of HEL-2273's G2 to G5, and the ticket now asks for it outright. Send the newest succeeded run (by completion) as well as the
   newest finished one, and state the page's rule for the two. Add backend and jest cases for "succeeded, then failed" and "succeeded, then dry run", and a spec scenario.

4. **The owner's cap is per account; D7 says "per principal and instance".** In this code a principal is not an account: `RateLimitDirective` keys
   `user:<id>` for a session and `pat:<tokenId>` for each access token. With that key, every extra token brings another 1,200 reads and another 2
   requests at a time. The spec delta says "one account". Name the key: the resolved user id for session and token alike, for the budget, for the
   2-at-a-time gate and for the 20 streams. Add a test with one session and one token of the same user sharing the budget.

5. **What happens to a batch that is waiting on 429 is not specified, and one sentence cannot be built as written.** D11: "sent again for as long as a reader is
   there". None of the five read functions takes a signal or reports that its caller has gone, so nothing can know that. Specify:
   a. **Release.** What ends the wait when the user leaves the dashboard, and what ends it at sign-out. Without the second, a batch of the previous user's
      Output ids is sent with the next user's cookie. Task 3.4 needs the session-reset declaration that only 3.3 mentions.
   b. **Growth.** D9 opens the gate after 10 s although the batch is still waiting. Rows are guarded by `inFlightRef`, but history, insight, summary and
      metadata are not: each announcement adds another batch with the same reads. All of them retry, and each retry costs one of the 120 requests. New
      equal reads should join the waiting batch, with at most one batch waiting (or sending) per page. Say so.
   c. **A test** that holds the cap for longer than 10 s with runs going on, and asserts the number of batches, the number of requests, and that the last
      rows shown are the newest.

6. **The load measurement leaves out the expensive read.** C4 decides whether 1,200 a minute is acceptable, but only chart panels are measured. A
   rows read with a filter costs far more: `OutputRowReads.rows` adds a distinct count per `eq`/`in` column that scans every row of the node
   (`distinctValueCountCapped`), a filtered count, a sort over cast JSON, and for a metric every matching cell (`listFieldCells`). None of these has an index.
   "Each viewer's own filters" is an acceptance criterion, so a cross-filtered dashboard is a normal case, and it is the one an abuser would pick. Add a second load
   case: sorted and filtered reads on a large Output, before (120) and after (1,200), under the same stop rule. In that case 2 requests with 3 reads each
   are 6 at once, while each pool has 5 connections, so one account can hold a whole pool. Measure another user's single read meanwhile, and
   lower the numbers at a time if it suffers.

7. **"G2 stays, no wider" is not true as written.** A run's `completed_at` is taken when its writes START (`val now` in `RunSucceededWritesChain`); the rows and
   the event come later. If the cards read the old rows, the run completed just before the page began to watch, and the event went out before the page was
   registered, `ageMs` is larger than the watch time and the run is adopted silently. That exists today, but the page now registers 150 to 500 ms later
   (the settling wait), so more events fall in it. The ticket says these gaps must not get worse. Add a margin of a few seconds to the age rule (cost: at most one
   extra refresh on a page load just after a run), or show another reason why the window does not grow.

### Non-blocking notes
- D8's fallback "after 3 failures in a row" also covers a 429 (the 21st stream, or the general limit used up). It then adds up to 60 requests a minute to an account
  that is already limited. Consider not counting a 429 as a failure and just waiting `Retry-After`.
- After a deploy or a database error every page reopens at the same moment with the same backoff. A little jitter would help; `sessionCheck.ts` already adds some to `Retry-After`.
- A large batch can starve in a token bucket while another tab keeps taking small amounts, because a refusal reserves nothing. The two-tab case is worth one look when measuring.
- D10's 20 ms of quiet may split one refresh in two on a slow phone (metadata and history start at once, rows only after React has rendered). Count joint requests per
  announcement with CPU throttling in 5.8. If a rows batch is a third one in flight, it runs into the 2-at-a-time gate.
- D6 should say that closing the connection stops reads that have not started and gives the place back, as `DraftPreviewRoutes` does. Task 5.2 tests this only for the stream.
- The sr-only update text in `PanelCardBody` is spoken when a run is announced, not when rows arrive. While a refresh is held back, a screen reader hears "updated" and "Updates
  delayed" together. Check the wording in 3.5.
