## Evaluation Report — EVAL_CYCLES=2 (evaluation-8.md)

Reviewed `7d11fcd87d0124cafa9f4fddc147d238c61d3be1`: `216499ecc` (node-root guard) and `7d11fcd87` (run-history badge and its browser test), made after CI on PR 1644. The squash `1665ed815` has the same code as
`86c665fb1`, which `evaluation-7.md` passed.

### Phase 1: Spec Review — PASS

Issues: none. Both commits stay inside what CI found, and `changed-files.md` names all four files.

### Phase 2: Code Review — PASS

Issues: none.

**The guard is not looser. It is stricter by one place.** Its rules and its list of files are unchanged; one exemption is gone and none was added. I put faults into the text in memory:

| Fault | Guard |
|---|---|
| The old bare delete back in the repository (allowed before) | refused |
| The same delete in the file the write moved to | refused |
| A second bare arm in `nodeFilterFragment` | refused |
| The root condition lost in `nodeFilterFragment` | refused |

The new comment is true. The write takes its filter from `nodeFilterFragment`; a call with neither a step nor a root still deletes every root-bound row and inserts all rows; and `replaceForOutputs`, the only production way in, writes nothing for
such a call. The selftest keeps its cases and aims the widened-arm case at the function that now holds the arm.

**The browser test checks all it did, and more.** Every auto-run assertion is still there with the same floors. The count now follows the fixture, but it cannot hide a lost badge: Manual, Auto-run and Live must each be found exactly
once. The Live badge is held to the same floors. The executor's run without the fill failed in both themes (1.0 against 1.1, `red1822.log`), so the test sees the fault. No test was added, only a loop in an existing one.

| Gate | Result | Source |
|---|---|---|
| node-root guard and its selftest | pass | run by me; the executor's records and logs agree |
| `hel1822` browser test | 2 passed, 12.8 s | run by me, record `eval8-badge-e2e` |
| 49 run-history jest tests, build, tokens, test-rules, openspec | pass | run by me |
| lint, format | pass | records `e2e-lint`, `e2e-format` on this commit; logs read |
| root and frontend jest | 1,452 and 14,733 passed | commit hook log of `7d11fcd87` |

**CI has not yet run most of the `hygiene` job on this branch.** The job stopped at the node-root guard, its tenth step, so everything after it was skipped, not passed. I ran 24 of those steps here, with the checks for migration versions,
schemas, lock files, credential leaks and hook/CI parity among them, besides the ones in the table: all pass. I did not run the remaining selftests of CI scripts; this change touches none of those scripts.

### Phase 3: UI Review — PASS

Issues: none. I looked at the run history of a pipeline with real live and manual runs, and at one with all five kinds of run, in dark and light; the second also in the phone's Runs tab at 390 px.

| Live badge | Light | Dark | Floor |
|---|---|---|---|
| Fill against the row | 1.16 | 1.27 | 1.10 |
| Text on the fill | 12.2 | 12.5 | 4.5 |

It is easy to tell from Manual, Auto-run, External and Scheduled. It has the same green tint as the "Succeeded" chip beside it, but its dark outline and neutral text keep the two apart. No sideways scroll, no console errors.

Screenshots: `/home/matt/Development/helio/.concertino/runs/HEL-2258/evidence/eval8/all-d-light.png` and `all-d-dark.png`.

### Overall: PASS

### Non-blocking Suggestions

None.

Clean-up: my servers are stopped and the 1 account I created is deleted with its rows; the browser test deleted its own 2. The id is in the lane scratch (`eval8/created-users.txt`), because this lane's scripts have no `fixtures.sh`. Full
backend suites run by me: none.
