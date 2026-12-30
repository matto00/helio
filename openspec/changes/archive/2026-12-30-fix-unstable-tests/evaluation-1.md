## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: 933c1a6394ade14c6b3082b07fe766e6af393e4d, base ed2e672f49a85d75f3cac3a9f0a1a1c326680413.

### Phase 1: Spec Review — PASS

- The diff holds only `backend/src/test/**`, `e2e/support/**` and the change folder. No product file (C1).
- `WebhookSigningSecretBodySpec` is byte-identical to ed2e672f4 (same blob, e4a213e35). Parked, and said so in proposal, design, tasks.
- Ten causes are removed. For each, the red run on the planted cause, the same plant green, and the red run on the guarded product fault
  are in `evidence/`, and I read their results. `green-d8.txt` still has 2 failures: the two other tests of that file, explained in
  `b-rowreader-order.txt` and reported.
- No timeout was made longer and no retry was added. The 1.5 s in the three secret specs is the observation time of a new negative check.
- C4: leak runs are red both at once and 1 s after the call, for D3, D4 (secret and ECHO) and D5.
- Tasks 2.7, 2.9, 3.4 and 3.5 are open on purpose, each with its reason.

Issues: none.

### Phase 2: Code Review — PASS

Gates, my own runs. The full backend suite was not run, as briefed.

| run | result |
| --- | --- |
| the nine specs that use `RequestCpu`, one JVM | 55 passed, 0 failed |
| the changed specs plus nine other users of the changed helpers (19 suites) | 226 passed, 0 failed |
| Prettier (repo), ESLint on the changed e2e file | clean |
| check:scala-quality, check:test-rules, check:openspec, check:precommit-ci-parity | pass |

**The meter (`JvmThreadCpu`, `RequestCpu.cpuOf`).** I looked for a way it could hide what the probes exist to catch, and found none.

- What is removed is only the thread names `GC Thread#`, `G1 `, `C1 CompilerThre`, `C2 CompilerThre`. The fault under test, a map built
  over same-hash names, compares strings on an application thread. `VM Thread` is kept.
- Own mutation, in a throwaway worktree that is now removed: `RowColumnOrder` builds one `HashMap` of the row's names on a thread that starts
  AND ends inside the measured window, the case a sum over live threads would lose. Both probes that reach it are red: R2 excess 1.40 (limit 0.50), and
  P4 1.29 (limit 0.25). P4 was not covered by the executor's `mutation-meter.txt`. The controls stay green.
- All nine specs go through the same `cpuOf`, so the two red call forms (plain and excess) cover them.
- The base is measured with the same meter. In the nine-spec run the map lost at most 73 ms to it (740 to 667), and mostly nothing, so the
  allowance in ms becomes smaller or stays the same. The requests lose more, in collector work that is not the fault. A whole map is still about 500 ms or more,
  against same-hash requests of 0 to 164 ms, so the subtraction cannot cover one.
- The subtracted window lies inside the process window. No negative reading occurred in the nine-spec run.
- CI: temurin 21 on ubuntu, the same Java major version as here, so the names apply; the 16 GB runners give G1. If `/proc` or `schedstat` could not be read, or another collector were
  in use, less or nothing is subtracted and the figure reads high, as before this change. It fails towards red, not towards green. This part is
  read from the code, not measured on a runner.

**Other points checked.** `FakePgTlsServer.settle` rests on arrival order in one accept loop, and its expiry fails. `SamePortPair`'s address is used
nowhere else. `RootLogCapture.during` keeps its result, and nesting inside an open INFO capture restores INFO. `contentKeys.sorted` keeps
duplicates and counts. D2 stops the client after one chunk of a 19 MB body, which is stricter than the 2 ms sleep it replaces. D8's success side is now really
reached (`mutation-d8-m2.txt`), which the loop alone did not do. No changed file is over 400 lines.

Issues: none that block.

### Phase 3: UI Review — PASS

No visual change. Servers ran on 7758/10665 with the lane database: the six desktop Discard cases, twice each, 12 passed. The strict `toEqual([])` and its
recording are unchanged, and the wait is only in the Discard tests. Both guarded faults are red in `mutation-d11-held.txt` (4 cases) and
`mutation-d11-refetch.txt` (2 cases); between them all six cases go red. Servers stopped, ports free.

### Overall: PASS

### Change Requests

none

### Non-blocking Suggestions

- `WideRowRunSameHashSpec.scala`, the comment above `excessBelowHashedMap` in R2: "The figure is the CPU of the whole process, and ... the other work
  in it (the collector's, say) falls on a short read" was true before the meter change and is not now. Say that the twin takes out the read's own
  fixed cost and whatever other application threads do. Worth doing with the merge from main.
- The message of cc1bcbaee says "each of the eleven". The squashed commit and the PR title should say ten, with the webhook body spec named as not fixed.
- The PR should name the two SqlRowReaderSpec tests that can still fail, the uncovered late-answer case of D11, and the roughly 60 specs that still
  read a plain `ListAppender`.
- `hel1733-draft-outputs-shapes` Discard is a listed flake with the same symptom (a step preview GET after Discard). It is not one of the eleven, and its
  cause was not checked here. Worth telling the driver.
