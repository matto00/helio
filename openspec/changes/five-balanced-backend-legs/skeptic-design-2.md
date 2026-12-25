## Skeptic Report — design gate (round 2, skeptic-design-2.md)

HEAD reviewed: d398d6561446ca3c7d00fd19c2314d32dede6811 (the change directory is still uncommitted).

### What I verified (with evidence)
- **Prior reports:** `prior-reports.sh` printed `READY count=1`; I read round 1 in full.
- **The profile script works and reproduces.** I ran `evidence/profile-run.sh 51824757211 1 <junit>` (exit 0): output identical to
  the scratch `p1.txt`. It gives setup, sbt boot, test run and step seconds per leg, the `backend-compile` row, per-leg suites and
  tests (356/363/364/364 = 1,447 suites, 1,447 distinct; 15,618 tests) and the 20 slowest suites. Leg steps 661/801/663/548 s equal
  the rows in `before-profile.txt`. `gh` handles the token itself; none is on a command line.
- **Table arithmetic.** 1,250/2 x 1.11 = 694, x 1.36 = 850; 1,000/2 gives 555 and 680. This matches D1. Round 1 re-packed the weights
  independently; D1's numbers have not changed since.
- **Leg-count sites.** `git grep` over the tracked tree finds the backend count in ci.yml:428-430, 504-508 and 811-814,
  MISTAKES.md:211 (and the "~1/4" line), `extract-fresh-junit.py`, and the guard with its selftest. Tasks 2.1-2.4 name all of them.
  ci.yml:282-284 is history and stays true.
- **Guard.** `check-ci-backend-selftest-leg.mjs` reads only the backend job's lines, so the `max-parallel` check cannot pick up the
  e2e job's 14.
- `openspec validate five-balanced-backend-legs --strict`: valid.

### Stated selection criterion
"no backend leg near 840 s, with HEL-604 (about 249 s of weight) and HEL-2264 (about 55 s) on main."
(with D1: "OWNER decision of 2026-12-25 ... The 840 s limit and two forks at once per leg stay.")

### Prior change requests
- skeptic-design-1.md #1, first argument: "No task does either; 3.1-3.3 are all local, so every box can be ticked without the pass
  line being read." — RESOLVED. C2 is now a standing constraint ("at or over it, stop the delivery and report the numbers"), and
  tasks.md section 4 reads the five legs against it, before the merge, with a named owner (the orchestrator).
- skeptic-design-1.md #1, second argument: "The before-profile has the 20 slowest suites but no per-phase timings and no test count
  [...] No after-profile is planned." — RESOLVED. See (a) and (b).
- skeptic-design-1.md #1 (a): "task 1.1 or 1.3 also records the per-phase timings and the total test count for the before run" —
  RESOLVED. Task 1.1 requires both, and I ran the script that produces them.
- skeptic-design-1.md #1 (b): "a new task: after the PR's CI run, commit an after-profile with the five legs' step seconds against the
  720 s line, the per-phase timings, the 20 slowest suites, the per-leg suite and test counts summed and reconciled with the before
  count, and each suite found on exactly one leg. State that a leg at or over 720 s stops the delivery." — RESOLVED. Section 4 lists
  every item; C2 states the stop.

### Criterion drift
Unchanged: design.md's goal and D1 read as recorded in round 1.

### Verdict: CONFIRM

### Non-blocking notes
- Section 4 has no checkbox, so nothing mechanical shows it was done. The orchestrator must commit `after-profile.txt` before the
  merge, and the final gate and auditor should expect it. That commit starts another CI run: name in the file the run it measured,
  and read the later run's legs against C2 as well.
- Two test totals differ slightly: JUnit counts 15,618, ScalaTest's "succeeded" adds up to 15,592. Reconcile before and after on the
  same one (JUnit), and add any tests main gained in between.
- `proposal.md` Impact still says ci.yml "(the `backend` job only)"; task 2.2 also edits one comment in the e2e job.
