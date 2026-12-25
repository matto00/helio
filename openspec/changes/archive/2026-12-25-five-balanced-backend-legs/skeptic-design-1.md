## Skeptic Report — design gate (round 1, skeptic-design-1.md)

HEAD reviewed: d398d6561446ca3c7d00fd19c2314d32dede6811 (the change directory is still uncommitted).

### What I verified (with evidence)
- **Before-profile reproduces.** Re-ran `plan.py` over the scratch JUnit: byte-identical to `evidence/before-profile.txt`.
- **Weights reproduce.** Re-ran `gen-test-suite-weights.py --setup` over the five runs: same rows as `weights-main5.tsv`
  (only the run order in the header differs), 143 of 143 setup rows applied.
- **Runs are what the design says.** `gh api`: all five are main push runs and concluded success. The newest, 51824757211, is
  d398d6561, the current origin/main head. Its reports hold 1,447 distinct suites, none in two legs, 15,618 tests.
- **Projection holds, also at group level.** Re-packed main + HEL-604 + five 11 s suites for HEL-2264 with the same LPT, into
  legs and then into 4 groups run two at a time: 4 legs = 1,250 s, makespan 625 s; 5 legs = 1,000 s, makespan 500-501 s.
  x 1.11 and x 1.36 give the table's 555 s and 680 s. `DraftPreviewHeapSpec` (202 s) does not unbalance any group.
- **HEL-604 rows.** The 22 rows equal what its branch adds to `test-suite-weights.tsv`. HEL-2264 adds exactly five `*Spec`
  files. Its "about 55 s" was not verifiable here (its CI run was still queued); an error of a few seconds changes nothing.
- **Code claims.** `TestShards.loadWeights` skips every `#` line, `lpt` ignores rows for absent suites, `select` verifies the
  partition before any test. `HELIO_TEST_SHARD_COUNT` is `strategy.job-total`. `max-parallel: 4` and `matrix.shard == 3` are the
  only literals in the backend job that do not follow the matrix.
- **The guard has a consumer.** `check:ci-sbt-guard` and its selftest run in the CI `frontend` job (ci.yml:77-78).
- `openspec validate five-balanced-backend-legs --strict`: valid. No earlier design report (`READY count=0`).

### Stated selection criterion
"no backend leg near 840 s, with HEL-604 (about 249 s of weight) and HEL-2264 (about 55 s) on main."
(with D1: "OWNER decision of 2026-12-25 ... The 840 s limit and two forks at once per leg stay.")

### Verdict: REFUTE

The approach, the numbers and the owner's decision are sound. One gap needs fixing in the artifacts: the check that decides
whether this change passes has no task, and a binding spec requirement is not planned.

### Change Requests
1. **Add a task for this change's own CI run, and complete the profile (`tasks.md` section 3; `evidence/before-profile.txt`).**
   - D1 sets the pass line ("each leg's step under 720 s ... Over it: stop and report the numbers") and D4 says "The change's
     CI run is checked the same way from its JUnit reports". No task does either; 3.1-3.3 are all local, so every box can be
     ticked without the pass line being read.
   - `openspec/specs/backend-ci-test-execution/spec.md`, "Backend CI timing is profiled from CI logs", binds "the change that
     alters backend CI execution" to a profile with per-phase timings, the 20 slowest suites and the total test count, before
     AND after, with the counts reconciled. The before-profile has the 20 slowest suites but no per-phase timings and no test
     count (I count 15,618 tests in 1,447 suites on 51824757211). No after-profile is planned. HEL-2210 did this
     (`evidence/before-profile-*.txt`, `after-profile-*.txt`, and a reusable `evidence/profile-run.sh` in
     `openspec/changes/archive/2026-12-22-compile-backend-once-for-ci/`).
   - Required:
     (a) task 1.1 or 1.3 also records the per-phase timings and the total test count for the before run;
     (b) a new task: after the PR's CI run, commit an after-profile with the five legs' step seconds against the 720 s line,
     the per-phase timings, the 20 slowest suites, the per-leg suite and test counts summed and reconciled with the before
     count, and each suite found on exactly one leg. State that a leg at or over 720 s stops the delivery.
   - The post-merge reading of five main runs can stay a follow-up, as the ticket says.

### Non-blocking notes
- `proposal.md` Impact says ci.yml "(the `backend` job only)", but task 2.2 also covers "every other reference to four backend
  legs that is now wrong". Known ones outside that job: ci.yml:813-814, a comment in the `e2e` job ("backend 4 + e2e 14 = 18
  parallel jobs"), and MISTAKES.md:211 (same sum, "4-leg matrix") and 216 ("~1/4 of the suites"). Name them, and say the e2e
  comment is in scope while the e2e matrix is not. HEL-2263 is changing the e2e count, so expect a conflict there. ci.yml:282
  ("each of the four legs") is history and stays true.
- Task 3.2: print the discovered suite count next to the five legs' total (1,447 on d398d6561), so an empty or partial listing
  cannot pass.
- Selftest anchors also hard-code the expected messages ("leg 3", "is 4", "is 3"), not only the shard list.
- `evidence/plan.py` does not include HEL-2264; task 1.3 must add it for the recorded table to be reproducible.
