## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `e0e0a37aed15cc47f30d87589ae1b005feef6c5a`. The review base was resolved live with `resolve-review-base.sh` (main/origin) to `1173de3a4775eed7073d9deb73d96d8beaa30457`. The diff touches only test code: two spec files, two new support files (`e2e/support/hel2029-share-view.ts` and `e2e/support/hel2029-scroll-perf.ts`), and the change artefacts. There is no `frontend/**` change, so the UI/design step does not apply.

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/hel2029-background-e2e-flakes/HEL-2151`.
- **Owner ruling amend-c15 is real**: `.concertino/runs/HEL-2151/events.jsonl` has `escalation.raised` on line 26 and `escalation.answered` on line 27, with `"answer":"amend-c15"` and `"answer_source":"human"` (escalation id `HEL-2151-1797300031251-92e8dd`). design.md D5a and tasks.md C15 match that ruling.
- **AC1, root cause, checked against the CI logs themselves and not only the committed excerpts**:
  - `gh run view 49427694105 --log | grep -c WaitForProtectedSequenceCompletion` gives 7, which matches the claim of 7 native captures in that run.
  - The committed hit lines show the stuck renderer: main thread in `futex_do_wait` at about 0 CPU, a gdb frame `cc::LayerTreeHost::WaitForProtectedSequenceCompletion` reached through `base::WaitableEvent::Wait`, and Vite answering every pending URL with `200` in 1-26 ms.
  - The same lines record `pause: DID_NOT_RETURN` and `crashed:false`.
  - Classifying this as H3 (browser compositor deadlock, not product and not Vite) is supported by the evidence.
  - It also explains why the test reached 3 minutes: the traced call's pre-call snapshot never returns, so only the test timeout ends it.
- **Post-fix CI probe** (`gh run view 49431857605 --log`):
  - 11 `HEL2151-VDONE` lines, each with 60 opens.
  - `recoveredStalls:1` in exactly two of them (b-untraced w0 and f-traced w1); every other line has 0.
  - This matches measurements.md (660 opens, 2 recovered stalls, 0 viewer failures).
  - The probe imported the shipped `openShareView`/`shareScreenshot` (`git show 760adff5e:e2e/support/hel2151-verify.ts`).
- **No probe left on the branch**: `ls e2e | grep -c hel2151` gives 0.
- **No timeout was raised**: both specs went from `test.setTimeout(180_000)` to `90_000`. The single retry is `MAX_ATTEMPTS = 2`.
- **Amended C15 teeth, my own test with no try/catch** (spec at `/home/matt/Development/helio/.concertino/scratch/HEL-2151/skeptic-final/tests/skeptic.spec.ts`):
  - Setup: run from scratch against the shipped helpers, tracing as configured, 90 s timeout. A wrapper browser installs an init script that spins the viewer's main thread forever 200 ms after the canvas attribute appears.
  - I ran it twice and got the same results both times. Second run:
    - First open blocked, so a single stall: `HEL2151-STALL {"step":"SKEPTIC 1","attempt":1,...}`, then `SKEPTIC-OPENED {"contexts":2,...,"annotations":["hel2151-share-view-stall"]}`. The test passed in 13.5 s, and the stall was recorded rather than silent.
    - Both opens blocked, so a double stall: the test FAILED in 17.5 s in total, including teardown and trace save, with `Error: SKEPTIC 2: the share-view renderer stopped answering 5000 ms after load (attempt 2 of 2)`. That is one reopen and well under the 90 s bound.
  - Unlike the executor's mutation, which caught the error, this is the real failure path, teardown included.
- **AC2, does the guard hide a real slowdown?**
  - The retry fires only when a trivial `evaluate` gets no answer for 5 s.
  - A product block of 5 s or more on every open fails both attempts, as the double-stall run shows.
  - A shorter block is answered and passes, just as it did before this change.
  - A stall after the open is wrapped in `bounded` (15 s, rejects, no retry). The executor's late-stall mutation shows it failing in 15 s, and I read the code to confirm it does not retry.
  - What the guard can hide is an intermittent hang of 5 s or more, at most once per test. The CI gdb evidence attributes that to Chromium, every occurrence prints `HEL2151-STALL`, and the owner accepted this in amend-c15.
- **AC3, scroll check**:
  - The CI data support "noise from load work". 18 main runs print `{"longTasks":0,"maxMs":0}`. The cold-context probes found zero long tasks inside the scroll window on both gradient and plain boards.
  - The new check records from navigation, waits for a quiet main thread, then takes the median of 3 per-pass maxima, counting only tasks that overlap the scroll window.
  - My own mutations, reproduced twice:
    - `every-scroll-60ms`: median 65, per pass [65,62,68]. **FAILS.**
    - `rAF-55ms-while-scrolling` (a per-frame paint-like cost): median 57, per pass [58,57,57]. **FAILS.**
    - `first-pass-only-120ms`: median 0, per pass [121,0,0]. Passes (see the notes below).
- **AC4, local, both runs mine**:
  - `--repeat-each=10 --workers=2`, nice 19, lane DB `helio_hel2151`, servers on 7583/10490.
  - color-kind: `40 passed (4.6m)`.
  - editor-share: `60 passed (4.1m)`, every `HEL2029-PERF` line `medianMs:0`.
  - measurements.md's before figures are 3.8 and 3.7 min, so the growth is small.
- **PR CI on HEAD** (run 49447172199, rerun):
  - Every e2e shard is green except e2e (12), which is still `in_progress` on the orchestrator's rerun.
  - In job 152224198937, editor-share passed, its share views took 7.5-7.6 s each, and the perf line was `{"medianMs":0,"perPassMaxMs":[0,0,0]}`.
  - In job 152224200013, the four color-kind tests passed in 17.1-18.3 s.
  - No `HEL2151-STALL` line appeared.
- **Static gates on the 4 touched e2e files**:
  - `eslint --max-warnings=0`: exit 0.
  - `prettier --check`: clean.
  - `npm run check:e2e-types` (`tsc -p e2e/tsconfig.json`): exit 0.
- **Cleanup**: stopped with `stop-servers.sh`, which printed `STOPPED ports=7583,10490`. Neither port is listening afterwards.

### Verdict: CONFIRM

### Non-blocking notes
- The median of 3 passes by design does not catch a cost paid only once, such as a single 120 ms task on the first scroll pass (per pass [121,0,0] gives median 0). The ticket allows a median, and HEL-2029's own D5 design tolerates one long task (it switches the pinned fill to the fallback). Even so, a regression that makes only the first scroll janky would now pass. If that ever matters, assert `max(perPass) <= 2 x budget` alongside the median.
- `openShareView` does not bound its pre-open `goto` and canvas-attribute wait in the way it bounds the post-open calls. A stall before the canvas attribute appears would fall through to the 90 s test timeout instead of retrying. In 660 CI opens every stall came after the attribute, so this is theoretical, and the timeout is now half of what it was.
- `evaluation-2.md` is untracked in the worktree (`git status`: `?? .../evaluation-2.md`). The orchestrator should commit it with the delivery artefacts.
- PR CI e2e (12) is still running on the orchestrator's single allowed rerun. Merge readiness depends on it going green.
