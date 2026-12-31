## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed `85c64d8edff83587af96b0bd65783b8e61b6bd1d` against base `43f1d4a9e`.

### Phase 1: Spec Review — FAIL

Issues:
- An allowed undo on a live pipeline is refused, with a false step count (change request 1). This breaks "Changes that add
  nothing excluded SHALL work as before" in `specs/live-pipeline-schedules/spec.md`.
- A slow-down can overwrite a schedule the owner has just saved (change request 2, small).

Everything else in decisions 1 to 8 and 10 is there. Decision 9 and task 4.14 are open, as expected: "a source change shows on an
open dashboard within 10 seconds" is proven only as far as `succeeded` (4.0 s at most in `measurements.md`), not on screen.
Constraints C1 to C7: the diff touches none of HEL-2276's three files, and only the two agreed members of `PipelineRunRegistry.scala`.

### Phase 2: Code Review — FAIL (change requests 1 and 2)

**Gates**
| Gate | Result | Source |
|---|---|---|
| `sbt testFull` | 16,926 passed, 0 failed, 27 cancelled | reused (executor, `536e022b6`, same code key); log read |
| root and frontend jest | 1,446 and 14,335 passed | hook log of the last frontend commit, read; no frontend change since |
| lint, format, typecheck, frontend build, schemas, scala-quality, test-rules, openspec | pass | run by me through `gate-run.sh` |
| spot check: claim, live routes, live run, slow-down specs | 33 passed | run by me |

**The places named as expensive**
- *Two backends, one claim.* `claimDue` is one conditional `UPDATE` on the expected `next_run_at`; the spec holds two services at
  the same point with the same stale row, and its red run shows the double start. The raw two-backend measurement has 0 due times
  claimed twice in 142 and 141 claims. My 32 s of overlapping same-speed saves and pauses against a running `5s` schedule: gaps
  4.98 to 5.06 s, no overlapping runs.
- *Write paths.* I followed every caller that writes a step or a root: step add, update, duplicate, root add, draft save, patch-set
  apply, undo and rollback. All are guarded; create makes a new pipeline, which has no schedule. Live over HTTP: AI and
  `upsertsource` adds are `409 LIVE_SCHEDULE_REFUSED` and nothing is stored. A two-edit patch set refused at its second edit
  is `409` and the first edit is undone.
- *Tier limit.* Three parallel saves for a beta account's last place gave 200, 409, 409. A tier drop slowed all three at the
  next tick, with one audit entry each (4 slow-downs, 4 entries, counting the stored `1s` one).
- *Row-level security.* I ran the upsert, use count and admission SQL as a role without bypass, in a rolled-back transaction. The
  owner's statements work; a stranger sees 0 rows, updates 0 rows, and the insert is refused by the policy.
- *Public responses.* Share page in both themes and sizes: 10 API answers each time, none with `live`, no badge.
- *Admission.* Only `ScheduledRunFire` passes `live`; no route takes a trigger source from the caller. `insertLiveRun` checks the stored
  schedule again (enabled, live, 5 s or slower, within the tier, no open run).
- *V178.* Applied to filled tables in a rolled-back transaction, as a table owner without bypass: schedule rows unchanged, all 119
  runs kept, `is_live` right for `0s`, `1s`, `5s`, `007s`, `59s`, `60s`, `90s`, `1m`, `2h` and cron.

### Phase 3: UI Review — PASS

Looked at in dark and light at 1280 and 390 px: owner and viewer dashboards, the public page, the slowed chip, and the dialog (live, under
minimum, not in plan, slowed; the too-many-steps refusal in dark at 1280 only). Also 1440, 1100 and 768 px: no sideways overflow. Both badges show for the owner
and a dashboard-only viewer. Pausing the schedule by keyboard removed both badges on return to the dashboard. No page errors. The
console showed only the browser's own lines for refused requests (`404` for no schedule, the expected `409`, and `429` from my own fast page loads).

### Overall: FAIL

### Change Requests

1. **Count what an undo removes as well as what it puts back.**
   `backend/src/main/scala/com/helio/services/patchsets/PatchSetUndoLiveCheck.scala:44-65` only adds: a deleted step counts +1 and a
   step switched off counts +1. It ignores steps the same undo removes (edits whose op is `create`) or switches off (edits that had
   switched a step on). So the "more than 20 steps" test sees too many.
   Reproduced on the running app: a live pipeline with 20 enabled steps; a patch set deletes one step and adds a `limit` step (`200`, still
   20 steps); `POST /api/patch-sets/:id/undo` answers `409 LIVE_SCHEDULE_REFUSED` "The pipeline would have 21 enabled steps". It would have 20.
   Probe: `/home/matt/Development/helio/.concertino/runs/HEL-2258/evidence/openspec/changes/seconds-level-pipeline-schedules/eval-undo-probe.mjs`.
   Fix: subtract 1 for each `pipelineStep` `create` edit whose step still exists and is enabled, and for each `update` edit whose prior
   state was disabled and whose step is enabled now. Keep the checks on step types and sources as they are.
   Test: extend `LiveScheduleRefusalSpec` ("A patch set") with this swap at 20 steps: the undo succeeds and the definition is back.
   Show it red first. The two existing undo refusals must still pass.

2. **Slow only the schedule that was judged.**
   `slowToMinuteInternal` (`PipelineScheduleLiveOps.scala:50-65`) matches on `enabled AND is_live` only. The verdict comes from an earlier read
   (`LiveScheduleEnforcer.enforceLimits`, `ScheduledRunFire.fireLive`). If the owner saves another allowed live interval in between, that
   save is overwritten with `1m`, and the notice is false: "was faster than 5 seconds", with `slowed_from` `10s`. The window is
   milliseconds, and I found it by reading, not by hitting it. It is a lost owner write, and one condition closes it.
   Fix: pass the judged expression (add it to `LiveLimitRow`; `schedule.expression` in `fireLive`) and require
   `AND expression = <judged>`. A row that no longer matches is judged again at the next tick or claim.
   Test: in `LiveScheduleSlowSpec`, read the limit rows for a stored `1s`, save `10s`, then slow with the old verdict: the row stays `10s` with no
   notice and no audit entry.

### Non-blocking Suggestions

- A patch set that lists the add **before** the delete is still refused at 20 steps, because each edit is judged in order. It fails safe, but
  design D9 says such a set "is judged on its result". Either say that order matters, or count the whole set.
- `frontend/src/features/pipelines/types/pipelineStepWire.ts:238` still says `TriggerSource` is in `PipelineRunService.scala`; it moved
  to `TriggerSource.scala`.
- Missing spaces: `PipelineStepWriteChecks.scala` (`ServiceError =ServiceError.NotFound`), the import in `DraftSaveService.scala`
  (`PipelineRunService,PipelineService`), and "HEL-2258).`completedAt`" in `schemas/pipelines/pipeline-run-record.schema.json`.
- The slowed notice for a too-fast schedule ends "fix that, then save the interval you want". There is nothing to fix there but the interval.
- At 1280 px the header chip of a normal schedule shows only "next ...", with the interval squeezed out. This change did not touch that rule,
  but for a live schedule the interval matters more than a next time shown to the minute.

Clean-up: servers stopped, the 8 accounts I created deleted with their rows (the lane database is back to 3 users, 11 pipelines, 0
schedules). Full backend suites run by me: none.
