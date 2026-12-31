## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Base read: worktree HEAD `43f1d4a9e3a4de10d1206ac10af24b73d0ca62d8`, change folder uncommitted. Nothing was built and no suite was run. Backend paths are relative to `backend/src/main/scala/com/helio/`.

### What I verified (with evidence)

- **The lost edits are in the files.** I read all artifacts and every spec delta in full. Line numbers are under "Prior change requests".
- **D6 fallback, against the code.** `services/pipelines/RunSucceededWritesChain.scala` writes `row_count` and `step_row_counts` to the `pipeline_runs` row in one statement with status `succeeded`. A failed run
  (`PipelineRunTerminalWrites.executeRunFailure`) writes to its own row and empties only `pipelines.last_run_*`. A dry run has status `dry_run`. So the newest succeeded row does hold the figures when a failed run came later.
- **D6, order of values.** The figure is empty, then a failed run may put in only a value above 1,000, then only a success lowers it. The fallback applies only while it is empty. I found no path that loses a known big figure.
- **D2, D3, against `PipelineSchedulerService`.** Today: `hasActiveRunInternal`, then `gatedSubmit`, then `updateAfterTickInternal`, with the tick waiting for all of it. The claim closes the two-backend gap and D3 the wait.
- **D7, against `PipelineScheduleService.put` and `PipelineScheduleRepository.upsert`.** Today it is a read, then a whole-row `insertOrUpdate`. The field-wise upsert with `next_run_at` cleared in SQL closes that race; `created_at` is kept, so "the oldest keep their place" works.
- **D8 order.** The check stands before `RunConfigGate`, which `gatedSubmit` runs first today. A pipeline known to be big is therefore slowed at its first claim, without a run.
- **Agreement.** Owner decisions 1 to 8 and 10 each have a design decision, a requirement and a task. Decision 9 is HEL-2276's (ticket comment 2), and task 4.14 proves the 10-second line after that merge.
- `openspec validate seconds-level-pipeline-schedules --strict` answers "is valid".

### Stated selection criterion
none stated. (As before: "the ticket's criteria under the owner's ten decisions", with a reason per decision.)

### Prior change requests

- skeptic-design-1.md #1: "**Standing specs would contradict the change.** [...] Add MODIFIED deltas for each requirement that is contradicted or whose contract grows, and list them in the proposal."
  - `pipeline-run-guard`, `audit-mutation-instrumentation`, `audit-actor-attribution`, `pipeline-run-execution`, `pipeline-run-provenance`, `pipeline-schedule-crud-api`, `pipeline-schedule-config-ui`, `mcp-pipeline-schedule-tools`,
    `dashboard-grantee-access`: RESOLVED (each delta read, each listed in the proposal).
  - `pipeline-scheduler-runtime`: RESOLVED (lines 22-28 and 77-79).
- skeptic-design-1.md #2: "**A misconfigured live pipeline never reaches the D8 check.** [...] State where the check runs so that it comes before the config gate, and what `recordUnrunnable` does for a live schedule [...] Say too whether a refused live run leaves a run row. Add a case to 4.8."
  — RESOLVED (D8 second bullet and last paragraph; scheduler-runtime spec lines 81-83; 4.8 "misconfigured AI step").
- skeptic-design-1.md #3: "**The row rule forgets what it learned.** [...]"
  - "Say where the rows-read figure is kept and make `PUT` use it, covering secondary sources of joins, unions and lookups": RESOLVED (D6, `last_run_max_rows`).
  - "say which run counts when the newest one failed": RESOLVED (D6: a failure only raises it; the fallback reads the newest succeeded run).
  - "how an owner who has really reduced the rows gets back to live": RESOLVED (D6, last sentence).
  - "Add a 'save again after a row slow-down' case": RESOLVED (4.8).
- skeptic-design-1.md #4: "**Four slots per backend are shared by all accounts, with nothing per owner.** [...]"
  - Bound per owner: RESOLVED (D5, 3 per owner). Justify the pool claim: RESOLVED (withdrawn in D5). Test for another owner's schedules: RESOLVED (4.2, live spec lines 119-121).
- skeptic-design-1.md #5: "**The cost at the account limit is not stated.** [...]"
  - Figures: RESOLVED (cost table in Context). "Task 4.13 must name the 1,000-row case": RESOLVED. "If the figure is not acceptable, that goes back to the owner": RESOLVED for this gate (Risks: reported to the driver).
- skeptic-design-2.md #1: "**On the day of the deploy, a pipeline known to be too big can still be saved as live.** [...] Let D6 use the largest of those two columns when `last_run_max_rows` is empty, together with the stored root rows. Do it in code, not as an `UPDATE` in V178 [...] Add the case to 4.5 or 4.8."
  - Fallback in code: RESOLVED (D6, now from `pipeline_runs`, which round 3 asked for in place of the two columns).
  - Test case: RESOLVED (4.8 "a big pipeline from before V178 whose newest run failed").
- skeptic-design-2.md #2: "**A live run that reads too many rows and then fails is never slowed, or is slowed and accepted again.** [...] Say in D6 and D8 which outcomes count. [...] Bring the spec's "last successful run" in line, and add a blocked and a failed run to 4.8."
  - D6 and D8: RESOLVED. Spec: RESOLVED (live spec lines 40-41 and 94-96). 4.8: RESOLVED ("rows from a failed and a blocked run").
- skeptic-design-2.md #3: "**Two scenarios in the `pipeline-scheduler-runtime` delta contradict the change** [...] Limit it to a schedule that is not live, and add one for `live`. [...] Limit it to schedules that are not live and name the live cap, or refer to the retention in `pipeline-run-execution`."
  - "Scheduler-fired run is recorded as scheduled": RESOLVED (lines 22-24, and 26-28 for `live`). "Run history stays capped": RESOLVED (lines 77-79).
- skeptic-design-3.md #1: "**Apply the edits that were lost, and check each file afterwards.** [...]"
  - a. "`specs/live-pipeline-schedules/spec.md`: line 40 [...] and lines 89-91 [...] must follow D6 and D8 [...] Add the scenario for a big pipeline from before the change": RESOLVED (lines 40-41, 94-96, 55-57).
  - b. "`specs/pipeline-scheduler-runtime/spec.md`: lines 22-24 only for a schedule that is not live, plus a scenario for `live`; lines 73-75 refer to the retention in `pipeline-run-execution`": RESOLVED (lines 22-28, 77-79).
  - c. "`tasks.md` 4.8: rows from a failed and from a blocked run, and a big pipeline from before V178": RESOLVED (all three in 4.8).
  - d. "`measurements.md` line 21: the 10 x 1,000-row line still stands after a blank line, outside its table": RESOLVED (now inside the table, after the 500-row line).
- skeptic-design-3.md #2: "**The D6 fallback is empty when the last run failed.** [...] Read the figures from the newest succeeded, non-dry row of `pipeline_runs` (`row_count`, `step_row_counts`) instead of, or in addition to, the two columns. Include a failed newest run in the "before V178" test case of 1c [...]"
  - RESOLVED (D6 text, checked against the code above; 4.8 names a failed newest run; live spec line 56 "whether or not a failed run came after it").

### Criterion drift
Unchanged: none stated in any round.

### Verdict: CONFIRM

The artifacts agree with each other, with the owner's decisions and with the code I read. No earlier request is open.

### Non-blocking notes

- **"A read refused for its size" must not be coded as "a `SourceReadLimitException` that is not `busy`".** I suggested that in round 3, and it is wrong. `SourceReadLimits.isLimitError` also covers Twitch and OAuth sign-in messages, a source
  switched off by a flag, a refused TLS setting and a stored setting out of range. A Twitch pipeline whose sign-in expired would then be slowed for "too many rows" and stay refused until a run succeeds. Use an explicit list of size messages, and
  add a non-size refusal to the 4.8 case as the opposite check. Look through the cause chain too, as `SourceReadRefusal.fromThrowable` does: a joined source fails inside a step.
- **Wording for a size refusal.** It may have been bytes, not rows. The notice should say the source is too large to read, not name a row count nobody measured. The live spec does not mention this case; one clause at lines 40-41 would do.
- **Fallback limit.** Old runs are pruned, so a pipeline with ten or more failed runs, and its last success over a day ago, may have no succeeded row left. It is then allowed until its first run, which D8 catches. Acceptable; the spec scenario says "stored".
- **Precision of `next_run_at`.** Postgres keeps microseconds, and Java's clock can give nanoseconds. Arm the next timer from the value the claim returns, or truncate, or the next `next_run_at = expected` misses once.
- **Still open from rounds 2 and 3:** tell the owner the three figures (about 128 GB of write-ahead log a day for one full owner account at 1,000 rows, about 10 full owner accounts at 100 rows on a small database, 50 live runs being about 4 minutes of history at 5 s),
  and keep `measurements.jsonl` and `browser.jsonl` outside the lane scratch, which is removed after the merge.
- `measurements.md`: the memory sentence ("and at 1,131 MB ... in every case") is garbled.
