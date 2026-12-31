## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Base read: worktree HEAD `43f1d4a9e3a4de10d1206ac10af24b73d0ca62d8`, change folder uncommitted. Nothing was built or run except `openspec validate`.
Backend paths are relative to `backend/src/main/scala/com/helio/`.

### What I verified (with evidence)

- **D2, D3.** `PipelineSchedulerService.fire` advances the row only after `gatedSubmit` ends, so moving the bookkeeping into the claim is a real fix. `UPDATE ... WHERE next_run_at = expected` lets one of two backends win.
- **D7 lock order.** `ScheduleUpsert` takes the pipeline `FOR NO KEY UPDATE`, then the owner advisory lock. Admission (`PipelineRunInsertOps`, `PipelineRunCapOps`) takes the pipeline `FOR KEY SHARE`,
  then the owner advisory lock. Same order, and the two row locks do not conflict, so no deadlock.
- **D5.** One query, `ownerInFlightRealRunsQuery`, feeds both the cap and the auto-run pre-check, so leaving live runs out there covers both. The background budget is a one-line change (`PipelineRunExecutor` line 137).
- **D6, sources read by steps.** Every root and secondary read goes through `loadRowsWithStats`, so "the largest number of rows any source read" can be recorded in one place.
- **D8 order.** The rule check now stands before `RunConfigGate`, which is the right place in `gatedSubmit`.
- **D9.** `GraphChecks.Skip` already exists for patch sets, and the apply runs `checkAdd` again with `Run`, so leaving the step count to the apply works.
- **Database.** Only `pipeline_runs` has a CHECK on `trigger_source`; the two history tables (V115, V116) have none. V178 is free on `origin/main`.
- **Cost table.** The 10 x 1,000-row figures match the raw line `ten-5s-1000r` in `measurements.jsonl` (WAL 1,484 KB/s, 4 % CPU, 1,131 MB). The daily and per-account sums are correct.
- **Owner decisions 1 to 8 and 10** each have a design decision, a spec requirement and a task. Decision 9 is HEL-2276's.
- `openspec validate seconds-level-pipeline-schedules --strict` passes. It does not find scenarios that contradict each other.

### Stated selection criterion
none stated. (As in round 1: "the ticket's criteria under the owner's ten decisions", with a reason per decision.)

### Prior change requests

- skeptic-design-1.md #1: "**Standing specs would contradict the change.** The proposal modifies two capabilities, but these requirements stay in force and say the opposite: [...] Add MODIFIED deltas for each requirement that is contradicted or whose contract grows, and list them in the proposal."
  - `pipeline-run-guard` (both limits): RESOLVED (three requirements modified, with an exception for live runs).
  - `audit-mutation-instrumentation`, `audit-actor-attribution`: RESOLVED (both deltas present).
  - `pipeline-run-execution` retention: RESOLVED (delta keeps 50 + 10 live runs, apart from the others).
  - `pipeline-scheduler-runtime`, "Runs submitted by the scheduler SHALL persist `trigger_source = 'scheduled'`", and the misconfigured-step requirement "(`scheduled`, at most ten runs)": **UNRESOLVED**. The requirement texts were changed, two of their scenarios were not. See change request 3.
  - `pipeline-run-provenance` (CHECK values, Run History UI): RESOLVED (both modified).
  - `pipeline-schedule-crud-api`, `pipeline-schedule-config-ui`, `mcp-pipeline-schedule-tools`, `dashboard-grantee-access`: RESOLVED (deltas present, all listed in the proposal).
- skeptic-design-1.md #2: "**A misconfigured live pipeline never reaches the D8 check.** [...] State where the check runs so that it comes before the config gate, and what `recordUnrunnable` does for a live schedule: trigger source, the 50-run retention, and the open-run check [...] Say too whether a refused live run leaves a run row. Add a case to 4.8."
  — RESOLVED (D8 second bullet and last paragraph; "no run record made"; new spec scenario; 4.8 "misconfigured AI step").
- skeptic-design-1.md #3: "**The row rule forgets what it learned.** [...]"
  - "Say where the rows-read figure is kept and make `PUT` use it, covering secondary sources of joins, unions and lookups": RESOLVED (`pipelines.last_run_max_rows`, D6). The new column brings a new gap, change request 1.
  - "say which run counts when the newest one failed": RESOLVED (a failed run leaves the figure alone). The answer brings a new gap, change request 2.
  - "how an owner who has really reduced the rows gets back to live": RESOLVED (run once; the message says so).
  - "Add a 'save again after a row slow-down' case": RESOLVED (4.8).
- skeptic-design-1.md #4: "**Four slots per backend are shared by all accounts, with nothing per owner.** [...]"
  - "Add a bound per owner inside the per-backend one": RESOLVED (3 per owner, 16 per backend; the rest is in Risks).
  - "justify 'below the 5-connection pool'": RESOLVED (claim withdrawn; the bound is for memory and bursts).
  - "Add a test where one owner's slow runs do not delay another owner's": RESOLVED (4.2 and a spec scenario).
- skeptic-design-1.md #5: "**The cost at the account limit is not stated.** [...]"
  - WAL, CPU, memory at 10 x 1,000 rows, rows and bytes a day, accounts the database can carry: RESOLVED (cost table and the text below it, checked against the raw line).
  - "Task 4.13 must name the 1,000-row case": RESOLVED.
  - "If the figure is not acceptable, that goes back to the owner": RESOLVED for this gate (Risks says it is reported to the driver). See the first note.

### Criterion drift
Unchanged: none stated in either round.

### Verdict: REFUTE

The structure is sound, and nothing in D1 to D5 or D9 to D13 needs a new approach. Three gaps remain. Each is a few lines in the artifacts.

### Change Requests

1. **On the day of the deploy, a pipeline known to be too big can still be saved as live.** `last_run_max_rows` starts empty for every existing pipeline. D6 then uses only the stored rows of dataset and webhook roots, and
   "a pipeline with neither is allowed until its first run". But the database already knows the answer for many of them: `pipelines.last_run_row_count` (V30) and `last_run_step_row_counts` (V135) hold the last successful run's
   result and step sizes. So a SQL pipeline whose last run gave 50,000 rows is accepted at `5s`, against the spec: "SHALL be refused with `409` when ... last successful run held more than 1,000 rows in any source read, step or result".
   Let D6 use the largest of those two columns when `last_run_max_rows` is empty, together with the stored root rows. Do it in code, not as an `UPDATE` in V178: `pipelines` has forced row-level security, and a migration `UPDATE` can
   silently change no rows in production. Add the case to 4.5 or 4.8.

2. **A live run that reads too many rows and then fails is never slowed, or is slowed and accepted again.** D8 says "a finished live run held more than 1,000 rows", D6 says "a failed or blocked run leaves it alone", and the spec says
   "WHEN a live run handles more than 1,000 rows THEN the run finishes and the schedule is set to `1m`". It is open whether a run blocked by an `assert` step, or failed by the run memory limit or a later step, counts as "finished".
   If it does not, a pipeline that reads 100,000 rows and fails does so every 5 seconds with no end, against owner decision 6. If it does, the owner can save `5s` again, because the figure was not written, and it is slowed again one
   run later (the loop from round 1, request 3). Say in D6 and D8 which outcomes count. Suggested: any live run whose reads, steps or result pass 1,000 rows slows the schedule, and a run that passes 1,000 raises the
   stored figure whatever its outcome, while only a successful run can lower it. Bring the spec's "last successful run" in line, and add a blocked and a failed run to 4.8.

3. **Two scenarios in the `pipeline-scheduler-runtime` delta contradict the change** (rest of round 1, request 1):
   - "Scheduler-fired run is recorded as scheduled: WHEN the scheduler submits a run for a due schedule THEN the resulting row has `trigger_source = 'scheduled'`". The requirement above it now says `'live'` for a live schedule.
     Limit it to a schedule that is not live, and add one for `live`.
   - "Run history stays capped: WHEN a schedule on a misconfigured pipeline fires more than ten times THEN at most ten runs are retained" (line 75). Under D11 a live schedule on such a pipeline keeps up to 50. Limit it to
     schedules that are not live and name the live cap, or refer to the retention in `pipeline-run-execution`. (With the 24-hour rule, "at most ten" is not exact today either.)

### Non-blocking notes

- **Tell the owner three figures**, since they come from choices made next to the owner's decisions: about 128 GB of write-ahead log a day for one full owner account at 1,000 rows, a small database being nearly full at about 10 full
  owner accounts, and a run history of 50 live runs, which is about 4 minutes at 5 s.
- **D4, failed claim.** It covers "moved on" and "still due". Add "disabled, deleted or no longer live" (drop the timer) and "`next_run_at` empty" (the other backend just took a `PUT`; leave it to that backend or compute it).
- **D10, stamps.** The panel-status poll is every 15 s per viewer, and today's stream reopens after every run. Skip the write when the stored stamp is recent, or each viewer adds a write per live pipeline.
- **D5, three places per owner.** Ten live pipelines at 5 s on one backend keep up only while a run takes 1.5 s or less on average. The 10-second line leaves out provider delay, so this is allowed, but the schedule dialog's provider hint could say it.
- **`output-history-scrubber`** uses the same label helper; the "Live" label comes for free there, no delta needed.
- **`measurements.md`**: the added row stands after a blank line, so it is not part of the table. The raw files `measurements.jsonl` and `browser.jsonl` are still only in lane scratch, which is removed after the merge.
