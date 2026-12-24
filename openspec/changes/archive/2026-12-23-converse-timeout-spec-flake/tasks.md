## Standing Constraints

- [C1] CPU-restricted timing runs vary CPU time only: forks pinned to CI's JVM shape (`-XX:ActiveProcessorCount=4`, G1, confirmed in the fork), exact CPU ids, affinity confirmed on the fork, compiled beforehand, at least 3 runs per step with load average recorded
- [C2] Every request left on the binding with the scaled-down Pekko default, the failing example's own converse included, has a measured margin of at least half its allowance at the CPU set that was red

## 1. Investigation (no code change)

- [x] 1.1 Check design.md's reading of the saved CI logs: ConverseRequestTimeoutSpec first in its forked JVM, DraftSaveRaceSpec alone beside it, the create's timestamp vs. the bind
- [x] 1.2 Derive backend (1)'s groups and suite order locally (TestShards with CI's shard index/count, group count 4)
- [x] 1.3 Probe H1: time the first and second create in a fresh JVM at stepped CPU sets (Decision 2's rules), and the first create after an unmeasured request at the same CPU set; time the first converse's non-model overhead and its time to the raise in the same runs
- [x] 1.4 Probe H2: the same with DraftSaveRaceSpec in a second fork; rule H4/H5 in or out from thread dumps (or JFR) taken during the slow create
- [x] 1.5 Write the probe-confirmed root cause and numbers into design.md (or escalate if it is a production request that can hang)

## 2. Red

- [x] 2.1 Reproduce the CI failure (Pekko's 2 s timeout on the create) in CI's two-fork shape under a restricted CPU set, or record with numbers why it cannot be reproduced; commit the raw runner output as .txt before the fix

## 3. Backend (test code)

- [x] 3.1 Fix at the confirmed cause (design.md Decision 3)
- [x] 3.2 Make newConversation and awaitLanded fail with status and body when the reply is not 200
- [x] 3.3 Apply Decision 3's margin rule to every example, the failing one's own converse first; write each measured worst case and verdict into design.md, and apply the allowed remedy where the margin is thin
- [x] 3.4 Rescale the spec's stand-ins to 4 s / 6 s / 10 s with every dependent delay and bound (Decision 3, third remedy), then re-measure all margins over 16 runs at CPU set `0`, each run with the full server-side split, apply Decision 3's outcome rules, and replace the verdict table in design.md. Update the floors hard-coded in the measuring scripts (2/4/6 s) first, and the comments, docs and example titles in the spec that name the old numbers (ex4's title without a number)
- [x] 3.5 Keep one raw red run in the change directory; move the other two ~500 KB raw outputs to the run's evidence directory and refer to them there

## 4. Tests

- [x] 4.1 Repeated green runs of ConverseRequestTimeoutSpec under the same shape and CPU set that was red, raw output committed
- [x] 4.2 Mutation: remove the converse-only request-timeout raise locally; "answer 200 with the reply" goes red on the converse (503), raw output committed; mutation reverted
- [x] 4.3 Mutation: setup sent back to the 2 s binding is red again under the 2.1 reproduction, same number of runs, both ratios reported; reverted
- [x] 4.4 On the rescaled spec: repeat the green ratio (4.1) and the raise-removed mutation (4.2, a real red). For the setup mutation (4.3) label the existing 2 s red with its commit and scale, and measure the cold create against half of the 4 s default; the suite is expected to stay green
- [x] 4.5 Full spec files of every touched spec green; no file grown past ~400 lines
