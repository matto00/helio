## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Scope: the revised D13 (owner decision of 2026-12-29), its scenarios in `joint-run-reads`, tasks 2.9 to 2.11 and 5.10 to 5.12, V178. The other decisions only where D13 touches them.

### What I verified (with evidence)
Read at commit b4147b406 with the plan files uncommitted (design.md sha256 c08d00c7c874...). `openspec validate --strict` passes. Database figures: read-only queries on the lane database.

- **Diff of design.md against HEAD:** outside D13 only the D7 table line, "Measurements", one risk and the Planner Notes changed. D1 to D12 stand as confirmed in round 3.
- **The mark (version, id of row 0) follows every change I could find.** Full rewrite by this release: both halves change. Full rewrite by the previous release: new BIGSERIAL ids. V174's trigger, root removal, pipeline delete: no row 0.
  HEL-2258's in-place change: `raise`. A mark without a row 0 always means an empty node, so its count is 0 whatever the version. A uuid can't come back. The pair is read in one statement and before the count, so a write in between can only cause a recount.
- **Price is really cheap.** The query over 100 real Outputs, with one backward index step per node kind, took 0.57 ms and 428 buffers, all through the two partial unique indexes; the row 0 lookup on the 50,000-row node took 0.010 ms, 4 buffers.
  All 403 saved nodes start at `row_index` 0 and have no gaps.
- **Writers:** both production writers go through `replaceForOutputs`, which ends in `overwriteRowsActionRendering`. Its own guard argument is empty there (the guard ran earlier in the same transaction), so "right after the guard" means first in the action. Correct either way.
- **Foreign key against the repository's own warning.** V94 and V98 leave `node_snapshots` without a key because `TRUNCATE ... RESTART IDENTITY CASCADE` needs ownership of its sequence. The new table has a uuid and no sequence, like V115 and V145, which carry
  keys for the same reason. An older release that deletes a pipeline is covered by the cascade, which FORCE RLS does not stop.
- **RLS and grants:** same shape as V145; task 2.9 names the grant, `rlsTables` and the non-superuser run, which is what MISTAKES.md ("RLS policies never run in dev or CI") asks for. V177 is the last migration on main.
- **Bucket:** `ReadBudget.tryTake` is one atomic `compute`; passing when full and going below zero fits it. Largest debt 900, about 55 s to full. The page waits `Retry-After` and keeps one batch (`runReadBatch.ts`), so nothing new is needed there.
- **One repository instance per process** (`ApiRoutesCoreWiring`), so "in memory per backend instance" is true if the memory lives in it.

### Stated selection criterion
none stated as a single criterion. The nearest text is the Goals line: "20 pipelines over HTTP/1.1; under 120 requests a minute for 1, 3 and 10 pipelines every 5 s; a source change on screen within
10 s then (HEL-2258's promise); access no weaker than today's; HEL-2273's gaps not worse; old page with new server and the reverse work." D13's approach is an owner decision recorded in the ticket.

### Prior change requests
- skeptic-design-1.md #1: "**Joined announcements (D9) throw away the Output metadata that D12 relies on.**" — RESOLVED (D9 "It first invalidates EVERY waiting pipeline and only then tells any listener"; task 5.4)
- skeptic-design-1.md #2a: "Only an entry that was valid immediately before this run's invalidation may be kept." — RESOLVED (D12; task 3.6)
- skeptic-design-1.md #2b: "D12 contradicts it and no delta is planned. Add the delta." — RESOLVED (`specs/panel-data-remount-reuse`)
- skeptic-design-1.md #2c: "Say how the re-read after 60 s travels." — RESOLVED (D12, page-wide timer and window)
- skeptic-design-1.md #3a: "If a run succeeded while the page had no stream and a failed run or a dry run came after it, the snapshot names the later one." — RESOLVED (D3 sends both; D8 "whatever else it knows")
- skeptic-design-1.md #3b: "Two overlapping runs: the one that started first finishes last, while the page is away." — RESOLVED (D3 picks by `completed_at`; D8)
- skeptic-design-1.md #4: "**The owner's cap is per account; D7 says "per principal and instance".**" — RESOLVED (D7 "per ACCOUNT"; `JointReadRoutes` keys on `user.id`)
- skeptic-design-1.md #5a: "**Release.** What ends the wait when the user leaves the dashboard, and what ends it at sign-out." — RESOLVED (D11 "Its life")
- skeptic-design-1.md #5b: "**Growth.** D9 opens the gate after 10 s although the batch is still waiting." — RESOLVED (D9 "the gate stays shut, however long")
- skeptic-design-1.md #5c: "**A test** that holds the cap for longer than 10 s with runs going on" — RESOLVED (task 5.5)
- skeptic-design-1.md #6, first argument: "Add a second load case: sorted and filtered reads on a large Output" — RESOLVED (`measurements.md`, case (b); it led to D13)
- skeptic-design-1.md #6, second argument: "one account can hold a whole pool. Measure another user's single read meanwhile" — RESOLVED (D7, 3 at a time; `ReadPlaces`)
- skeptic-design-1.md #7: "**"G2 stays, no wider" is not true as written.**" — RESOLVED (D8, 3 s)
- skeptic-design-2.md #1: "**D8's rule for the snapshot still loses a missed success.**" (cases a, b, c) — RESOLVED (D8, the clause about end times is gone; unchanged by this addition)
- skeptic-design-2.md #2a, the main scenario: "One extra unit per full 50 ms leaves 360 units for surcharges." — RESOLVED (the time-based surcharge is gone; D13 weighs by saved rows, so small Outputs on a slow database still cost 1)
- skeptic-design-2.md #2b: "**Whose time is counted.**" — RESOLVED (no time is counted)
- skeptic-design-2.md #2c: "**Contradiction.** The Measurements section asks for "the full 1,200 joint reads a minute (after)" in case (b)" — RESOLVED (case (b) was measured at 1,202 a minute before any weighing)
- skeptic-design-2.md #2d: "**Authority.** ... A 200 ms read that counts as 5 is a different cap." — RESOLVED (settled by the owner's answer of 2026-12-29. It was a form in the driver's session, recorded in `linear-ticket.md` and `ticket.md`, and
  my launch context shows question and answer: "Count more + cheaper (Recommended)". I did not look for an `escalation.answered` event)
- skeptic-design-2.md #2, closing line: "record the median and the slowest time per read in the 10-pipeline measurement" — RESOLVED (`measurements.md`, last column of the tables)
- skeptic-design-3.md: CONFIRM, no change requests.
- skeptic-design-4.md #1a: "**The release before this one.** It writes rows and does not call `raise`." — RESOLVED (D13 "Remembered check": keyed on the pair, "a full rewrite without `raise` (the previous release during a rollout) ... change the first row's id"; the size has no stored copy any more; spec scenario
  "Rows replaced by the previous release")
- skeptic-design-4.md #1b: "**Rows removed without a write.** V174's trigger (last Output of a node deleted) and the two root removals leave the version row with its old uuid and size." — RESOLVED (no row 0 changes the pair; size read from the rows)
- skeptic-design-4.md #1, tests: "Add to 5.10: rows replaced the old way (delete and insert, no `raise`) after an answer was remembered; the last Output of a node deleted and another added without a backfill." — RESOLVED (both in task 5.10)
- skeptic-design-4.md #2: "**A missing version row makes weighing itself expensive, uncharged and repeated.** ... Required: weighing must cost next to nothing per Output, whatever its size, with and without a version row." — RESOLVED (D13 "Price": highest `row_index` plus 1 for every node; `row_count` is gone; measured above)
- skeptic-design-4.md #2, order: "the place among the 2 joint requests is taken BEFORE weighing (and given back on refusal), and each node is looked up once per request." — RESOLVED (D13 "Price"; task 2.11)
- skeptic-design-4.md #2, tests: "a refused request on nodes without a version row goes through no rows. Adapt the "rows from before V178" test." — RESOLVED (task 5.10 "a refused request goes through no rows", "rows from before V178 are remembered"; spec scenario "A refused request is cheap")

(The entries for rounds 1 to 3 are taken over from round 4; I checked each against today's D3, D7 to D12, the spec deltas and tasks.)

### Criterion drift
Unchanged: the Goals line is word for word the one of rounds 1 to 4. D13 replaces no criterion.

### Verdict: CONFIRM

D13 can be built. The notes need no new round. Do 1 before the executor starts.

### Non-blocking notes
1. **The API contract page has no task.** `.claude/skills/helio-api-contract/SKILL.md:66` says "1,200 reads a minute as a token bucket (burst 200), charged or refused as a whole". After D13 a large sorted or filtered read costs more and a dear request passes a full bucket. Task 4.2 is
   already ticked, so nobody will come back to it. Add the line to 2.11, together with the comment on `ReadBudget`.
2. **When weighing fails** (database error) D13 says nothing. The place among the 2 must be given back on that path too, not only on a refusal, or two failures lock the account out of joint reads until a restart. Answer the generic 500 and charge nothing. One test is worth it.
   Skip the weighing query when a request has no sorted or filtered rows read.
3. **`raise` with neither a step nor a root** (specs only): the write action resolves the pipeline's first root itself, so raise that one. With none, do nothing, or the "exactly one of the two" check fails a write of no rows that works today.
4. **Two node kinds in the weighing query:** write them as separate branches, as `NodeSnapshotCardinalityOps` explains. One predicate with `OR` or `CASE` does not use the partial indexes.
5. **The spec says "at most once per backend instance", without exception,** but answers are dropped past 5,000, failed counts are not kept, and the panel list's batched count (`distinctValueCountsCapped`) stays as it is. Narrow the sentence to filtered reads and "while it is remembered".
6. The numbers "24 %" (trial) and "over 27 % in both of two warm runs" (C4) are close. Record in 5.11 both runs and the reads a minute reached, so a result of 25 to 27 % is reported and not rounded away.
