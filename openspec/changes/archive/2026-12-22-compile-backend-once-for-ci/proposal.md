## Why

Each of the four backend CI legs compiles the whole backend (main and tests) before running its quarter of the suites,
inside one 840 s in-step deadline. Measured over 40 recent main runs (`evidence/planning-main-leg-timings.tsv`): a
change that recompiles every test spends 202-301 s before the first suite starts, the tests themselves take up to
690 s on one leg, and legs 0 and 2 run ~60 s longer than legs 1 and 3 on average. A full recompile therefore pushes a
leg to the deadline with no failing test (HEL-527's merge, main run 50786743972; HEL-2181's, run 50258200911), and
someone has to re-run it.

## What Changes

- Compile the backend (main and test classes) **once per CI run** in a new `backend-compile` job, through the same
  `scripts/ci-sbt.sh` deadline wrapper, and hand its compile output to the four test legs, which then only start sbt
  and run their suites. Compile time stops counting against any test leg's deadline.
- Move the work that only needs compiled output (the pull-request prune canary, and on `main` the compile-cache prune
  and both cache saves) from the legs to `backend-compile`, so it happens once instead of four times.
- Regenerate the suite packing weights from recent CI JUnit timings so the four legs are even (last refreshed
  2026-12-05; ~60 s mean gap between legs today).
- Record where the time goes (compile vs tests vs uneven split) from real CI logs, and why one change can recompile
  every test file.
- Keep the 840 s test deadline, the thread-dump capture and the diagnostics artifact on every sbt step, compile
  included, and prove a hung step is still stopped with diagnostics.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `backend-ci-test-execution`: compile runs once per CI run and the legs reuse it (single-leg reruns included); leg
  headroom, the in-step deadline and the job-timeout rule cover the test-only step and the new compile job.
- `ci-sbt-invocation`: the new compile step is one of the CI sbt steps, with the same client mode and 3 GiB heap.

## Non-goals

- Raising any deadline or job timeout as the fix (the ticket's fallback only; design D6 states the pass/fail check
  that decides whether it is needed, and an escalation with numbers if it is).
- A fifth backend leg, or more forked test groups per leg (owner's ~4-leg cap; HEL-924 contention).
- Sharing the compiled backend with the e2e jobs, or speeding up the tests themselves.

## Impact

`.github/workflows/ci.yml` (new `backend-compile` job, `backend` legs, `ci-complete` needs), a small packaging script
under `scripts/`, `backend/project/test-suite-weights.tsv`, the CI guards that read the backend job, and docs that
describe the backend job. No application code, no migrations.
