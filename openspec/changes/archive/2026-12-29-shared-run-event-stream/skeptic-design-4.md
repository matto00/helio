## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Scope: D13 (owner decision of 2026-12-29), its spec scenarios, tasks 2.9 to 2.11 and 5.10 to 5.12, V178, and how they fit the built code.

### What I verified (with evidence)
Read at commit b4147b406 with the plan files uncommitted (design.md sha256 57d80d67...). `openspec validate --strict` passes. Database figures: read-only queries on the lane database.

- **Writers:** production code writes saved rows only through `replaceForOutputs`, which ends in `overwriteRowsActionRendering` (`NodeSnapshotWriterGuardSpec` holds this). So `raise` there covers every run and backfill
  of THIS version. HEL-2258's probe patch changes the same function, so one call there covers it too.
- **Deletes:** five other places remove rows without that function: V174's trigger, `PipelineDeletion`, `PipelineStepTopologyOps.removeRootCascadeAction`, `PipelineDraftWrites.deleteRoots`, `scripts/dev-data/sql.cjs`.
  D13 names none. The first, third and fourth leave the version row behind with its old version and size.
- **Remembering:** reading the version before counting is right under READ COMMITTED: rows and version commit together, so an answer is never older than its version. A rolled-back uuid is never seen. No user data
  is in the key, and `outputRepo.findById` runs before any check, so sharing the answer between callers is safe.
- **Price and access:** `accessibleIds` (owner or named grant) is the same rule as `helio_can_access_pipeline`, which `outputs_select` uses. Nobody can read an Output that is then priced as foreign, and a foreign size does not show.
- **Lock-out:** a node has at most 100,000 rows (`RunLimits.MaxNodeRows`), so 100 reads cost at most 1,100. From a full bucket that is a debt of 900: 45 s to zero, 55 s to full. Bounded.
- **Locks:** both writers already hold the pipeline row `FOR KEY SHARE`, which is all the new foreign key's check needs. One transaction writes one node, so one version row: no lock order to get wrong. Deletes take
  `FOR UPDATE` on the pipeline first. No new wait or deadlock, except the short one on `pipelines` when V178 adds its foreign key, as in earlier migrations.
- **Migration role:** V178 creates an empty table as its owner, with explicit grants; no DML, so FORCE RLS can't bite as in V94. Foreign-key checks and cascades are not subject to FORCE. V177 is the last one on main. Task 2.9 proves it as a non-superuser.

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

### Criterion drift
Unchanged: the Goals line is word for word the one of rounds 1 to 3. D13 adds an owner decision and replaces no criterion.

### Verdict: REFUTE

The idea fits the code, and most of the asked questions have a good answer (above). Two holes remain. One small change closes both, and makes the table smaller.

### Change Requests

1. **The version does not follow the rows in two cases, so "The answer SHALL always be the one the current rows give, on every backend instance" is false as designed.**
   a. **The release before this one.** It writes rows and does not call `raise`. Production runs up to two instances, and the old revision's scheduler goes on (`--no-cpu-throttling`) until that instance is gone; V178 is applied by then. New instance
      writes (version V), remembers an answer, old instance's run replaces the rows: V still stands, and the wrong answer stays until the next write, which can be a day away. The same holds for the size, also after a rollback and a new release.
   b. **Rows removed without a write.** V174's trigger (last Output of a node deleted) and the two root removals leave the version row with its old uuid and size. If an Output is put back on the node and no backfill runs
      (HEL-2288 skips billed sources, or it fails), its reads are priced by rows that are gone and an old answer still counts as current.
   Required: make the remembered answer depend on something every writer and every delete changes. **The cheapest way I see:** key it on the pair (version uuid or none, `id` of the node's row with `row_index = 0` or none), both read in
   ONE statement before counting. Every full rewrite, old release included, gives new `id`s (BIGSERIAL); a delete leaves no row 0; HEL-2258's in-place change keeps the `id` but calls `raise`. It is one index lookup (0.01 ms on
   the 50,000-row node), needs no trigger, and also works for rows from before V178, which D13 today never remembers. Another way is fine if it covers a and b.
   Add to 5.10: rows replaced the old way (delete and insert, no `raise`) after an answer was remembered; the last Output of a node deleted and another added without a backfill.

2. **A missing version row makes weighing itself expensive, uncharged and repeated.** "The rows are counted once in that query" means once per REQUEST: nothing stores the result. The weighing must run before the budget can decide, so a refused request
   pays it too, and charges nothing. At the release every Output is in this state, and one whose pipeline is not run again stays in it. I measured 8.0 ms and 1,140 buffers for one count over 50,000 rows, with everything in the
   visibility map: 100 such Outputs are 0.8 s of Postgres per request. At 120 requests a minute that is about 96 s of processor time a minute, more than the 116 to 125 % that made the owner ask for this limit, and a 429 does not stop it.
   Required: weighing must cost next to nothing per Output, whatever its size, with and without a version row. `row_index` runs from 0 without gaps for every writer (all 403 saved nodes in the lane database agree, and HEL-2258's plan cuts the
   surplus at the end), so the size is the highest `row_index` plus 1: one backward index step, 0.018 ms and 4 buffers instead of 8.0 ms and 1,140. If you use that for EVERY node, the size is always the real one, `row_count` and its
   argument to `raise` can go, and the special case disappears from D13. If you keep `row_count`, use this for the missing row, and say what corrects a size left by case 1a or 1b.
   Also state: the place among the 2 joint requests is taken BEFORE weighing (and given back on refusal), and each node is looked up once per request. Add to 5.10: a refused request on nodes without a version row goes through no rows.
   Adapt the "rows from before V178" test.

### Non-blocking notes
1. **"At most once per backend instance for each version" is not true for reads at the same time:** three filtered panels of one Output start together after a run and all count. Either keep the count under way in memory and let the others wait for it
   (drop it when it fails), or write "not again once it is known" in the spec.
2. **Where `raise` runs:** first in the action (after the guard) is better than last. Two writers of one node (a run and a backfill) then queue on the version row, and the second one's DELETE sees the first one's rows. Today it can
   miss them and fail on the unique index. Deadlock-free either way.
3. **A call that names neither a step nor a root** (`overwriteRows(..., None, None)`, specs only) deletes the rows of every root. Say what `raise` does there, or let a read without a node name never remember.
4. **The foreign key makes specs fail that save rows for a pipeline that does not exist.** Give such a spec a real pipeline; don't weaken the key.
5. Version rows of deleted steps and roots stay until the pipeline goes. Harmless and small once request 1 is met; say so in the migration header.
6. **A request dearer than 200 needs a FULL bucket.** Another dashboard of the account that keeps drawing can push it back each time. `Retry-After` stays honest, and this needs 34 or more large filtered panels in one batch. Worth one line under Risks.
7. **C4 and "Measurements" differ:** C4 stops above a quarter of a processor, the design says "clearly above 25 %". The trial gave 24 %, so this can matter in 5.11. Use one wording. Measure 5.11 once on rows without a version row
   as well: without the remembered check the trial cost 41 %.
