## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit `ecc4f0071a465dcb046b20658ee4a3fe4f303ee5`, base `ca0b532479c1ac0ace6ec66d132fec6335edfc0f` (resolved live).
Everything below was run by me unless it says "read".

### No gap that needs another design change was found

### What I verified (with evidence)

**Acceptance criteria**

| AC | Evidence |
|---|---|
| A run ending between the read and the stream opening is picked up, first connect and return | `connect()` compares after the accepted stream (`pipelineRunFanout.ts:173-196`). `e2e/hel2269-run-while-stream-opens.spec.ts`: 9 of 9 (three repeats). |
| Frontend only, no migration | Diff stat: `frontend/`, one new e2e spec, one docs note, the change directory. |
| Red on main | I ran `pipelineRunFanout.streamGap.test.ts` with main's `pipelineRunFanout.ts` substituted in memory: 5 of 5 fail. Green on this commit. The e2e red (`red-e2e-2.txt`, 2 failed) I read only. |
| Existing rules hold | 1,102 tests in 132 suites pass (panels services, hooks, state, insight, provenance; session; dashboard tabs). I read the diffs of the four changed test files: request counts and clocks changed, no notification count did. |
| Rows still being stored | D5 code and tests; `run4-large.txt` 9 of 9 against `before-large.txt` 3 of 3 failed (both read). |
| Cost | Live: two `runs/latest` reads on a first connect, one per reconnect. Six pipelines: 73 requests, no 429. `hel1774` counts read only (90 before, 90 after). |
| `hel1575` at least 20 repeats, unchanged | `:117` 20 of 20 with 2 workers. The spec and its helper are not in the diff. As the evaluator says, this alone does not discriminate: 80 of 80 passed on main locally too. |
| `usePipelineRunEvents` assessed | `changed-files.md`, task 1.6. Report only, as scoped. |

Gates: typecheck, ESLint on the changed areas and Prettier pass. Full jest was read from the final commit's hook output
(1,427 and 13,910 passed, exit 0).

**D3 (new to a gate): sound.** The `finally` aborts the comparison on every end of its stream, and `reconcile()` checks the signal
after `json()`, so an old answer cannot be applied. Every end except a close leads to a connect that compares again. A run already
waiting for its event survives the reconnect.

**D6 (new to a gate): sound.**
- *Second run in the 500 ms, told exactly once.* My jest probe crosses 8 end times (0 to 600 ms after the first event), 4 delays
  from record to event and 3 stream-accept delays: 96 orders. The second run is told once in each, the observed id ends on it, and
  no timer is left. Also once each for: a listener that joins during the delay, leave and return inside the delay, a refused
  reopening, and a failed run in the delay. 101 of 101. Output:
  `/home/matt/Development/helio/.concertino/runs/HEL-2269/evidence/.concertino/scratch/HEL-2269/sk-final/probe.txt`.
- *Same case live.* The second run's end was followed by one rows read about 2.5 s later, and the new row showed 2.9 s after the
  run ended. This matches the stated cost.
- *First update not delayed.* The listeners are called in the event handler, before the timer is set. Live, the rows requests of
  three pipelines ending together went out about 400 ms before any stream was reopened.
- *Several ending together.* Live, three pipelines each got their rows, their own reopening and their own comparison. In jest,
  seven do.
- *The reason for 500 ms holds.* Six pipelines over HTTP/1.1, the delay altered only in the served module:

  | Delay | CPU | New rows shown on pipelines 0, 1, 2 |
  |---|---|---|
  | 500 ms | normal | 914, 311, 227 ms |
  | 500 ms | slowed 6 times | 742, 588, 614 ms |
  | 0 ms | normal | 5,415 ms, 885 ms, not within 10 s |

  One run of each.

**Once per run and the baseline.** I read the four paths that announce. A run is told a second time only when it was told from the
record as `succeeded` and its own event then arrives, which is the D5 exception. The two known orders in which the observed id
steps back do not cause a second telling, because the comparison checks the announced runs, not only the last id.

**UI.** No component or style file changed. I looked at a three-panel dashboard after live updates (dark theme, 1440 px): normal,
all rows current. No theme comparison was made, as nothing visible changed. The console showed only a 401 and 404s. I take them
to be the pre-login session check and the `runs/latest` answer of never-run pipelines; I did not trace the URLs.

Servers stopped with `stop-servers.sh`; ports 7701 and 10608 are free.

### Verdict: CONFIRM

### Non-blocking notes
- MINOR: a never-run pipeline now probably logs two 404 lines in the browser console on a first open instead of one, because the
  read happens twice. The user sees nothing.
- MINOR: the comment in `waitForEvent` ("names a newer run") is not always exact, as evaluation-2.md says. Not worth a round.
- Someone who edits data twice within about half a second of a run's end sees the second change about 2.5 s late, where main showed
  it almost at once. design.md states this; it is the main user-visible price of D5 and D6 and belongs in the PR text.
- `evaluation-2.md` is not committed yet.
