## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Commit read: `b29f9fabd797534383fc80588b9c41beeaf70c63`, clean tree. No suite was run. Scope: D14, D15, D16, task group 5 and the deltas `node-snapshot-persistence` and
`joint-run-reads`, against the code, HEL-2276's design (D13 and "For HEL-2258") and the owner's decision. Backend paths are relative to `backend/src/main/scala/com/helio/`.

### What I verified (with evidence)

- **D14, the one lowest write.** `overwriteRowsActionRendering` is the only insert into `node_snapshots` in the main code. The run chain (`RunSucceededWritesChain`) and the backfill (`PipelineRunBackfill`) both reach it
  through `replaceForOutputs`, which takes the pipeline guard first, so the promised order (guard, version row, rows) fits.
- **D14, the queue.** The database runs READ COMMITTED (`show default_transaction_isolation`). A second writer waits on the version row, and each later statement sees the first writer's rows. For a new node, `ON CONFLICT DO NOTHING`
  waits for the other insert, and the `SELECT ... FOR UPDATE` after it sees the row. No deadlock: the pipeline row, then the version row, in both writers.
- **D14 against HEL-2276's list.** 1: `raise` moves from right after the guard to the end, but the lock is still taken first and both commit together, so the mark never lags. 2: skipping it for an unchanged write is allowed. 3: `row_index` stays gapless.
  4: covered by 5.3 (step and root), except note 2. 5: the registry is unchanged. 6: tasks 5.5 and 4.14. The mark's second half (id of row 0) covers a first write, an emptied table and a delete by V174's trigger.
- **D14, rights.** `helio_privileged` has UPDATE on `node_snapshots` in the lane database (`has_table_privilege`), from V38's default privileges, the same source as today's INSERT. The indexes hold only pipeline, node and row number, so
  updating `data` alone can stay in the page, as the design says.
- **D14, figures.** They match the lane's raw lines (`wal/split.jsonl`): 187.4 -> 56.3 and 1,744.5 -> 655.4 KB/s with fillfactor 45; 132.3 and 1,594.2 without it (29 % and 9 % saved); unchanged 12.6 and 16.8. 143.7 and 54 GB a day are what the owner was told.
- **D15, the cause.** `main`'s `PipelineSchedulerService.fire` works out the next time from `now`, taken at the start of the tick, after the run has ended, and the tick waits for all runs. One slow run therefore moves all of them. The design calls this
  likely, not proven, and 5.5 tests it. The 1.5 s average follows from 3 places, 5 s and 10 schedules. The 2.5 s to the card is in HEL-2276's `measurements.md`.
- **D16.** `latestRun` checks access (`findByIdShared`) before anything else, and `markWatched` already does nothing without a live schedule and at most one stamp in 30 s. In the web app only the fallback (`pipelineRunRecord.ts`) calls the route, so no
  list or Home page would keep schedules fast. At one pipeline a second, even 100 pipelines are read well within 5 minutes. Dashboard-only viewers get 404 there and are stamped by the panel-status route.
- **Deltas.** Both keep every standing scenario. The new sentence in `joint-run-reads` (an unchanged write MAY keep the version) agrees with D14. `openspec validate --strict` answers "is valid".
- **Owner's decision of 2026-12-29:** every run, not only live ones; the 1,000-row limit stays; V179; version raised; double disk space stated. All present.
- **Rollout probe.** Scratch table in `helio_hel2258`, dropped afterwards; four rows in two batches; a writer without a version lock holds its delete and insert open for 2 s while D14's statements run. Twice the same result: rows 0 and 1 from the old writer, 2 and 3 from
  the new one, no error. Controls: D14's writer alone stores all four of its rows; two of today's writers end in a unique-key error, not a mix. See note 1.

### Stated selection criterion
none stated. (As before: "the ticket's criteria under the owner's ten decisions", with a reason per decision.)

### Prior change requests

Since round 4 only `design.md`, `proposal.md`, `tasks.md` and the two new deltas changed (`git diff 303086c82 HEAD`), apart from V178 becoming V179. I read the places named below again.

- skeptic-design-1.md #1: "**Standing specs would contradict the change.** [...] Add MODIFIED deltas for each requirement that is contradicted or whose contract grows, and list them in the proposal." — RESOLVED (all named capabilities have a delta and are listed; the two
  specs that D14 touches were added in the same way).
- skeptic-design-1.md #2: "**A misconfigured live pipeline never reaches the D8 check.** [...] State where the check runs so that it comes before the config gate, and what `recordUnrunnable` does for a live schedule [...] Say too whether a refused live run leaves a run row. Add a case to 4.8." — RESOLVED (D8; scheduler-runtime spec, last scenario; 4.8).
- skeptic-design-1.md #3: "**The row rule forgets what it learned.** [...]"
  - "Say where the rows-read figure is kept and make `PUT` use it, covering secondary sources of joins, unions and lookups": RESOLVED (D6).
  - "say which run counts when the newest one failed": RESOLVED (D6).
  - "how an owner who has really reduced the rows gets back to live": RESOLVED (D6, end).
  - "Add a "save again after a row slow-down" case": RESOLVED (4.8).
- skeptic-design-1.md #4: "**Four slots per backend are shared by all accounts, with nothing per owner.** [...]" — bound per owner: RESOLVED (D5). Pool claim: RESOLVED (withdrawn). Test: RESOLVED (4.2).
- skeptic-design-1.md #5: "**The cost at the account limit is not stated.** [...]" — figures: RESOLVED (cost table; see note 3). 1,000-row case in 4.13: RESOLVED. "If the figure is not acceptable, that goes back to the owner": RESOLVED (`ticket.md`, owner decision 2026-12-29).
- skeptic-design-2.md #1: "**On the day of the deploy, a pipeline known to be too big can still be saved as live.** [...]" — fallback in code: RESOLVED (D6). Test case: RESOLVED (4.8).
- skeptic-design-2.md #2: "**A live run that reads too many rows and then fails is never slowed, or is slowed and accepted again.** [...]" — D6 and D8, the spec, and 4.8: RESOLVED, all three.
- skeptic-design-2.md #3: "**Two scenarios in the `pipeline-scheduler-runtime` delta contradict the change** [...]" — RESOLVED, both (lines 22-28 and 77-79).
- skeptic-design-3.md #1: "**Apply the edits that were lost, and check each file afterwards.** [...]" — a, b, c and d: RESOLVED.
- skeptic-design-3.md #2: "**The D6 fallback is empty when the last run failed.** [...]" — RESOLVED (D6 reads the newest succeeded, non-dry `pipeline_runs` row).
- skeptic-design-4.md: CONFIRM, no change requests. Its note on reads refused for their size is now in the live spec.

### Criterion drift
Unchanged: none stated in any round.

### Verdict: CONFIRM

D14 to D16 fit the code, HEL-2276's rules and the owner's decision, and the tasks can show whether each works. Note 1 is a wrong statement in the design. It does not change what is built, and what follows from it is rare and short, so I do not refuse for it. It must be corrected before the final gate.

### Non-blocking notes

1. **Correct D14's sentence "The previous release's `raise` waits on the same row, so a rollout is safe".** The newest release tag, v0.10.8, ends at V175 and has no `NodeSnapshotVersions` (`git grep` in the tag finds nothing). If no release is cut before this lands, the backend
   that still runs during the rollout does not wait. My probe shows what can follow for a table over one batch (200 rows, or less when rows are wide): saved rows that mix two runs, with no error, where today one of the two runs fails. It needs two runs of one pipeline, one on each release,
   writing the same node at the same moment. The next run repairs it, because it compares contents. Say this in D14 and in Risks, or tell the driver to release HEL-2276 first.
2. **Two existing tests must change, for a good reason; name them in 5.2.** `NodeSnapshotVersionsSpec` "give them a new version every time, and roll it back with them" writes the same rows twice, and `JointReadPriceApiSpec` "be raised by a run, and by the backfill of an Output added later" runs the
   same data again. Both expect a new version and go red under D14. Give the second write different rows, keep the assertion, and add the opposite one (equal rows keep the version). Do not make the write raise always to turn them green.
3. **The cost table will be out of date.** Its "Finished" column (140 GB a day) is the write before D14. The ticket wants the measured cost of the fastest setting, so put 5.6's figures there and redo the text on small databases ("more than 300 GB a day").
4. **Behind a proxy that holds streams back, the 10-second line does not hold.** The page reads each pipeline every 30 s there, or less often with more than 30 pipelines. That is HEL-2333's accepted behaviour, but owner decision 10 names no such exception. Add it to Risks and tell the driver.
5. **How to update.** `INSERT ... ON CONFLICT DO UPDATE ... WHERE differs` looks like a short way to do step 2, but it locks every row it does not change, which writes log and breaks "writes no row". Keep a separate update and insert. Compare with `new::jsonb::text`, not with the text the code
   rendered, which has other spacing and key order.
6. **V179 is already applied in `helio_hel2258`** (the table has no fillfactor there). Editing it changes its checksum, so make the lane database new before 5.2. This is also the first UPDATE on `node_snapshots`; V174 grants SELECT and DELETE by name, so add `GRANT UPDATE` the same way.
7. **A node named by neither step nor root** does have a version row today: `raise` uses the pipeline's first root. Keep that call, or drop the sentence. No production caller takes this path.
8. **D16:** stamp right after the access check, also when the answer is "no runs yet", and never let a failed stamp fail the read (as in `DashboardPanelStatusService`).
