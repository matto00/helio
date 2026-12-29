## Skeptic Report — final gate (round 1, skeptic-final-1.md)

HEL-2312 and HEL-2314 together, at HEAD fd41eac8e40b4d5f2a65cfdbe7dc882281600a99, base origin/main 95c047047 (resolved live).
All earlier reports in both change folders were read as claims. No UI changed, so no servers were started.

### What I verified (with evidence)

**Can a browser group run old code? No path found.** The recorded proof (never-old-code.md) covers edited, inlined and deleted
sources and a cut-short unpack. It left two routes open, so I ran them on a small sbt 2.0.9 / Scala 2.13.15 project with its
own store and `run / fork` (raw output in `.concertino/scratch/HEL-2312/skeptic-final/`):

| Probe | Result |
|---|---|
| Checkout is an earlier state whose compile is still in the store, while `target/out` holds the newer output (a revert, or `main` ahead of the pull request) | 100% cache hits, no compile, and the program printed the checkout's values; the class of the newer-only source was gone (`3-back-to-v1-over-v2-output.txt`) |
| Resources (migrations, templates) edited with the same byte length, one removed, one added, over a restored output with fresh file times | the running program read the new, removed and added state correctly (`6-res-over-restored.txt`), and correctly again in the other direction (`7-res-back.txt`) |
| Control: two class files deleted from a class directory that exists | sbt did not repair it and the program failed (`4-partial-dir.txt`) |

The control confirms that deleting an incomplete restore is necessary, and that an empty matched key must trigger it. The run
environment (feature flags, `.env`) cannot come from the cache either: `Compile / run / envVars` and the heap option are
`Def.uncached` in build.sbt.

**Silently skipped tests: no.** No test step, group count or shard setting is in the diff. The health wait still fails the job.

**Can the new steps fail a healthy job?** `decide` turns any git failure into `restore=false` with exit 0. The restore has
`continue-on-error` and a 1 minute segment limit. `check` exits 0 on every incomplete restore. It fails only if `find` or `rm`
itself fails, and stopping there is right. `compiled_count` runs inside an `echo`, so it cannot change `wait`'s exit code.

**Can a pull request feed main? No.** The action only restores this family, and the self-test fails if a save is added
(mutations.txt). The live cache list shows `backend-compile-v3-*` entries on `refs/heads/main` only. setup-sbt's own disk cache is
saved under the pull request's ref, as before, and main cannot read that. Workflow permissions are unchanged.

**The removed override is safe.** No lock file differs from main. The root lock holds `brace-expansion` 1.1.22 under `minimatch`
3.1.5 and 5.0.13 elsewhere. `npm audit --package-lock-only` run by me today: 0 vulnerabilities. The override never took effect,
so nothing that installs changes.

**Docs against code.** MISTAKES.md, e2e/README.md and dependency-management.md match the scripts: the limit, the build
definition set, the log lines, the deletion rule, and the override steps.

**Gates.** The logs of the run at 169e5ccec were read, all green, among them lint, format, both self-tests, npm-lock, ci-main-reuse
(131 passed), precommit parity (31) and dependabot (39). Only this change folder differs since then. Re-run by me:
`selftest:ci-e2e-compile-cache` (35 checks, all ok) and `check:npm-lock` (three directories, ok). Red evidence exists for the
self-test, 11 deliberate faults and the npm check.

**Acceptance criteria**

| Ticket | Line | State |
|---|---|---|
| 2312 | measured first | met (measurements.md, wall.txt, sensitivity.txt) |
| 2312 | at least 5 runner minutes, whole run not longer | open: only the pull request's CI run can show it |
| 2312 | never old code, with proof | met here; that the entry restores on the runner is condition 1 of the CI run |
| 2314 | cause reproduced; override removed; advisory clear; check added; docs | met; the `security` job runs in CI |
| 2314 | the bundle installs | met in a copy of #1615; #1615 itself only after this merges |

### Is the pass condition for the CI run honest?

Yes, with one limit that must be said aloud. The runs, the statistic, the start and end points and "first attempt counts" are fixed
beforehand. The restore's own cost is inside `W`. The no-restore control gives -3.4 to +2.5 minutes, so 5 is outside its noise. I ran
the tool on 52309336646 and got the recorded line (-2.0 min, 6 s longer).

The limit: condition 3 is not independent evidence. Because the same mean is added to every group, it nearly always follows the
sign of condition 2, and it cannot show that the slowest group got slower while others gained. That is acceptable because the
per-group table and the longest group are printed too, but only if they are reported.

### Verdict: CONFIRM

Ready to push. This does not say that conditions 1 to 3 hold: merge only after the pull request's own first CI run meets them.

### Non-blocking notes

1. In the pull request's description, give the per-group table, not only the totals. Say that condition 3 follows from condition 2,
   and name any group with a negative saving, above all if it is the longest one.
2. Compare the tool's `groups` figure with the run's number of browser jobs: a log that was not fetched is left out without a word.
3. measurements.md says "no verdict" when a group has no healthy line, but not what comes next. A second run for that reason
   should be stated in the description with the first run's figures beside it.
4. `evaluation-3.md` and this report are still untracked and must be committed before the push.
