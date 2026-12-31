## Skeptic Report — final gate (round 0, skeptic-final-1.md)

Reviewed `d63edac91a193dfeec23f18a2d217add8d2439e9` against main `54ae81e3b` (still the head of `origin/main`; V179 is free there).
Not judged, as instructed: whether live runs should store the copies of "Keep each run's rows" (open with the owner).

### Acceptance criteria

| Criterion | Evidence |
|---|---|
| A change is on an open dashboard within 10 s | Read, not repeated: `measurements.md`, 317 changes with 1, 3 and 10 pipelines, slowest 7.6 s. Seen by me: values kept moving on the board and in the fullscreen table. |
| A slow run does not pile up | Code: `claimDue` refuses while the pipeline has an open run, and `nextLive` drops missed times. Specs: `LiveScheduleEngineSpec`, `LiveScheduleRunSpec`. |
| Limits hold in the API and the form | My probe, below. |
| Two backends start each due run once | Code: one `UPDATE ... WHERE next_run_at = expected ... RETURNING`. `PipelineSchedulerClaimSpec` with its red run; measured with two backends, 0 due times claimed twice. I ran one backend. |
| History stays bounded | On the app: a live pipeline kept 50 live runs and its one manual run. Output history thinning is unchanged. An `on_run` insight keeps its hourly throttle, and its no-model attempts reuse one row. |
| Measured cost in the design | `design.md` cost tables, with the 1 MB limit. |

### What I tried on the running app

Lane database, one backend, beta, free and owner accounts.

- `4s` and `004s`: 400. `005s`, `60s` and `* * * * *`: accepted. A paused `1s` is accepted, enabling it is 400.
- Beta: three live schedules, the fourth is 409 with the plan message. Free: 409.
- Starts of three live pipelines were 4.98 to 5.02 s apart. Beside them the owner still got exactly 10 manual runs a minute (the 11th was 429).
- An editor could add an ordinary step to the live pipeline, and could not change its schedule (404).
- Tier dropped to free: at the next tick all three were `1m` with the reason, no further live runs, one `pipeline.schedule.slow` audit entry each and none per live run.
- Saved rows grown to 1.3 MB: the schedule went to `1m` with the notice, `5s` was then 409, and after one smaller run `5s` was accepted and the notice was gone.
- After minutes of in-place writes the saved tables had the exact row count, numbers from 0 without gaps, and the values of one run only.
- 20 s of an open board with four live pipelines cost 8 requests.

Not tried live: refusing an AI step. My request had an invalid config and was answered 422 first. I read the guard at every write path, and `LiveScheduleRefusalSpec` covers it.

### Code

- *Row security.* The first `UPDATE` of `node_snapshots` has its grant and policy; `helio_privileged` has the rights every new statement needs. Owner-context statements only read tables their policies allow.
- *Changed rows only.* The version row is locked before the rows, the text is compared, and the version rises only on a change, in the same transaction. The guards have a committed run in which they fail on a planted fault.
- *Exemption from the run limits.* Only the scheduler sets the `live` trigger source, and the live limits are checked again when the run is admitted.

### Gates

| Gate | Result | Source |
|---|---|---|
| Full backend suite on `f6900d653` | 17,135 passed, 0 failed, 27 cancelled | log read |
| Affected backend specs, frontend jest, lint, types, format, schemas, build on this code | pass | records and logs read |
| Spot check: four jest files (live refresh, badge, dialog, change signals) | 38 passed | run by me, record `skeptic-live-jest` |

The pinned scripts have no `run-gate.sh`; `gate-run.sh` was used, as the brief says.

### UI

Looked at: the board at 1280 px in both themes, and at 390 px as owner (light) and viewer (dark); fullscreen, Home, the pipeline page before and after a manual run, the live dialog and the slowed notice (dark).
The badge is the shared chip, reads well in both themes, and becomes a dot in the padding of the narrow card, whose title keeps its two lines. The slowed notice is clear and names the cause.
No page errors. The only refused requests came from my own page loads, right after seeding with the same account.

- `/home/matt/Development/helio/.concertino/runs/HEL-2258/evidence/openspec/changes/seconds-level-pipeline-schedules/evidence/skf-board-1280-dark.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2258/evidence/openspec/changes/seconds-level-pipeline-schedules/evidence/skf-slowed.png`

### Verdict: CONFIRM

This rests on the planned full backend run on the exact code that is pushed.

### Non-blocking notes

- `PublicRouteOwnerIdLeakApiSpec.scala` grew from 374 to 404 lines, just past the 400-line guide.
- `markWatched` locks several schedule rows in no fixed order. Two backends stamping the same pipelines at the same moment could deadlock; one stamp then fails, is logged and is repeated at the next tick. `ORDER BY id` before `FOR UPDATE` removes it.
- I agree with evaluation 4: answer no `version` for a table that has no version row yet, instead of a digest of the row id alone.
- After a manual run, the pipeline page keeps showing that run ("8 seconds ago") while live runs go on. It is as on main, and only more visible now.

### Clean-up

Servers stopped. The 5 accounts I created are deleted with their rows (1 user, 0 pipelines, 0 schedules, 0 saved rows left). The pinned scripts have no `fixtures.sh`, so the exact ids are in
`/home/matt/Development/helio/.concertino/scratch/HEL-2258/skf/created-users.txt`. Full backend suites run by me: none.
