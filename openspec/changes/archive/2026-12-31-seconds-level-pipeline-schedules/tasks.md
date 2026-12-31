## Standing Constraints

- [C1] Secrets: never read, search or print an env file, `scripts/concertino/.concertino.env` or `.claude/settings.local.json`; never dump an environment. A refused call is parked, not retried another way.
- [C2] Red first: write and commit the failing test's raw output (`red-run/*.txt`) before the fix. A guard is labelled as a guard and shown failing on a deliberate fault.
- [C3] Test rules: the cheapest test that sees the fault; one theme and one size per check; at most 45 s of new browser test time; extend existing files first; new browser files named by feature.
- [C4] One run per code version through `gate-run.sh`; at most 2 test workers, `nice -n 19`, `sbt -J-Xmx6g`, `HELIO_TEST_JVM_XMX=2g`.
- [C5] Lane database `helio_hel2258` only, exported in the same command as any server, test or probe that touches a database.
- [C6] (retired: HEL-2276 is merged) No edits to `pipelineRunFanout.ts`, `pipelineRunRecord.ts` or `PipelineRunStreamRoutes.scala`; in `PipelineRunRegistry.scala` only the two watching members (HEL-2276 owns them).
- [C7] No push, PR or CI run until the driver gives the slot. No session link anywhere.

## 1. Backend: claim and tick

- [x] 1.1 Red: two scheduler services on one database start one due schedule twice; save the output
- [x] 1.2 `claimDue` on `PipelineScheduleRepository`; the scheduler submits only after a claim; remove the post-run bookkeeping (D2)
- [x] 1.3 Red, then fix: a slow run or auto-run delays the next tick (D3); `tickAndAwaitRuns()` for specs

## 2. Backend: live schedules

- [x] 2.1 V179: `is_live`, index, `last_watched_at`, `slowed_from`, `slowed_reason`, `pipelines.last_run_max_rows`, `live` in the CHECK
- [x] 2.2 `ScheduleCadence` and `LiveScheduleRules` (D1, D6)
- [x] 2.3 `LiveScheduleConfig` with its env variables, documented in the env-vars skill
- [x] 2.4 `TriggerSource.Live`: budget and concurrency exemption, `insertLiveRun`, background claim budget, no audit entry per run (D5, D11)
- [x] 2.5 Run retention for live runs apart from the others (D11)
- [x] 2.6 `LiveScheduleActor` with its places per owner and backend, the widened candidate query, late binding, `Main` wiring (D4, D5)
- [x] 2.7 `put` checks, the field-wise upsert, the tier limit under the owner lock, `live-limits` route (D7)
- [x] 2.8 `slowToMinute`: tick pass first, check before the config gate, `last_run_max_rows` from every read, step and result (D6, D8)
- [x] 2.9 `LiveScheduleGuard` at every call site of D9
- [x] 2.10 Watching: registry members, stamps on stream, tick, panel status and write; the 60 s period (D10)
- [x] 2.11 Wire fields, `schemas/`, shared fixtures, API contract skill, package READMEs (D12)

## 3. Frontend

- [x] 3.1 Schedule types, services and `live-limits` read
- [x] 3.2 Dialog: minimum, limit text, provider hint, notice; chip marker (D13)
- [x] 3.3 `live` trigger source label and badge in run history and the home timeline
- [x] 3.4 "Live" badge in the panel header, from Output metadata and panel status (D12, D13)
- [x] 3.5 helio-mcp types and tool descriptions

## 4. Tests

- [x] 4.1 Claim: two services, one database, many due rows, cron and interval: each starts once
- [x] 4.2 Timing with a test clock: due time, no drift, slow run waits, no replay, places taken before claiming; one owner's slow runs do not delay another owner's
- [x] 4.3 No live schedule: the statements of a tick are the same as on main
- [x] 4.4 Budget: live runs leave the 10 per 60 s and the 3 concurrent runs untouched, and the reverse
- [x] 4.5 Rules: every step type and source kind is on exactly one side; each limit at its edge
- [x] 4.6 Limits in the API: tier 0, last place taken in parallel, enable toggle, disabled not counted; a claim during a `PUT` runs once
- [x] 4.7 Refusals through step add, enable, duplicate, source add, draft save, patch set, undo; editor wording; allowed edits still work
- [x] 4.8 Slow-down: tier drop, too fast before its first run, oldest kept, steps, sources, rows; misconfigured AI step; rows from a failed and a blocked run; save again after a row slow-down is `409` until a smaller run succeeded; a read refused for its size; a big pipeline from before V179 whose newest run failed; notice cleared
- [x] 4.9 Watching across two registries on one database; 5 minutes idle; wake on open; anonymous does not count
- [x] 4.10 History caps, no audit entry per run, one alert event for repeated breaches
- [x] 4.11 Schemas and wire: optional fields absent as well as present; public responses carry no `live`
- [x] 4.12 Jest: dialog, chip, badge, trigger label; helio-mcp tests
- [x] 4.13 `measurements.md`: two backends, 10 pipelines at 5 s with 100 and with 1,000 rows: database, memory, rows and bytes a day, source change to `succeeded`
- [x] 4.14 After HEL-2276 is merged: change to screen with 1, 3 and 10 live pipelines, and requests a minute

## 5. After the merge of main

- [x] 5.1 Red: a run that changes one row, or none, rewrites every saved row (row ids change); two writers of one node
- [x] 5.2 D14: the write, the version, V179's page space; root and step nodes, runs and backfills
- [x] 5.3 Together with HEL-2276: one row changed through the new write gives a fresh joint answer and a fresh filter check, for a step and a root; a run that changes nothing still tells the page, and the page settles
- [x] 5.4 D16: `runs/latest` counts as watching; one sentence on rolled-back refusals in the API contract skill
- [x] 5.5 D15: ten schedules with one slow run, main's scheduler against ours, and ours under processor load
- [x] 5.6 Log per table again on the finished code: 100 and 1,000 rows, changing and not, wide rows, 10 minutes; Postgres processor time; disk space watched

## 6. At most 1 MB per run

- [x] 6.1 Red, then D17: the fact, the reason and its words; API, form, helio-mcp text, API contract skill; edge at exactly 1,048,576 bytes; two saved tables add up
- [x] 6.2 Slow-down after a run that grew past it, refusal until a smaller run, a pipeline from before the change, a failed run changes nothing
- [x] 6.3 Measure 10 pipelines saving just under 1 MB each, all rows changing: log a day, processor time; the same with "Keep each run's rows" on

## 7. Last round before the push

- [x] 7.1 Red, then D19: live runs store no copy; other runs do; the option's help text and the history's words
- [x] 7.2 No `version` in a rows answer for a table without a version row; `ORDER BY id` where `markWatched` locks; `PublicRouteOwnerIdLeakApiSpec` back under 400 lines
- [x] 7.3 The rollout text in D14 and Risks: HEL-2276 is in the release before this one
