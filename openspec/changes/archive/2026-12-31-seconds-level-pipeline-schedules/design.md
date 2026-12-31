## Context

`PipelineSchedulerActor` ticks every 30 s and arms the next tick only when every run the tick started has ended.
`PipelineSchedulerService` lists due rows, checks for an active run, then submits: no claim, so two backends can both start
one due run. `AutoRunWakeActor` (HEL-1167) already shows the pattern to copy: in-memory timers, an atomic claim in Postgres,
the tick as the backstop. Owner decisions are in `ticket.md` (comment 1), measurements in `measurements.md`.

**Cost at the account limit** (10 pipelines at 5 s, desktop; `measurements.md`). *Finished* is task 5.6: the finished code with
D14, one backend, default tick. *Before* is the same method on the write that replaced every row. Rows are ten short columns
(about 250 bytes); "wide" adds a 5 KB column.
| Rows per pipeline | rows changing per run | database log, before / finished | a day while watched, finished | Postgres CPU, one core |
|---|---|---|---|---|
| 100 | all | 187 / 60 KB/s | 5 GB | 1.7 % |
| 100 | about 5 % / none | - / 21 and 10 KB/s | 1.7 and 0.8 GB | 1.6 and 1.3 % |
| 1,000 (the most allowed) | all, over 10 minutes | 1,745 / 593 KB/s | 49 GB | 3.1 % |
| 1,000 | about 5 % / none | - and 1,659 / 49 and 11 KB/s | 4 and 0.9 GB | 3.5 and 3.2 % |
| 100, wide | all / about 5 % / none | - / 1,467, 87 and 18 KB/s | 121, 7 and 1.5 GB | 3.3, 1.8 and 0.7 % |

Over the 10 minutes the log stayed level (567 to 670 KB/s a minute) and `node_snapshots` stayed at 17.2 MB with indexes.
Updates that stayed in their page: all of them for short rows. **The log follows the bytes that change, not the row count,** so
D17 bounds the bytes. The most a full owner account may save (10 pipelines just under 1 MB each, all rows changing; task 6.3):
| "Keep each run's rows" | 1,000 rows of 1 KB | 200 rows of 5 KB | Postgres CPU, one core |
|---|---|---|---|
| off | 166 GB a day | 188 GB a day | 3.7 and 5.3 % |
| on | 689 GB a day (349 without full-page images) | 871 GB a day (374) | 7.7 and 7.3 % |

Backend memory, measured before D14 (task 4.13): 858 to 1,131 MB.

Unwatched, runs fall to a twelfth. Each pipeline makes 17,280
runs a day at 5 s; run history keeps at most 60 of them, and each Output writes 17,280 history points a day (12 to 15 MB with
indexes, planned 11), thinned hourly to about 1 MB. An earlier small-database
proxy was about 5 times slower than this desktop, so 100 pipelines at 5 s with 100 rows would take most of such a database's one
shared core; that is 10 full owner accounts, or 33 full beta accounts. 25 pipelines at 1,000 short rows, all changing, would
write about 120 GB a day.

## Goals / Non-Goals

**Goals:** the ticket's criteria under the owner's ten decisions.
**Non-Goals:** HEL-2276 (decision 9), HEL-2259, HEL-2045. A failing live pipeline is not slowed (see Risks).

## Decisions

**D1. What is live.** An `interval` schedule under 60 seconds. V179 adds `is_live` as a stored generated column:
`kind = 'interval' AND expression ~ '^0*[1-5]?[0-9]s$'`. `60s` and every `m`/`h`/`d` value are not live. The Scala
predicate `ScheduleCadence.isLive` is checked against the column by one table-driven test. A partial index covers
`enabled AND is_live`.

**D2. One claim for every scheduled run.** `PipelineScheduleRepository.claimDue(id, expectedNextRunAt, now, next)` is one
`UPDATE ... SET next_run_at, last_run_at WHERE id AND enabled AND next_run_at = expected AND next_run_at <= now AND NOT
EXISTS (an open run of the pipeline) RETURNING`. Only the backend that gets the row back submits. `next` is computed before
the claim, so the bookkeeping after a run goes away. An active run leaves the row due, as today. If a backend dies between
claim and submit, that one occurrence is lost; the next runs. This covers cron and interval schedules at any speed.

**D3. The tick does not wait for runs.** `tick()` completes when claims are done; claimed runs continue on their own with
their errors logged, and the auto-run pass is detached the same way. Specs that need the runs to end use a separate
`tickAndAwaitRuns()`. The heartbeat, reaper and in-process guard keep working because they are keyed by run.

**D4. Live timing: `LiveScheduleActor`, one per backend.** It holds one timer per enabled live schedule and never submits
without D2's claim. It learns schedules from:
- the tick's existing candidate query, widened to `due OR never computed OR is_live`: still one statement per tick, so
  nothing is added to the database when no live schedule exists;
- a direct message after a schedule write on this backend (the `AutoRunDeadlineWake` late-binding shape).
The other backend learns at its next tick; until then the first one fires alone. After a failed claim it re-reads the row:
moved on, it arms the new time; deleted, disabled or no longer live, it drops the timer; `next_run_at` empty, it computes one with a
compare-and-set; still due because a run is open, it tries again after 1 s. So a run slower than its interval
makes the next one wait, and at most one run of a pipeline is ever queued. `next` is the due time plus the period, or `now`
plus the period when that has passed, so times do not drift and missed ones are not replayed.

**D5. A bound of their own.** `TriggerSource.Live` (`"live"`, V179 widens the CHECK). Live runs skip the 10-per-60 s budget and
are not counted in the owner's 3 concurrent runs. Their bounds:
- the tier limit, 5 s, and one open run per pipeline, checked again in the admission transaction (`insertLiveRun`, under the
  owner advisory lock);
- **per owner, 3 executing per backend**, so one account's slow provider (a REST read may take 60 s, a paged one 120 s) holds only
  its own schedules back;
- per backend, 16 executing (`LIVE_RUNS_MAX_CONCURRENT`). A run holds a database connection only while it writes (about 15 ms at
  100 rows), not while it waits for a provider, so this bounds memory and bursts, not the 5-connection pool. Six accounts with
  three hanging reads each could still fill one backend for up to 2 minutes; the other backend takes over (see Risks).
A schedule without a free place waits **before** it is claimed, so the other backend can take it. Places go to the oldest due
schedule whose owner has one free. Live runs use `ClaimBudget.background()`, like other runs nobody waits for.

**D6. Rules in one place: `LiveScheduleRules`, pure.** Input: enabled step kinds, root kinds, kinds of sources read by a join,
union or lookup, row count. Output: reasons, each with a code and a plain sentence.
- Steps reuse `PipelineCostEstimator`'s four op sets, so its coverage spec also forces an answer for every new step type;
  an unknown op is refused.
- Sources: a hand-written allowed and refused set (`bigquery`, `snowflake`, `gcs`, `s3`). A spec requires every
  `ConnectorRegistry` kind and local kind to be in exactly one, and every `billedPerRead` kind to be refused. Unknown is refused.
- More than 20 enabled steps.
- More than 1,000 rows, from `pipelines.last_run_max_rows` (V179): the largest number of rows any source read (root, or the source
  of a join, union or lookup), any step, or the result held. A successful real run writes its figure. A failed or blocked run may
  only **raise** it, and only past 1,000, from whatever it had read by then; a read refused for its size counts as past 1,000. While it is empty, code (not a migration `UPDATE`, which
  forced row-level security can silently turn into nothing) uses the largest of the row count and step counts of the newest
  succeeded, non-dry `pipeline_runs` row (`pipelines.last_run_*` is emptied by a failed run) and the stored rows of dataset and webhook roots. A pipeline with none of these is allowed until its first run. An owner who has
  reduced the rows runs the pipeline once, at any speed or by hand; a success lowers the figure, and the message says so.

**D7. Schedule writes.** `PipelineScheduleService.put` checks an enabled live schedule: under 5 s is `400`; a rule or the tier
limit is `409` with code `LIVE_SCHEDULE_NOT_ALLOWED`. The limit is counted inside the upsert transaction, after the
pipeline lock and under an advisory lock on the owner, so two parallel requests cannot both take the last place. Disabled
schedules are not counted or checked; enabling one is a `PUT` and is. `GET /api/pipeline-schedules/live-limits` answers
`{minIntervalSeconds, maxLive, usedLive}` for the form. `LIVE_SCHEDULES_MAX_FREE/_BETA/_OWNER` default to 0/3/10.

The upsert updates only the user's fields. `next_run_at` is cleared in SQL when the cadence differs from the stored row and is
otherwise left alone, so a claim made meanwhile is not undone. `is_live` is not part of the Slick row that is written.

**D8. Setting a schedule to 1 minute.** `slowToMinute(id, judged, reason)` sets `expression = '1m'`, `slowed_from`,
`slowed_reason` (V179) and `next_run_at`, only if the row is still live and still stores `judged`, the interval the verdict was
about (an owner's save landing in between wins, and is judged at the next tick or claim), and writes one audit entry. It runs
when:
- the tick finds, among live schedules, one that is too fast or over its owner's tier limit (one query, only when any exist; the
  oldest by `created_at` keep their place). The tick does this **before** it hands live schedules to the actor, so a stored `1s`
  never fires at 1 s. This handles today's schedules at the first tick after deploy; the migration changes none;
- a claimed live schedule breaks a rule of D6. `PipelineSchedulerService` checks this before `RunConfigGate` and before `submit`,
  because the config gate records a failed run without ever reaching the executor. No source is read, no model called, no run
  record made. The definition cannot gain an excluded part afterwards: D9 refuses it while the schedule is live;
- a live run ended, in success, failure or a block, with more than 1,000 rows by D6's count.
Any `PUT` by the owner clears the notice. A pipeline that passes D6 but fails the config gate still records a failed run, with
trigger source `live`, through `insertLiveRun` and D11's retention.

**D9. Refusing definition changes.** `LiveScheduleGuard` runs only when the pipeline has an enabled live schedule, and refuses
only what the change **adds**, so edits to an already refused pipeline still work. `409`, code `LIVE_SCHEDULE_REFUSED`, naming
only what the caller sent; a non-owner is told to ask the owner. Call sites, which cover the REST API, helio-mcp, patch sets,
proposals and undo:
- `PipelineStepWriteChecks.checkAdd` and `checkUpdate` (enable, new secondary source), shared with the patch-set resolver. The
  resolver leaves the step **count** to the apply when an earlier edit of the set touched the pipeline (`GraphChecks.Skip`), so a
  set that deletes one step and adds another is applied. The edits of a set are still judged **in order**, each against what
  the earlier ones left: at the limit, a delete listed before the add is accepted and an add listed before the delete is
  refused (the set as a whole is not counted);
- `PipelineStepWrites.duplicateStep`, `PipelineRootWrites.addRoot` (before an inline source is created);
- `DraftSaveService.saveCore` (resulting definition against the stored one), restore included;
- patch-set undo and rollback go through `addStep`/`updateStep`. Rollback restores a state that was allowed. Undo is refused
  in `PatchSetUndoConflictCheck` before it changes anything, with the step count taken from the definition the whole undo
  results in.
New pipelines (create, proposals) have no schedule. A change that races a schedule write is caught by D8 before it runs.

**D10. Who is watching.** `pipeline_schedules.last_watched_at`. Each backend stamps the live pipelines that have an open event
stream here (`PipelineRunRegistry.watchedPipelineIds()`, agreed with HEL-2276): at a pipeline's first subscriber and on each
tick. `DashboardPanelStatusService` stamps for signed-in viewers of a shared dashboard. A write also stamps. A stamp is skipped while the stored one is under 30 s old. All of it is gated
by the actor's in-memory set of live pipelines, so it costs nothing when there are none. With no stamp for 5 minutes the period
is 60 s. A stamp on an idle one sets `next_run_at` to the earlier of itself and the last run plus the interval, and wakes the
actor. Both backends read the same column. Public pages have no signed-in stream and do not count. What is open is a
dashboard, to a signed-in user: the pipeline's own page does not count by itself, because it opens an event stream only
once a run has been started from it (the third evaluation saw 45 s of an open page leave the pipeline unwatched).

**D11. History.** `deleteOldRuns` treats live runs apart: the newest 50 live runs plus the newest 10 failed ones, and today's rule
unchanged for the others, which live runs can no longer push out. Output history keeps its hourly thinning, and payloads their per-tier cap at write.
No `pipeline.run.submit` audit entry for a live run (owner decision 8).

**D12. Wire.** The schedule response gains optional `slowedFrom` and `slowedReason`. `GET /api/outputs/:id` and each panel-status
item gain `live`: an enabled interval of 60 s or less, or a cron expression whose five fields each match every value (so `*/1 * * * *`
counts like `* * * * *`). Public responses do not carry it.

**D13. UI** (DESIGN.md binds).
- Dialog: 5 s minimum before saving, the server's message for the rest, the tier limit and use from D7, a provider hint for
  REST, SQL and Twitch roots, and the notice. The chip shows a "Slowed" marker with the reason as its title.
- Badge: the shared `StatusChip` with its dot, text "Live", in the panel header next to the title. In a compact panel only the
  dot stays, with the text for screen readers. No animation.
- helio-mcp: descriptions and types.

**D14. Write only changed rows** (owner, 2026-12-29). For every run and backfill, in `overwriteRowsActionRendering` (the one lowest
write), inside the rows' transaction and after the pipeline guard:
1. *Queue:* insert the node's `node_snapshot_versions` row if it is missing (`ON CONFLICT DO NOTHING`), then `SELECT ... FOR UPDATE` it. Two runs of
   one pipeline can write together (a manual and a live one); without this lock an in-place write could mix their rows. HEL-2276's
   `raise`, on main, does this by always writing, before its delete: so a write of the release before this one (which contains
   HEL-2276, the owner's order) waits for this lock, and this write waits for it. v0.10.9 is out and contains it.
2. *Delete* rows from `row_index = n` up. *Per batch* (sizes as today, text still built one batch at a time): update rows whose content differs, insert missing ones.
   Row numbers stay gapless from 0.
3. *Raise the version once at the end*, only if step 2 changed, added or removed a row. HEL-2276 remembers one thing under it, whether a column may be filtered,
   and equal rows give the equal answer. The version row created in step 1 is new anyway.
- *What "differs" means:* the stored text of the JSON (`data::text`), not `jsonb` equality, which calls `1` and `1.0` equal and would keep the old spelling.
- *Why no page waits:* pages follow the run's `succeeded` event and its id, never the version or the rows. An unchanged run still sends it, writes
  its last-run time and history point (what dashboard-only viewers follow), checks alerts and assertions, and the joint read answers.
- *V179:* `ALTER TABLE node_snapshots SET (fillfactor = 45)`. It only changes the table's settings: no row is moved, no long lock. With free
  space in the page an update stays there and touches no index. Without it, changing rows saved only 9 to 29 % of the log; with it, 62 to 70 %.
  Old pages fill up by and by. Price: the saved rows take about twice the disk space.
- A call naming neither step nor root keeps today's delete and insert of every root-bound row (the version is the first root's, as
  today). No production caller takes this path.
- Each batch is one statement holding a separate update and insert (never `ON CONFLICT DO UPDATE`, which locks every row it leaves alone),
  so HEL-2272's bound on round trips holds.
- *Measured on a probe* (10 pipelines at 5 s, KB/s of log, today -> D14): 100 rows all changing 187 -> 56, 1,000 rows all changing 1,745 -> 655,
  unchanged 174 and 1,659 -> under 20. The finished code matches it (task 5.6, cost table above). A sorted table whose order
  moves rewrites every row that moved.

**D15. The 10-second line and the late runs** seen once by HEL-2276 (runs 10 to 15 s apart on main's scheduler). Its harness had raised the run
limits. The cause is the one D3 removes: main's tick waits for all ten runs, and the next times count from the start of a tick, so one slow run
moves all of them. *Shown by task 5.5* (2026-12-30): ten 5 s schedules, 100 rows; one pipeline's run held about 6 s by a lock on its version row,
four times; gaps between run starts over about 90 s after warm-up. The desktop was busy with other work throughout (load average 16 to 21).

| Scheduler | the other nine: gaps, p95, max, over 5.5 s | the held pipeline: max |
|---|---|---|
| main `3cdbbe15c`, 1 s tick, run limits raised | 204; 6.84 s; 10.94 s; 36 (every hold moved all nine) | 6.85 s |
| ours, default tick and limits | 226; 5.07 s; 5.11 s; 0 | 5.98 s |
| ours, and two more busy processes | 226; 5.03 s; 5.07 s; 0 | 5.96 s |

What can still make a run late here, and by how much:
- its own previous run is still going (one at a time, D4), or the owner's 3 places are taken: with ten live pipelines on one backend, every
  run must take under 1.5 s on average. That time is the provider's, which decision 10 leaves out;
- a busy machine or database pool: the loaded case above was not late, at that load.
Budget from source change to screen for a watched pipeline: up to 5 s to the next start, the run itself, up to 2.5 s to the card (HEL-2276). Task 4.14
measured it with 1, 3 and 10 pipelines: slowest 7.6 s over 317 changes, none over 10 s, runs 5.0 s apart (`measurements.md`).

**D16. Watching behind a proxy that holds streams back.** There the page reads `GET /api/pipelines/:id/runs/latest` every 30 s (HEL-2333), and its stream
may never reach us. That route stamps the pipeline as watched, like the panel-status route, gated the same way. An agent polling it
counts too: harmless, it only keeps a schedule at the speed its owner set.

**D17. At most 1 MB of saved rows per run** (owner, 2026-12-30: "Limit to 1 MB per run", with the same notice as the row limit).
- *What counts:* the rows of all saved tables of the pipeline together, as the database stores them: `sum(pg_column_size(data))` over its `node_snapshots`
  rows; the limit is 1,048,576 bytes. That is the size the database log follows, long values are counted compressed as they are stored, and nothing is turned
  into text a second time. 1,000 ordinary rows are about 0.3 MB for each step that has Outputs.
- *Where:* one more fact in `LiveScheduleFacts.input`, one more reason (`too-much-data`) in `LiveScheduleRules`. So it holds wherever the row limit holds: setting
  or enabling a schedule (API, form, helio-mcp), and the check before each live run (D8). The figure is read from the rows that are saved now, so no column and no
  migration is needed, it is right for pipelines from before this change, and a smaller successful run clears it.
- *A run that grows past it* saves its rows once; before the next run the schedule goes to 1 minute with the notice. A failed run saves nothing and changes nothing.
- *Cost:* one query per check, over at most 1,000 rows per saved table: it is skipped when the row limit already refuses, and that limit is judged first.
- *Not counted:* the copies kept by "Keep each run's rows" (opt-in, at most 1 MB per table, stored compressed). Task 6.3 measured
  them: they are the larger part of the log (cost table).

**D19. Live runs store no copies of their rows** (owner, 2026-12-30: "Don't store copies"). With "Keep each run's rows" on, a run whose trigger
source is `live` skips `nodePayloadRepo.writeAction` in `RunSucceededWritesChain`; its history point is written without a payload. A live schedule that
is idle (once a minute) is still a live run and stores none either. One that was set to 1 minute is an ordinary scheduled run and stores copies again.
Copies that exist stay until the normal retention. The option's help text says that live runs keep only their numbers, and so does the
history where it explains a point without rows, so nobody waits for them.

## Risks / Trade-offs

- [A live pipeline whose source keeps failing retries every interval] → bounded by D5 and D11; reported, not changed.
- [Many accounts with hanging providers fill a backend's 16 places] → needs six accounts at once on one backend; logged when
  a schedule waits more than its interval.
- [About 50 GB of log a day for one full owner account at the row limit with short rows, all changing, while watched (D14; 144 GB
  before)] → the owner chose this, told 54 GB.
- [The row limit does not bound bytes] → D17 limits a live run to 1 MB of saved rows: 166 to 188 GB of log a day at the most for
  one full owner account (the owner was told about 170).
- ["Keep each run's rows" on a live pipeline at the 1 MB limit writes 689 to 871 GB a day on this desktop, about 350 to 370
  without full-page images] → the owner's answer is D19: live runs store no copies.
- [A run now reads the saved rows to compare them] → 5.6 records the processor time of Postgres beside the log.
- [During the rollout two runs of one pipeline write the same node at the same moment, one on each release] → safe: v0.10.9, the release before this one,
  contains HEL-2276, whose `raise` writes the version row first and so waits for D14's lock, and the reverse.
- [Behind a proxy that holds streams back the page reads every 30 s] → HEL-2333's accepted limit; the 10-second line does not hold there.
- [During a deploy the old revision still runs its unclaimed 30 s tick] → minutes long, today's behaviour.
- [Alert baselines over the last N runs cover less time] → unchanged rule; a test shows one event for repeated breaches.
- [The 10 s line with several pipelines needs HEL-2276] → proven for the backend now, end to end after it is merged.

**D18. What a run does to an open card** (third evaluation). Live runs made three older behaviours happen every 5 s.
- *Busy state:* only a request a person is waiting for disables a button or says "Loading...". A run's, a poll's or a
  status change's refresh is marked `background`; after 1 s the refresh button shows a spinner and stays enabled. A press
  made meanwhile is queued, and a "Load more" pressed meanwhile is sent at once.
- *Loaded rows:* a refresh reads as many rows as were loaded (up to 1,000, the most a live pipeline may hold) as reads of
  200, the joint read's own cap, all asked for in one turn so they travel in one request. Above 1,000, the first page.
  The joint read's price and caps are unchanged: a read costs what it did, so a panel with 1,000 loaded rows costs 5
  reads a refresh instead of 1 (60 a minute at a 5 s schedule, of 1,200).
- *One run:* both rows routes answer `version`, a digest of the node's mark (D13 of `shared-run-event-stream`), taken
  before and after the read. Pages with different `version` or `total` are read again, three times at most. A table with no
  version row answers no `version`: pages without one agree with each other on the total alone, which is right because any
  write makes the version row, so a page read after a write differs from one read before it.
- *"Load more"* asked for offset `page * 50` after a first page of 200, so it repeated rows 50 to 249 (on main). It now
  starts after the loaded rows, and reads them all again when `version` has moved.

## Planner Notes

Self-approved: 50 live and 10 failed live runs kept, 3 live runs per owner and 16 per backend, the 1 s retry, the env names,
`live-limits`. Watching means a dashboard open to a signed-in user (D10); the pipeline page does not count. The driver split
the ticket: HEL-2276 delivers decision 9.
