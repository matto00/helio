## Skeptic Report — design gate (round 6, skeptic-design-6.md)

Commit read: `0a235c69124b3ac4ba61fe27b5fbe219b20d40cb`, clean tree. No suite was run. Scope: D17, its spec sentence and three scenarios, task group 6. Backend paths are relative to `backend/src/main/scala/com/helio/`.

### What I verified (with evidence)

- **One place covers both checks.** `LiveScheduleAdmission.checkRules` (the `PUT`) and `ScheduledRunFire.fireLive` (before the config gate and before any submit) both call `LiveScheduleFacts.reasons`. One more fact and one more
  reason there reaches both, as D17 says. The notice text is built from the same reasons (`LiveScheduleEnforcer.slowForRules`).
- **A failed or blocked run changes nothing.** Only `RunSucceededWritesChain.onUnblockedRunSuccess` and the backfill write `node_snapshots`. An aborted chain can leave earlier tables written; reading the saved rows counts those too.
- **No old table gets stuck in the sum.** I looked for tables that a run no longer rewrites, because they would keep a pipeline refused after its owner reduced it. There are none: a disabled step still gets an outcome in the tree walk
  (`EngineTreeWalkOps`, success arm), so its Outputs are rewritten, and V174's deferred trigger deletes the rows of a node whose last Output is gone. So "a smaller successful run clears it" holds.
- **No column, no migration.** The figure comes from the stored rows, so pipelines from before the change are judged correctly, also when their run history is pruned.
- **`pg_column_size(data)`** (probe on `helio_hel2258`, temporary table, rolled back): 300 rows of 5 KB random text: 1,539,900 bytes stored. 300 rows of 5 KB repeated text: 28,800 stored, 1,539,900 as text.
  1,000 short rows of ten columns: 207,893. So "about 0.3 MB" per table is fair, and the limit follows the stored bytes, which are what the log carries. See note 1.
- **Cost of the check.** `idx_node_snapshots_pipeline_id` serves it, and `pg_column_size` does not unpack long values. At most two checks a second at the account limit.
- **Owner's decision:** 1 MB per run, refused as live, same notice as the row limit. All three are in D17, the spec and 6.1/6.2. Counting all tables of the pipeline together fits the question ("how much data may one live run save?").
- `openspec validate seconds-level-pipeline-schedules --strict`: "is valid". The deltas for the API, the form and helio-mcp speak of refusals in general terms, so they need no new text.

### Stated selection criterion
none stated. (As before: "the ticket's criteria under the owner's ten decisions", with a reason per decision.)

### Prior change requests

Since round 5's CONFIRM, D1 to D16 were built. HEAD's commit only adds D17, one proposal line, the spec text, group 6 and the owner's answer. I read the design and the live spec again for the points below.

- skeptic-design-1.md #1: "**Standing specs would contradict the change.** [...] Add MODIFIED deltas for each requirement that is contradicted or whose contract grows, and list them in the proposal." — RESOLVED (all named capabilities have a delta and are listed in the proposal).
- skeptic-design-1.md #2: "**A misconfigured live pipeline never reaches the D8 check.** [...] State where the check runs so that it comes before the config gate, and what `recordUnrunnable` does for a live schedule [...] Say too whether a refused live run leaves a run row. Add a case to 4.8." — RESOLVED (D8; built that way in `ScheduledRunFire.fireLive`).
- skeptic-design-1.md #3: "**The row rule forgets what it learned.** [...]"
  - "Say where the rows-read figure is kept and make `PUT` use it, covering secondary sources of joins, unions and lookups": RESOLVED (D6, `last_run_max_rows`).
  - "say which run counts when the newest one failed": RESOLVED (D6).
  - "how an owner who has really reduced the rows gets back to live": RESOLVED (D6, end).
  - "Add a "save again after a row slow-down" case": RESOLVED (4.8).
- skeptic-design-1.md #4: "**Four slots per backend are shared by all accounts, with nothing per owner.** [...]" — bound per owner: RESOLVED (D5). Pool claim: RESOLVED (withdrawn). Test: RESOLVED (4.2).
- skeptic-design-1.md #5: "**The cost at the account limit is not stated.** [...]" — figures: RESOLVED (cost table, finished code). 1,000-row case: RESOLVED. "If the figure is not acceptable, that goes back to the owner": RESOLVED (`ticket.md`, decisions of 2026-12-29 and 2026-12-30).
- skeptic-design-2.md #1: "**On the day of the deploy, a pipeline known to be too big can still be saved as live.** [...]" — fallback in code: RESOLVED (`LiveScheduleFacts.maxRows`). Test case: RESOLVED (4.8).
- skeptic-design-2.md #2: "**A live run that reads too many rows and then fails is never slowed, or is slowed and accepted again.** [...]" — D6 and D8, the spec, and 4.8: RESOLVED, all three (`PipelineRunExecutor.recordRows`).
- skeptic-design-2.md #3: "**Two scenarios in the `pipeline-scheduler-runtime` delta contradict the change** [...]" — RESOLVED, both.
- skeptic-design-3.md #1: "**Apply the edits that were lost, and check each file afterwards.** [...]" — a, b, c and d: RESOLVED.
- skeptic-design-3.md #2: "**The D6 fallback is empty when the last run failed.** [...]" — RESOLVED (newest succeeded, non-dry `pipeline_runs` row).
- skeptic-design-4.md and skeptic-design-5.md: CONFIRM, no change requests. The correction round 5 required (its note 1, the rollout) is in D14 and in Risks.

### Criterion drift
Unchanged: none stated in any round.

### Verdict: CONFIRM

D17 fits the code and the owner's decision, and group 6 can show whether it works. Two old sentences in the design now say the opposite of D17 (note 2). Nobody would build something else because of them, so I do not refuse for it, but they must be corrected before the final gate.

### Non-blocking notes

1. **Test rows must not be compressible.** 300 rows of 5 KB made with a repeated string are stored in 28,800 bytes and would be accepted, against the scenario "Few but very wide rows". Use random text for the red test and for 6.3.
   Say "300 rows that each take 5 KB as stored" in the scenario. For the edge at exactly 1,048,576 bytes, set the sum from `pg_column_size` itself, with rows under about 2 KB.
2. **Correct in `design.md`:** the Risks line "The row limit does not bound bytes [...] not bounded by this change; reported to the driver for the owner", and in Context "over 1 TB a day". D17 now bounds both.
3. **Read on the privileged pool, and treat no rows as 0.** `node_snapshots` has forced row-level security. On the wrong pool the sum is empty, the check passes, and local tests do not show it. `sum` over no rows is NULL.
   A method in `PipelineRepository` beside `findMaxRowsInternal` avoids a new argument at the three places that build `LiveScheduleFacts`.
4. **Tell the driver the new ceiling.** Worked out, not measured: ten pipelines at just under 1 MB every 5 s is about 2 MB a second, so about 180 GB of log a day or somewhat more, against 49 GB for 1,000 short rows. "Keep each run's rows"
   comes on top. When 6.3 has the figure, put it in the cost table and report it, because it is what the owner's limit really allows.
5. **Message.** Removing an Output also lowers the figure, at once and without a run (V174's trigger). "Reduce it, then run the pipeline once" is correct for the other cases.
6. **Adding an Output to a live pipeline** can pass 1 MB through the backfill. `LiveScheduleGuard` does not look at this; the check before the next live run does. That is the right place. One case in 6.2 would show it.
7. **Texts that list the row limit** and need the new one: `.claude/skills/helio-api-contract/SKILL.md` line 41 and `helio-mcp/src/tools/scheduleTools.ts` line 62.
