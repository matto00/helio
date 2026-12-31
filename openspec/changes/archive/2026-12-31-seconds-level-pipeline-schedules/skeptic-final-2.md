## Skeptic Report — final gate (round 0, skeptic-final-2.md)

Reviewed `bdaff68a943506f89ee1821d58896eb41c0db729`. Its code is that of `8a88d9362`: the last commit only adds evaluation 5 and three ticks in `tasks.md`. Base: main `54ae81e3b`, still the head of `origin/main`.
`skeptic-final-1.md` confirmed `d63edac91`; I read it as a claim, reviewed the commit after it line by line, and checked the rest where it touches that commit.

### The commit since the last final review

| Part | What I found |
|---|---|
| Live runs store no copies (D19, owner) | One condition on the run's trigger source, in the only place in the backend that writes copies. The history point is still written, in the same transaction as the saved rows. |
| No `version` without a version row | Safe for a page that reads in parts: every write makes the row, so a read after a write differs from one before it. A write during one read still gives that read a name of its own. |
| Lock order in `markWatched` | `ORDER BY id FOR UPDATE` in the locking part of the statement. It has no test, and `changed-files.md` says so; the ordering is enough by reading. |
| Order between this release and the one before | Four tests, both directions, step and root. They fail with the lock removed (`red-run/d19-rollout-guard.txt`). They rest on HEL-2276 being in the release before this one, which is the owner's order. |
| Words | Help text, history, API reference, both schemas, helio-mcp and the spec deltas say the same. |

Red runs read for the three behaviour changes: the copy test fails with "2 was not equal to 1", the `version` test and three text tests fail before the code.

### On the running app

Lane database, one backend, an owner account, 450 rows, "Keep each run's rows" on.

| Step | Result |
|---|---|
| manual run | point with a copy |
| version row deleted | rows answered without `version` |
| live run, nothing changed | point with its numbers, no copy; `version` is back |
| live run, all rows changed | no copy; new `version`; three pages agree on it and hold one run's values only |
| nobody watching for 10 minutes | still a live run, once a minute, no copy |
| schedule set to 1 minute | ordinary scheduled run, stores a copy again; the first copy is still there |
| adding an AI step while live | 409 `LIVE_SCHEDULE_REFUSED`, names the step, says to slow the schedule first |
| adding a row limit step while live | accepted |

The AI step is the case the earlier review could not try live.

### Acceptance criteria and owner decisions

| Criterion | Evidence |
|---|---|
| On an open dashboard within 10 s | `measurements.md`: slowest 7.6 s over 317 changes (read, not repeated); this commit adds no work to that path |
| A slow run does not pile up | `claimDue` refuses while a run is open; `LiveScheduleEngineSpec` and `LiveScheduleRunSpec` in the full run |
| Limits hold in the API and the form | the refusal above; tiers, 5 s and 1 MB tried by the earlier review |
| Two backends start a run once | one atomic claim; `PipelineSchedulerClaimSpec`; I ran one backend |
| History stays bounded | live runs now add no copies; run and point retention unchanged |
| Cost in the design | cost tables in `design.md`. With D19 the "off" row is the most a live account can write: 166 to 188 GB a day |

The two newest decisions are built as answered: no copies for live runs, and all other runs keep them. The order after the release is for delivery.

### Gates

| Gate | Result | Source |
|---|---|---|
| `sbt testFull` | 17,143 passed, 0 failed, 27 cancelled | record `backend-full` on `8a88d9362`; log read, the new tests are in it |
| frontend jest (pipelines, panels), helio-mcp, lint, format, types, build, schemas, scala-quality, test-rules, tokens, openspec | pass | records `eval5-*` on `8a88d9362`; logs read |
| spot check: live refresh, history window, history option | 74 passed | run by me, record `skeptic2-spot` |

These scripts have no `run-gate.sh`; `gate-run.sh` was used, as the brief says.

### UI

I looked at the history window and the option's help text at 1280 and 390 px in both themes. The new sentences use the existing note style, wrap well and are readable in light and dark. No page errors and no refused requests.

- `/home/matt/Development/helio/.concertino/runs/HEL-2258/evidence/openspec/changes/seconds-level-pipeline-schedules/evidence/skf2-point-d-light.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2258/evidence/openspec/changes/seconds-level-pipeline-schedules/evidence/skf2-point-p-dark.png`

### Verdict: CONFIRM

For this code on this base. After the release and the merge of main it needs the planned re-check, including whether V179 is still free.

### Non-blocking notes

- The panel badge says "Live" for a schedule of exactly 1 minute, but its runs are ordinary ones and do keep copies (`live: true` at `1m` on the app). Someone who reads "Live runs are the exception" beside such a badge expects no copies and gets them. Harmless; "Runs faster than once a minute" would be exact.

### Clean-up

Servers stopped, both ports free. The 2 accounts I created are deleted with their rows (0 pipelines, schedules, sources, dashboards and saved rows left; the 1 remaining user was there before). There is no `fixtures.sh` here, so their ids are in
`/home/matt/Development/helio/.concertino/scratch/HEL-2258/skf2/created-users.txt`. Full backend suites run by me: none.
