## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Base read: worktree HEAD `43f1d4a9e3a4de10d1206ac10af24b73d0ca62d8`, change folder uncommitted. Nothing was built or run.
Paths below are relative to `backend/src/main/scala/com/helio/` unless they start with `openspec/`.

### What I verified (with evidence)

- Claims about today's code are true. `PipelineSchedulerActor` arms the next tick only after the last one ends;
  `PipelineSchedulerService.fireIfNotOverlapping` checks, then submits, with no claim; `AutoRunWakeActor` is a sound pattern to copy.
- D1: the expression and `kind` columns, and the `^(\d+)(s|m|h|d)$` grammar, fit the generated column. V178 is free (V177 is the newest on `origin/main`).
- D2: a conditional `UPDATE ... WHERE next_run_at = expected` lets one of two backends win, and a dead backend loses one occurrence only.
- D6: `PipelineCostEstimator` holds four disjoint op sets covering every registered step. All 13 source kinds in `domain/model/DataSource.scala` fall
  on one side of owner decision 5. There is no Google Sheets source kind today.
- D9: I searched for every writer of steps and roots. All go through the listed call sites (`addStep`, `updateStep`, `duplicateStep`, `addRoot`,
  `saveCore`), or create a new pipeline. No existing-pipeline write path is missing.
- D10: `DashboardPanelStatusRoutes` is in the signed-in tree, so public visitors cannot stamp.
- D11: Output history thinning is hourly, with 5-minute buckets, and can delete 500,000 rows a pass, so it keeps up. `run_id` there has no foreign key,
  so pruning runs does not touch history. `on_run` insights are already throttled to one automatic model call an hour.
- Owner decisions 1 to 8 and 10 each have a design decision, a spec requirement and a task. Decision 9 is left to HEL-2276, as the driver ruled.
- `openspec validate seconds-level-pipeline-schedules --strict` passes. It does not compare a change with standing specs it does not name (request 1).

### Stated selection criterion
none stated. (The design refers to "the ticket's criteria under the owner's ten decisions" and gives a reason per decision, but no axis for choosing between approaches.)

### Verdict: REFUTE

The core (claim, wake, one rules object, guard call sites) is sound and fits the code. Five things need fixing in the artifacts before work starts.

### Change Requests

1. **Standing specs would contradict the change.** The proposal modifies two capabilities, but these requirements stay in force and say the opposite:
   - `openspec/specs/pipeline-run-guard/spec.md`: the rate limit applies "regardless of ... trigger path (... scheduled, or any future automated trigger)",
     and "no trigger path SHALL be able to bypass either guard". The owner-concurrency requirement counts every real run. D5 exempts live runs from both.
   - `openspec/specs/audit-mutation-instrumentation/spec.md` ("exactly one audit event", pipeline run submission included) and the cron-fired scenario in
     `audit-actor-attribution/spec.md`. D11 writes none for a live run.
   - `openspec/specs/pipeline-run-execution/spec.md` line 264: keep the newest 10 plus the last 24 hours, at most 300. D11 keeps the newest 50 live runs only.
   - `openspec/specs/pipeline-scheduler-runtime/spec.md`: "Runs submitted by the scheduler SHALL persist `trigger_source = 'scheduled'`", and the
     misconfigured-step requirement (`scheduled`, at most ten runs). Neither is in the delta.
   - `openspec/specs/pipeline-run-provenance/spec.md`: "pipeline_runs persists a trigger source" still rejects any value outside four, and "Run History UI
     shows provenance" lists four. Only the response requirement is modified.
   - `openspec/specs/pipeline-schedule-crud-api`, `pipeline-schedule-config-ui`, `mcp-pipeline-schedule-tools` ("grammar exactly as the backend validates it")
     and the panel-status requirement in `dashboard-grantee-access`: the 5 s minimum, the 409, the new response fields, the dialog notice and `live`.

   Add MODIFIED deltas for each requirement that is contradicted or whose contract grows, and list them in the proposal.

2. **A misconfigured live pipeline never reaches the D8 check.** `PipelineSchedulerService.gatedSubmit` runs `RunConfigGate` first. On a config problem it calls
   `recordUnrunnable` and never calls `submit`, so `PipelineRunExecutor`, where D8 puts the steps and sources check, is not reached. An existing `10s`
   schedule with an unfinished AI step would write a failed run every 10 seconds and never be set to 1 minute, against owner decision 3 and the spec's "breaks a rule".
   State where the check runs so that it comes before the config gate, and what `recordUnrunnable` does for a live schedule: trigger source, the
   50-run retention, and the open-run check (it uses plain `insertRun`, not `insertLiveRun`). Say too whether a refused live run leaves a run row. Add a case to 4.8.

3. **The row rule forgets what it learned.** D8 counts "the rows read" after a live run, but D6's input at `PUT` is the last run's row count, the per-step counts
   and the stored rows of dataset and webhook roots. Rows read from a REST, SQL or Twitch source are stored in none of these: `stepCounts` holds steps only, and
   `sourceRowCount` is not persisted by a real run. So a SQL source of 5,000 rows with a filter to 10 is slowed for "too many rows"; the owner saves `10s` again, the
   API accepts it and clears the notice, and one run later it is slowed again. The spec says a pipeline "known to handle more than 1,000 rows" SHALL be refused with
   409. Say where the rows-read figure is kept and make `PUT` use it, covering secondary sources of joins, unions and lookups. Also say which run counts when the newest one
   failed (its row count is empty), and how an owner who has really reduced the rows gets back to live. Add a "save again after a row slow-down" case.

4. **Four slots per backend are shared by all accounts, with nothing per owner.** A single REST request may take 60 s (`PinnedExchange.RequestTimeout`) and a paged read
   120 s (`RestPagination.TotalTimeout`). Four runs waiting on a slow provider, which one owner account or two beta accounts can cause, therefore stop every other
   account's live schedules on that backend for up to a minute or two. "Oldest due first" does not help, because no slot frees. That breaks the 10-second
   criterion for people who did nothing wrong, and Risks does not mention it. Add a bound per owner inside the per-backend one, or a run-time bound for live
   runs, or show with numbers why it is acceptable. Also justify "below the 5-connection pool": a run waiting on a provider need not hold a connection.
   Add a test where one owner's slow runs do not delay another owner's.

5. **The cost at the account limit is not stated.** The ticket asks that "the design states the measured database and memory cost of the fastest setting at the account
   limit". `design.md` only points to `measurements.md`, whose 10-pipeline cases stop at 500 rows although 1,000 are allowed. From the lane's own figures (171 KB/s for one
   pipeline at 5 s and 1,000 rows), ten would write about 1.7 MB/s of WAL, or about 150 GB a day while watched. Put into the design: WAL, CPU and memory at 10 pipelines
   at 5 s with 1,000 rows (measured, or marked as extrapolated until 4.13), rows and bytes a day of run and Output history, and how many such accounts the database can
   carry. Task 4.13 must name the 1,000-row case. If the figure is not acceptable, that goes back to the owner.

### Non-blocking notes

- **`PUT` is a read, then a whole-row write** (`PipelineScheduleService.put`, `insertOrUpdate`). A claim in between has its `next_run_at` put back, so that occurrence
  fires twice. At 5 s this window matters. Let the upsert update only the user's fields, and never overwrite `last_watched_at`. A generated `is_live` column also
  cannot be in the Slick row that `insertOrUpdate` writes.
- **`ClaimBudget`**: `PipelineRunExecutor` line 137 gives the background budget to `Scheduled` and `AutoRun` only. `Live` must join them, or live runs get the request budget.
- **Order in the first tick after a deploy:** run D8's pass before the live actor arms timers, or a stored `1s` schedule fires at 1 s first.
- **Patch sets:** the resolver judges each edit against the stored graph. On a live pipeline with 20 steps, a set that deletes one step and adds one would be refused
  although the result is allowed. Use the existing `GraphChecks.Skip` rule for the step count, and leave it to the apply.
- **Reuse:** `ConnectorRegistry.billedPerRead` already forces an answer for each connector. The refused set should be checked against it in the spec, so the two lists cannot drift.
- **50 live runs is about 4 minutes of history at 5 s.** An overnight failure is gone by morning. It is self-approved next to an owner decision that "the runs stay in the
  run history", so tell the owner the number. Keeping the latest failed runs separately would be cheap.
- **The pipeline's own page counts as watching** goes a little beyond decision 4 ("the dashboard open"). Reasonable; name it to the owner as well.
- **Badge predicate:** say how a cron expression is judged to be "60 s or less" (`*/1 * * * *` equals `* * * * *`).
- **Raw measurements** (`measurements.jsonl`, `browser.jsonl`) are only in lane scratch, which is removed after the merge. Keep them as evidence.
