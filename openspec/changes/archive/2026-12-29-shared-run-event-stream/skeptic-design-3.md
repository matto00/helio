## Skeptic Report — design gate (round 3, skeptic-design-3.md)

### What I verified (with evidence)
Read at commit 43f1d4a9e, plan files uncommitted. No code was run; every finding is by reading. `openspec validate shared-run-event-stream --strict` passes.

- **Spec deltas:** all 8 modified requirements have the exact header of the live spec, and none drops a live scenario (compared with a script).
- **D8, the new rule for a snapshot run,** against `pipelineRunRecord.ts` and `pipelineRunMemory.ts`: today only one id and the announced runs are remembered; the plan adds the adopted ones.
  With that, a success that was neither adopted nor announced is always announced. The live rule "a run that was only adopted is still announced by its event" stays in the spec and is not touched.
- **First sight:** rows are read before the metadata gives the pipeline id, so a run can end in between; the 3 s margin covers that and `completed_at` being taken at the start of storing
  (`RunSucceededWritesChain`: `now` goes to `writeTerminal`, the event follows the whole chain).
- **D9 and D12,** against `outputMetaCache.ts` and `outputFreshness.ts`: `fetchOutputMeta` drops its result when any invalidation overtakes it, so invalidating every pipeline first is needed and enough.
  The generation is a plain counter per pipeline, so "valid immediately before" can be decided per entry.
- **D10,** against `usePanelData.ts` (lines 219 and 254), `usePanelSortFilter.ts:195` and `PanelCardBody.tsx:250`: these are the only four places that read rows. A run refresh always goes through the `fullReplay` path of `usePanelData`,
  which replays sort, filter and cross-filter, so marking only that path as joinable is possible and complete.
- **D4,** against `AuthDirectives.scala` and `PipelineLookupOps.findByIdShared`: `findValidSession` and `findUserByTokenHash` are separate from `touchLastUsed`; the predicate is owner or a named `pipeline` grant.
- **D3:** `PipelineRunReadOps` has no batch read by `completed_at` yet; retention limits the rows to look through; no migration is needed.
- **HEL-2258 contract (handover section 4):** one `refs` map keyed by pipeline, lasting entries kept, 15 s bound as accepted by the driver.
- **AC coverage:** every criterion in `ticket.md` has a task. `ApiRoutesTree.scala` has 396 lines, as the plan says.

### Stated selection criterion
none stated as a single criterion. The nearest text is the Goals line: "20 pipelines over HTTP/1.1; under 120 requests a minute for 1, 3 and 10 pipelines every 5 s; a source change on screen within
10 s then (HEL-2258's promise); access no weaker than today's; HEL-2273's gaps not worse; old page with new server and the reverse work." The approach (one SSE stream, joint fetch) is an owner decision
recorded in the ticket.

### Prior change requests
Each request is quoted by its own opening statement and required action.

- skeptic-design-1.md #1: "**Joined announcements (D9) throw away the Output metadata that D12 relies on.** ... State in D9 that the gate invalidates every waiting pipeline first and only then tells any listener ... Add a jest
  case with two or more pipelines in one announcement that asserts the metadata of ALL of them is held afterwards." — RESOLVED (D9 "It first invalidates EVERY waiting pipeline and only then tells any listener"; task 5.4 "three pipelines in one announcement keep all metadata")
- skeptic-design-1.md #2a: "Only an entry that was valid immediately before this run's invalidation may be kept. Add a test: edit, then run, then remount gives a fresh read." — RESOLVED (D12; tasks 3.6, 5.5)
- skeptic-design-1.md #2b: "D12 contradicts it and no delta is planned. Add the delta." — RESOLVED (`specs/panel-data-remount-reuse/spec.md`)
- skeptic-design-1.md #2c: "Say how the re-read after 60 s travels. ... Let these re-reads join the next refresh or open a window of their own." — RESOLVED (D12, last sentences)
- skeptic-design-1.md #3a: "If a run succeeded while the page had no stream and a failed run or a dry run came after it, the snapshot names the later one. ... Send the newest succeeded run (by completion) as well as the
  newest finished one, and state the page's rule for the two." — RESOLVED (server: D3; page: D8 "a run is NEW if the page has neither adopted nor announced it ... whatever else it knows")
- skeptic-design-1.md #3b: "Two overlapping runs: the one that started first finishes last, while the page is away. The newest by `started_at` is the one the page already knows." — RESOLVED (D3 chooses by `completed_at`; D8 no longer compares end times)
- skeptic-design-1.md #4: "**The owner's cap is per account; D7 says "per principal and instance".** ... Name the key: the resolved user id for session and token alike, for the budget, for the 2-at-a-time gate and for the 20 streams. Add a test with one session and one token" — RESOLVED (D7; spec scenario; task 5.3)
- skeptic-design-1.md #5a: "**Release.** What ends the wait when the user leaves the dashboard, and what ends it at sign-out." — RESOLVED (D11 "Its life"; tasks 3.4, 5.5; spec scenario)
- skeptic-design-1.md #5b: "**Growth.** D9 opens the gate after 10 s although the batch is still waiting. ... New equal reads should join the waiting batch, with at most one batch waiting" — RESOLVED (D9 "the gate stays shut, however long"; D11)
- skeptic-design-1.md #5c: "**A test** that holds the cap for longer than 10 s with runs going on, and asserts the number of batches, the number of requests, and that the last rows shown are the newest." — RESOLVED (task 5.5; spec scenario "The cap stays reached while runs go on")
- skeptic-design-1.md #6, the expensive read: "Add a second load case: sorted and filtered reads on a large Output, before (120) and after (1,200), under the same stop rule." — RESOLVED (Measurements, case (b); C4 "in either case"; possible again now that the surcharge is gone)
- skeptic-design-1.md #6, holding the pool: "one account can hold a whole pool. Measure another user's single read meanwhile, and lower the numbers at a time if it suffers." — RESOLVED (D7, 3 reads at a time; Measurements, another user's read)
- skeptic-design-1.md #7: "**"G2 stays, no wider" is not true as written.** ... Add a margin of a few seconds to the age rule" — RESOLVED (D8, 3 s; spec delta in `pipeline-run-sse`)
- skeptic-design-2.md #1: "**D8's rule for the snapshot still loses a missed success.** ... Required: a success the page has neither adopted nor announced must be announced, whatever else is known beside it. ... state it, and add jest cases for (a) and (c) to 5.4. The spec scenario ... say there that it also holds
  when the page has learned of the later run by other means." — RESOLVED. Case (a) fallback, (b) lost notice and (c) overlap all follow from the new rule: the clause about end times is gone (D8). Jest: task 5.4 "also when the later run is already known from the fallback or by overlap". Spec: "also when the page has already learned of the later run in another way"
- skeptic-design-2.md #2a (the main scenario), #2b (whose time is counted), #2c (contradiction), #2d (authority): "**"Slow reads count more" (D7) changes the owner's number, can break the ticket's main scenario, and makes the load measurement impossible as written.** ... **Drop the surcharge** (I would do this first)." — RESOLVED, all four: no trace of the
  surcharge is left in design, tasks or specs. A read counts as one; D7 names the 3 at a time as the only bound, and C4 decides with measured numbers at 1,200
- skeptic-design-2.md #2, closing line: "In both cases record the median and the slowest time per read in the 10-pipeline measurement, and correct the table and the `joint-run-reads` requirement to match." — RESOLVED (Measurements "per joint read, median and slowest", in the load cases; note 6 asks for the 10-pipeline case too; table and requirement match D7)

### Criterion drift
Unchanged. The Goals line is word for word what rounds 1 and 2 recorded. The approach is still the owner's.

### Verdict: CONFIRM

The plan can be built. The notes below need no new round; 1 and 2 are corrections of text and best made before the executor starts.

### Non-blocking notes
1. **"Page" promises more than the plan does.** The `panel-run-refresh` delta says a panel refetches "with that viewer's own filters, controls, sort and page", and D10 says the thunk passes the panel's own offset. In the code a refresh always reads page 0 with 200 rows
   (`usePanelData.ts:219`) and `panelsPageCases.ts` then REPLACES the rows, so rows added with "Load more" disappear at every run. That is today's behaviour, so the ticket's word "still" holds, but on a pipeline that runs every 5 s "Load more" is hardly usable. Say in the spec that the refresh
   reads the first 200 rows under the viewer's filters and sort, as today, and tell the driver, so nobody ticks "page still applies" as something new.
   ("Load more" also asks for offset 50 after a first page of 200, `page * pageSize` in `panelPageThunk.ts`, so it appends rows that are already there. Existing bug; mention it to the driver, not for this ticket.)
2. **D10 says a next page "can't be held back by a refused batch". It is.** A waiting refresh keeps `isLoadingMore` true, and that disables the "Load more" button (`TableRenderer`) and `handleLoadMore`. Sort, filter and controls do go through. Correct the sentence, or exempt the button.
3. **When the gate opens after 10 s** although a read is still under way, that card's `refresh()` does nothing (`inFlightRef` in `useRefreshQueue.ts`), so the card misses that run. Today is no better, but the spec scenario "A run finishes while the last refresh is loading" promises a re-read.
   Calling `queueRefresh` in the run path cures it in one word.
4. **"Updates delayed" after a refused STREAM** (D8): D11 ends the words when "a batch succeeds", but there may be no batch then. End them when a stream is accepted.
5. **A snapshot can name a run that is already waiting at the gate** (its event came, the 2 s are not over). It is "not announced" yet, so the 2 s record timer must not announce it a second time after the gate has. Worth a jest case in 5.4.
6. Record the median and slowest joint read in the 10-pipeline measurement as well, not only in the load cases.
