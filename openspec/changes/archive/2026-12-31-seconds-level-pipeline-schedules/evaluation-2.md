## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed `66c2b4447c14b1d47635d3348512a3f2c5bc342a`: the changes since `85c64d8ed`, on top of the full review in `evaluation-1.md`.
Not counted as findings, as instructed: the full backend suite on the final code, decision 9 and task 4.14 (all wait for HEL-2276).

### Phase 1: Spec Review — PASS

Issues: none that block. Both change requests are done, and `design.md` D8 and D9 say what the code now does.

1. **Undo at the step limit: fixed.** The count now comes from the definition the whole undo leaves, walking the edits in the order the undo
   does. The checks on step types and sources are unchanged. My probe from cycle 1, on the running app: a live pipeline with 20 steps, swap one step,
   undo. The undo now answers `200` and the pipeline has its 20 original steps again (it was `409`, "21 enabled steps").
2. **Slow-down only for the judged interval: fixed.** `slowToMinuteInternal` also requires `expression = <judged>`. All three callers pass the
   interval their verdict was about.

### Phase 2: Code Review — PASS

Issues: none that block.

| Gate | Result | Source |
|---|---|---|
| backend, affected packages | 3,255 passed, 0 failed, 6 cancelled | reused `backend-affected-review1`; hash matches, log read |
| frontend, `features/pipelines` and `features/panels` | 7,544 passed | reused `frontend-affected-review1`; hash matches, log read |
| lint, format, typecheck, schemas, scala-quality, test-rules, tokens, openspec, frontend build | pass | run by me through `gate-run.sh` |

- The red run (`red-run/review-1-red.txt`) shows the five new backend cases failing and the other 23 passing; `frontend-faults-3.txt` shows the
  two new frontend cases failing. The three race tests put the owner's save exactly between the verdict and the write, at each place
  a verdict is made, so they would catch the fault coming back.
- `LiveScheduleRefusalSpec.makeLive` now switches off every other schedule first. That only frees places under the tier limit of 10 for the
  shared test user, and hides no fault.

### Phase 3: UI Review — PASS

Issues: none.

- A live schedule's chip now shows its interval at 1440, 1280 and 1024 px, with the next run in the title. At 390 px it shows both. At 800 px it
  collapses to its icon, as the existing rule for narrow pages says. A slowed schedule's chip still shows "Every 1m" and "Slowed".
- The notice for a too-fast schedule now ends "save an interval of 5 seconds or more", checked in both themes at 1280 px.
- No page errors.

### Overall: PASS

### Non-blocking Suggestions

- **A correction to evaluation-1.** It said a patch set refused at its second edit answers `409` after the first edit is undone. The set I had tried
  is refused before anything is applied. When an earlier edit touches the same pipeline, the step count is judged during the
  apply. Then the answer is `200` with the applied edits marked `rolledBack` and the message in `failure`, which is how this route already
  reports every failure during an apply. The steps are unchanged afterwards. The API contract skill and the spec say
  `409 LIVE_SCHEDULE_REFUSED` for every write path, so add a sentence on this one case to both.
- A normal schedule's chip at 1280 px still shows only the next run ("Every 30m" is 1 px wide). That is older than this change.

Clean-up: servers stopped, the 3 accounts I created deleted with their rows (3 users, 11 pipelines, 0 schedules, as before). Full
backend suites run by me: none.
