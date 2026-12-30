## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit 98852437249a10a7c0ab02e28c4372e662c93eb3 against live base bb2a5dafcfc738aab9ccf78e1e2f2752346d17bf.

### Phase 1: Spec Review — FAIL
- C5 ("judged on what git reports, never on elapsed time"), design D7 ("a slow machine makes it later, not red") and the spec's
  "SHALL judge what git reports, not how long it took" do not hold for the live self-test case. See change request 1.
- Everything else matches: the setting reaches all 15 checkout steps (11 of 11 `ci.yml` jobs; 4 of 5 `e2e-slow.yml` jobs,
  `nightly-result` has none). No container job, no reusable call. No permission, secret, checkout input, other workflow or
  product change (C4). The three driver rulings in ticket.md are followed and written down.

### Phase 2: Code Review — FAIL

**Gates.** The recorded runs were reused (`gate-run.sh check` answered REUSE for lint, format:check, check:ci-checkout-stall,
selftest:nightly, selftest:ci-main-reuse and check:precommit-ci-parity). I read the logs of all 18 records: every exit is 0
and every log matches its recorded hash. The hook's jest run: 144 suites / 1448 tests and 1432 suites / 14351 tests passed
(`commit2.log`). No backend or `frontend/**` file changed.

**Own probes**

| Probe | Result |
| --- | --- |
| Self-test, its own node process paused 3 s (SIGSTOP by exact PID) once git runs | red in 3 of 5 runs: `exit 128, requests 0, ... Operation too slow` |
| Same probe, `r.requests > 0` removed | 6 of 6 green, all with `requests 0` |
| Limit key misspelled in `ci.yml` (`GIT_HTTP_LOW_SPEEDLIMIT`), 5 s cap | guard rule red, live `ci.yml` case red (killed at the cap), `e2e-slow.yml` still green |
| Guard: time removed, empty, lower case, an expression; `GITHUB_ENV` or container `env` override; reusable call; upper-case `SSH-KEY` | all 8 red |
| Guard: `GIT_HTTP_LOW_SPEED_LIMIT: 1` | green (suggestion below) |
| After every probe, including the killed one | no leftover temp dir or git process, both mutated files restored |

**Evidence.** Red, green, mutation and busy-machine files are byte-identical to the captured output. The checkout count (351)
matches the raw list. The busy-machine run did not find the fault because the test's process always got its turn within the
one second that git waits.

Issues: change request 1. Test level (a node self-test), size, naming, clean child environment and cleanup are fine.

### Phase 3: UI Review — N/A
CI and workflow files only.

### Overall: FAIL

### Change Requests
1. **`scripts/check-ci-checkout-stall.selftest.mjs`, the `gaveUp` condition (`!r.capped && r.requests > 0 && r.code > 0 && ...`):
   remove `r.requests > 0`.** Git's one-second limit runs in git's process, but `requests` is counted in the test's own node
   process. If node gets no CPU for about a second after git connects, git gives up correctly, node then sees git's exit
   before it has parsed the request, and the test is red with `requests 0`. That is a red CI run on a busy machine with a
   correct setting. Git's text `Operation too slow` for that loopback address already proves the point. The count may stay in
   the message as information, or go. Then show it: rerun with the test's process paused
   (`/home/matt/Development/helio/.concertino/scratch/HEL-2319/eval/pause.mjs <selftest> 3000 6`) and save the raw output next to
   `busy-machine.txt`. Also show again that a missing or misspelled key is still red.

### Non-blocking Suggestions
- The guard accepts any limit above 0. `1` passes, yet D2 says the value must be above git's keep-alive traffic of about
  1 byte/s. A minimum such as 100 would hold that decision.
- `busy-machine.txt` holds only the live-case lines of each run; one line in its header should say so.
