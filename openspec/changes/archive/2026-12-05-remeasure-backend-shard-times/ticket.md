# HEL-1936: Re-measure backend shard test-step times against ci-sbt's 660 s deadline after HEL-1926

## Description

origin_kind: followup
origin_ticket: HEL-1926

On slow runners the backend "Compile and test" step got close to ci-sbt's 660 s in-step deadline. Main run
46708494300 ran 653, 531, 560 and 637 s across its four legs. HEL-1926 rebalanced the shards and removed fixed per-leg
overhead, and on its own PR run the test steps took 327-423 s. That is one run, so the headroom against 660 s is not
yet established.

## Acceptance criteria

* After about 10 main runs that come after 0bccee9cf, measure each backend shard's "Compile and test" time against the
  660 s deadline. Use distinct job executions, deduped by job name plus start and end time.
* If the worst case keeps real headroom, remove the "backend job hitting ci-sbt's 660 s deadline" entry from the
  known-flake list.
* Otherwise, rebalance the shards or raise the deadline, and state why that is safe.
* Record the measurements in the PR.

## Agent notes

* The timing extraction script is
  `openspec/changes/archive/2026-12-01-bound-backend-shard0-job-time/evidence/extract-backend-timings.py`. HEL-1926's
  before and after tables are in the same directory.
* The main-only prune and save path on shard 0 has not been measured since HEL-1926. Check it in the same pass: expect
  the prune to take a few seconds, down from 128-182 s.
* Non-blocking notes from HEL-1926's reviewers, to handle here or deliberately leave:
  * `.github/workflows/ci.yml` runs the hang-diagnostics selftest on `matrix.shard == 3`, and only a comment ties that
    to the 4-leg matrix. If the leg count changes, the selftest silently stops running. A parity check could assert
    that it matches the last leg.
  * The regenerated `backend/project/test-suite-weights.tsv` has no entry for 6 current suites, which therefore get the
    median weight. It also keeps 1 entry for a suite that no longer exists. Regenerating the weights would fix both.
  * `scripts/ci-prune-sbt-cas.sh`'s timing helper strips `.` from `$EPOCHREALTIME`. In a locale whose decimal
    separator is a comma, the arithmetic fails at the first lap. It fails before anything is deleted, and CI uses a
    C/UTF-8 locale.

## Premise validation (orchestrator, Setup)

See `.concertino/runs/HEL-1936/evidence/premise-validation.md` (main checkout). The known-flake entry is not recorded
anywhere in the live repo tree; it lives in the driver's lane constraints (the driver updates those).
