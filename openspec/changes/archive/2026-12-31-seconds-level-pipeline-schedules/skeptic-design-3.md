## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Base read: worktree HEAD `43f1d4a9e3a4de10d1206ac10af24b73d0ca62d8`, change folder uncommitted. Nothing was built. Backend paths are relative to `backend/src/main/scala/com/helio/`.

### What I verified (with evidence)

- **Only `design.md` changed since round 2.** The orchestrator says it also changed the row rules in the `live-pipeline-schedules` spec, two scenarios in the `pipeline-scheduler-runtime` delta, task 4.8
  and the measurements table. None of these edits is in the files. I read them three times between 21:36:37 and 21:37:21; their old text is still there (lines in the change requests below).
- **Cause.** The edit script `.concertino/scratch/HEL-2258/edit2.mjs` writes `design.md`, then stops with `Error: specs/live-pipeline-schedules/spec.md: #### Scenario: Allowed sources`. It looks for
  "Scenario: Large source" after "Scenario: Allowed sources", but in the file it comes before. I ran the script's remaining edits on a scratch copy: same error, and no file changed.
- **D6 fallback, against the code.** `last_run_row_count` and `last_run_step_row_counts` hold the last run, not the last successful one. Every failed and blocked run writes both as NULL
  (`PipelineRunTerminalWrites`: `writeLastRun(..., "failed", ..., rowCount = None, ...)`; `PipelineLastRunOps.updateLastRun` writes them in one statement). See change request 2.
- **D6, rows of a failed run.** Feasible: the executor already passes caller-owned sinks that survive a failure (`AssertionSink`, `TruncationSink`), and every read goes through `loadRowsWithStats`.
- **D8** now says success, failure or block. **D4** now covers deleted, disabled, no longer live and `next_run_at` empty. **D10** skips a stamp under 30 s old, which is safe next to the 5-minute limit. All three are sound.
- D1 to D3, D5, D7, D9 and D11 to D13 were judged sound in rounds 1 and 2. In my reading of the scheduler, the executor and the last-run writes I found nothing against them.
- `openspec validate seconds-level-pipeline-schedules --strict` passes. It does not find contradictions between texts.

### Stated selection criterion
none stated. (As before: "the ticket's criteria under the owner's ten decisions", with a reason per decision.)

### Prior change requests

- skeptic-design-1.md #1: "**Standing specs would contradict the change.** The proposal modifies two capabilities, but these requirements stay in force and say the opposite: [...] Add MODIFIED deltas for each requirement that is contradicted or whose contract grows, and list them in the proposal."
  - `pipeline-run-guard`, `audit-mutation-instrumentation`, `audit-actor-attribution`, `pipeline-run-execution`, `pipeline-run-provenance`, `pipeline-schedule-crud-api`, `pipeline-schedule-config-ui`,
    `mcp-pipeline-schedule-tools`, `dashboard-grantee-access`: RESOLVED (deltas read, listed in the proposal).
  - `pipeline-scheduler-runtime`: **UNRESOLVED** (change request 1b).
- skeptic-design-1.md #2: "**A misconfigured live pipeline never reaches the D8 check.** [...] State where the check runs so that it comes before the config gate, and what `recordUnrunnable` does for a live schedule [...] Say too whether a refused live run leaves a run row. Add a case to 4.8."
  — RESOLVED (D8 second bullet and last paragraph; scenario "Live schedule on a pipeline with an unfinished AI step"; 4.8 "misconfigured AI step").
- skeptic-design-1.md #3: "**The row rule forgets what it learned.** [...] Say where the rows-read figure is kept and make `PUT` use it, covering secondary sources of joins, unions and lookups. Also say which run counts when the newest one failed (its row count is empty), and how an owner who has really reduced the rows gets back to live. Add a "save again after a row slow-down" case."
  - Where it is kept, secondary sources: RESOLVED (D6, `last_run_max_rows`).
  - Which run counts when the newest one failed: RESOLVED once `last_run_max_rows` has a value. For pipelines from before V178 the gap remains, change request 2.
  - Way back to live: RESOLVED (D6, a successful run lowers it). Save-again case: RESOLVED (4.8).
- skeptic-design-1.md #4: "**Four slots per backend are shared by all accounts, with nothing per owner.** [...]" — bound per owner: RESOLVED (D5); the pool argument: RESOLVED (withdrawn in D5); test: RESOLVED (4.2).
- skeptic-design-1.md #5: "**The cost at the account limit is not stated.** [...]" — figures: RESOLVED (cost table in Context); 1,000-row case in 4.13: RESOLVED; back to the owner if not acceptable: RESOLVED for this gate (Risks: reported to the driver).
- skeptic-design-2.md #1: "**On the day of the deploy, a pipeline known to be too big can still be saved as live.** [...] Let D6 use the largest of those two columns when `last_run_max_rows` is empty, together with the stored root rows. Do it in code, not as an `UPDATE` in V178 [...] Add the case to 4.5 or 4.8."
  - Use the two columns, in code: RESOLVED as asked (D6). The columns do not hold what round 2 said they hold; see change request 2.
  - Add the case to 4.5 or 4.8: **UNRESOLVED** (neither task has it).
- skeptic-design-2.md #2: "**A live run that reads too many rows and then fails is never slowed, or is slowed and accepted again.** [...] Say in D6 and D8 which outcomes count. [...] Bring the spec's "last successful run" in line, and add a blocked and a failed run to 4.8."
  - D6 and D8: RESOLVED (both name failure and block; a failed run may only raise the figure).
  - Bring the spec in line: **UNRESOLVED** (`specs/live-pipeline-schedules/spec.md` lines 40 and 89-91 unchanged).
  - Blocked and failed run in 4.8: **UNRESOLVED** (task 4.8 unchanged).
- skeptic-design-2.md #3: "**Two scenarios in the `pipeline-scheduler-runtime` delta contradict the change** (rest of round 1, request 1): [...] Limit it to a schedule that is not live, and add one for `live`. [...] Limit it to schedules that are not live and name the live cap, or refer to the retention in `pipeline-run-execution`."
  - "Scheduler-fired run is recorded as scheduled": **UNRESOLVED** (lines 22-24 unchanged, no scenario for `live`).
  - "Run history stays capped": **UNRESOLVED** (lines 73-75 unchanged).

### Criterion drift
Unchanged: none stated in any round.

### Verdict: REFUTE

The design itself is nearly done. Most of this round's edits never reached the files, so the specs and tasks still contradict it.

### Change Requests

1. **Apply the edits that were lost, and check each file afterwards.** Correct the search text for the live spec, and do not run the `design.md` part again.
   - a. `specs/live-pipeline-schedules/spec.md`: line 40 ("whose last successful run held more than 1,000 rows") and lines 89-91 ("THEN the run finishes and the schedule is set to `1m`") must follow D6 and D8: a failed or
     blocked run also counts and raises the figure, and only a successful run lowers it. Add the scenario for a big pipeline from before the change.
   - b. `specs/pipeline-scheduler-runtime/spec.md`: lines 22-24 only for a schedule that is not live, plus a scenario for `live`; lines 73-75 refer to the retention in `pipeline-run-execution`.
   - c. `tasks.md` 4.8: rows from a failed and from a blocked run, and a big pipeline from before V178.
   - d. `measurements.md` line 21: the 10 x 1,000-row line still stands after a blank line, outside its table.

2. **The D6 fallback is empty when the last run failed.** A failed or blocked run sets `pipelines.last_run_row_count` and `last_run_step_row_counts` to NULL (see above). So a SQL pipeline whose last success gave 50,000 rows and whose
   newest run failed is accepted at `5s`, although the spec refuses it. The same happens after the deploy if a run fails with 1,000 rows or fewer before any run has succeeded. Read the figures from the newest succeeded, non-dry row of
   `pipeline_runs` (`row_count`, `step_row_counts`) instead of, or in addition to, the two columns. Include a failed newest run in the "before V178" test case of 1c, because a test with a successful last run would not see this.

### Non-blocking notes

- **A read refused by a size limit has no row count.** `loadRowsWithStats` then fails with `SourceReadLimitException` before it returns rows, so "whatever it had read by then" is nothing and the schedule keeps its speed. That falls
  under the accepted risk "a live pipeline whose source keeps failing", but such a source is certainly too big. Consider counting a limit failure that is not `busy` as over 1,000 rows.
- **Still open from round 2:** tell the owner the three figures (128 GB of write-ahead log a day for one full owner account at 1,000 rows, about 10 full owner accounts on a small database, about 4 minutes of live run history at 5 s), and keep
  `measurements.jsonl` and `browser.jsonl` outside the lane scratch.
