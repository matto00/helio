## Skeptic Report — design gate (round 2, skeptic-design-2.md)

### What I verified (with evidence)
Read at commit 43f1d4a9e, plan files uncommitted. No code was run; every finding is by reading.

- **D2, registry:** `PipelineRunRegistry.broadcastLocal` ends and removes the whole set at a terminal event, and `subscribe` adds outside the map operation (the G4 race). D2 fixes both.
- **D3, run record:** `RunSucceededWritesChain`: `now` is taken before the writes and used as `completed_at`; `updateRun` (status `succeeded`) is started eagerly beside
  the node writes; the event is published after the whole chain. So a run can have an EARLIER `completed_at` and a LATER event than another run. This matters for change request 1.
- **D4, session re-check:** `findValidSession` and the token lookup are separate from `touchLastUsed` in `AuthDirectives`; a re-check without a write is possible.
- **D6, dispatch:** the five shapes exist in `OutputRoutes`/`PipelineRoutes` as plain GETs, and the general limiter wraps them from outside, so a joint read counts once. Automatic
  refreshes ask for 200 rows (`usePanelData.ts:224,259`, `usePanelSortFilter.ts:200`), "Load more" for 50: the limit of 200 fits.
- **D9 and D12 against `outputMetaCache.ts`:** the global sequence check exists as round 1 described; invalidating every pipeline before telling anyone cures it. `isRetained` (30 s
  after the last card) still limits reuse, so D12 does not make a returning card's metadata older than today's rule plus the 60 s.
- **Handover contract with HEL-2258 (section 4):** met by D2 and D4, with the accepted "within 15 s".
- **AC coverage:** every criterion has a task. Two have a hole, below.

### Stated selection criterion
none stated as a single criterion. The nearest text is the Goals line: "20 pipelines over HTTP/1.1; under 120 requests a minute for 1, 3 and 10 pipelines every 5 s; a source change on screen within
10 s then (HEL-2258's promise); access no weaker than today's; HEL-2273's gaps not worse; old page with new server and the reverse work." The approach (one SSE stream, joint fetch) is an owner decision
recorded in the ticket.

### Prior change requests
Each request is quoted by its own opening statement and required action.

- skeptic-design-1.md #1: "**Joined announcements (D9) throw away the Output metadata that D12 relies on.** ... State in D9 that the gate invalidates every waiting pipeline first and only then tells any listener ... Add a jest
  case with two or more pipelines in one announcement that asserts the metadata of ALL of them is held afterwards." — RESOLVED (D9 "It first invalidates EVERY waiting pipeline and only then tells any listener"; task 5.4 "three pipelines in one announcement keep all metadata")
- skeptic-design-1.md #2a: "Only an entry that was valid immediately before this run's invalidation may be kept. Add a test: edit, then run, then remount gives a fresh read." — RESOLVED (D12; tasks 3.6 and 5.5)
- skeptic-design-1.md #2b: "D12 contradicts it and no delta is planned. Add the delta." — RESOLVED (`specs/panel-data-remount-reuse/spec.md`, with the scenario "Edit, then a run, then remount")
- skeptic-design-1.md #2c: "Say how the re-read after 60 s travels. ... Let these re-reads join the next refresh or open a window of their own." — RESOLVED (D12: with the next refresh, else one page-wide timer opens a window)
- skeptic-design-1.md #3a: "If a run succeeded while the page had no stream and a failed run or a dry run came after it, the snapshot names the later one. ... Send the newest succeeded run (by completion) as well as the newest finished one, and
  state the page's rule for the two." — UNRESOLVED (the server half is done in D3; the page's rule in D8 still drops that success in three reachable cases: change request 1)
- skeptic-design-1.md #3b: "Two overlapping runs: the one that started first finishes last, while the page is away. The newest by `started_at` is the one the page already knows." — UNRESOLVED (same clause: an overlapping success with an earlier `completed_at` and
  a later event is dropped: change request 1, case c)
- skeptic-design-1.md #4: "**The owner's cap is per account; D7 says "per principal and instance".** ... Name the key: the resolved user id for session and token alike, for the budget, for the 2-at-a-time gate and for the 20 streams. Add a test with one session and one token" — RESOLVED (D7; spec scenario; task 5.3)
- skeptic-design-1.md #5a: "**Release.** What ends the wait when the user leaves the dashboard, and what ends it at sign-out." — RESOLVED (D11 "Its life"; task 3.4; spec scenario "Signing out while a refresh waits")
- skeptic-design-1.md #5b: "**Growth.** D9 opens the gate after 10 s although the batch is still waiting. ... New equal reads should join the waiting batch, with at most one batch waiting" — RESOLVED (D9 "the gate stays shut, however long"; D11)
- skeptic-design-1.md #5c: "**A test** that holds the cap for longer than 10 s with runs going on, and asserts the number of batches, the number of requests, and that the last rows shown are the newest." — RESOLVED (task 5.5 "cap held 12 s with runs going on (requests
  counted)"; spec scenario "The cap stays reached while runs go on" covers the other two)
- skeptic-design-1.md #6, the expensive read: "Add a second load case: sorted and filtered reads on a large Output, before (120) and after (1,200), under the same stop rule." — RESOLVED as asked (Measurements, case (b)), but the new surcharge in D7 makes that case
  impossible to run as written: change request 2
- skeptic-design-1.md #6, holding the pool: "one account can hold a whole pool. Measure another user's single read meanwhile, and lower the numbers at a time if it suffers." — RESOLVED (D7: 3 reads at a time over both requests; Measurements: another user's read, median and slowest)
- skeptic-design-1.md #7: "**"G2 stays, no wider" is not true as written.** ... Add a margin of a few seconds to the age rule" — RESOLVED (D8, 3 s; spec delta in `pipeline-run-sse`)

### Criterion drift
Unchanged. The Goals line is word for word what round 1 recorded. The approach is still the owner's.

### Verdict: REFUTE

Most of round 1 is met well. Two points remain; both are small changes to the text.

### Change Requests

1. **D8's rule for the snapshot still loses a missed success.** The clause is: a snapshot run is NEW if it is unknown "and no run the page knows, named beside it, ended later". The snapshot names S (newest succeeded) and F (newest
   finished: failed or dry). If the page knows F but was never told about S, S counts as "not new", is adopted silently, and every later reopen says the same. The cards then keep the old rows until another success. The page can know F without S:
   a. **By the plan's own fallback.** The stream is refused 3 times; S succeeds, then someone's dry run or a failed run F ends; the fallback reads `runs/latest`, which gives only F, and announces F (which tells no rows listener). The stream
      returns with S and F: F is known and later, so S is dropped. This is the reconnect the acceptance criterion is about.
   b. **By a lost cross-instance notice.** S's notice is lost, F's arrives. "Risks" says a missed notice "is found at the next reopen". With this clause it is not.
   c. **By overlap.** `completed_at` is taken before S stores its rows, and its event is sent after (`RunSucceededWritesChain`). A dry run F ends in between; the page gets F's event, then the stream drops, then S's event goes out. In the next snapshot S ended "earlier" than the known F.
   Required: a success the page has neither adopted nor announced must be announced, whatever else is known beside it. The simplest rule drops the clause: on a pipeline the page already knows, an unknown succeeded run is new. The cost is at most one extra refresh when the page's knowledge came
   from `runs/latest` or a warm reload, where only one id is kept. If you want to avoid that too, compare `ageMs` with the time since the page's stream last carried this pipeline. Whatever you choose, state it, and add jest cases for (a) and (c) to 5.4. The spec scenario "A success followed by a failure while the page was away" already
   demands the result; say there that it also holds when the page has learned of the later run by other means.

2. **"Slow reads count more" (D7) changes the owner's number, can break the ticket's main scenario, and makes the load measurement impossible as written.** It is new since round 1.
   a. **The main scenario.** D12's figure for 10 pipelines with 3 charts is 840 reads a minute, "under the cap with room". One extra unit per full 50 ms leaves 360 units for surcharges. If 43 % of the reads take 50 ms or more, the page is over budget all the time and shows "Updates delayed" for good, on the very dashboard the
      ticket is for. A rows read is at least three transactions in a row (Output, count, page), a filtered one more. HEL-2258's measurement notes say that HEL-1435's small-database proxy was about 5 times slower than this desktop: a read of 10 ms here would then cost 2 units there. The plan measures only on
      the desktop, so task 5.8 would pass and production would not.
   b. **Whose time is counted.** "Each full 50 ms a read took" does not say whether waiting for one of the 3 places, or for a connection of the 5-connection pool that another account is holding, counts. If it does, one account's load uses up another's budget.
   c. **Contradiction.** The Measurements section asks for "the full 1,200 joint reads a minute (after)" in case (b), slow filtered reads on 50,000 rows. With the surcharge that case gets a fraction of 1,200, so the owner's question (processor and memory at 1,200 reads a minute) would be answered with fewer reads, and C4's stop rule could never fire on the expensive case.
   d. **Authority.** The owner decided "1,200 reads a minute ... A "read" is what one single request does today, such as one panel's rows or history". A 200 ms read that counts as 5 is a different cap. "Told to the driver" is not that decision.
   Required, one of:
   - **Drop the surcharge** (I would do this first). Three reads at a time already bounds what one account can occupy. Measure cases (a) and (b) at a real 1,200, and let C4 decide with those numbers in hand; if case (b) then breaks the limit, take the measured choice to the owner.
   - **Keep it**, but only with the owner's recorded answer, counting only the time the read itself worked, with a threshold chosen from measured read times and a stated margin for a database 5 times slower, and with the load cases measured with the surcharge switched off as well as on.
   In both cases record the median and the slowest time per read in the 10-pipeline measurement, and correct the table and the `joint-run-reads` requirement to match.

### Non-blocking notes
- D6: a read answered with 503 after 20 s may still be running in the database. Its place among the 3 should be given back when the work ends, not when the line is written, or slow reads can pile up past 3.
- D7: a full bucket allows 1,400 reads in the first minute. The table says so honestly; tell the driver together with the rest, since the owner's words are "1,200 a minute".
- D10: a read the user starts by hand (next page, a changed filter) in the 500 ms after an announcement joins the batch, and waits if the batch is refused. On a live dashboard with a refresh every 2 s that is one click in four. Consider sending reads that a person started singly.
- D3: `latestRunIdsInternalBatch` loads every retained run of the pipelines and picks in Scala. The new batch read runs at every reopen for up to 100 pipelines; let Postgres pick.
- D11: a batch refused by the "2 at a time" gate waits 1 s. With three tabs of one account this is ordinary. The two-tab measurement could record how often it happens.
