## 1. Root cause (probe before fix)

- [x] 1.1 Pull both CI failures' logs and JUnit artifacts (run 47073482806 job 144138567986; PR #1355 backend (0) job 144611116264) into `.concertino/scratch/HEL-1971/` and record the failing test, line and message for each; verify by quoting them in the evidence file.
- [x] 1.2 Run `RowCapRunSpec` repeatedly under CI settings (`HEL924_TEST_GROUP_CONCURRENCY=2`, `nice -n 19`, `-J-Xmx3g`) and record whether it reproduces naturally; verify by the recorded run count and outcomes.
- [x] 1.3 Instrument a probe (tag every gate event with its owning test / read, and/or inject a delay before the R6 busy test's release callback) that shows which event is extra and where it came from; record its output as committed `.txt` evidence and state the confirmed root cause (test race vs real double acquire).
- [x] 1.4 If the probe shows a real permit defect, stop and report to the orchestrator before writing any fix (design revision required).

## 2. Red

- [x] 2.1 Build a deterministic reproduction (forced delay) that makes the unmodified M11 test fail with the CI symptom; commit the red run output as `.txt` before writing the fix.

## 3. Fix

- [x] 3.1 Make the M11 test independent of other tests' async gate events per design D2, keeping its title byte-identical and every assertion (D3); verify the forced-delay reproduction now passes.
- [x] 3.2 Mutation: revert the fix with the forced delay in place and show the test fails again; record it.
- [x] 3.3 Remove all probe instrumentation and forced delays from the final spec; verify by grep.

## 4. Verification

- [x] 4.1 Run the full `RowCapRunSpec` file 50+ times under `HEL924_TEST_GROUP_CONCURRENCY=2`, `nice -n 19`, `-J-Xmx3g`, in batches under the 600 s tool timeout; record the iteration count and zero failures.
- [x] 4.2 Run the backend tests that share `PagingRunHarness` (if the harness changed) and confirm green; run scalafmt/pre-commit gates.

## Standing Constraints

- [C1] The forced-delay hook used for red/green must sit on the RELEASED-logging step in both the unfixed (onComplete) and fixed (transform) shapes, so the red and green reproductions are literally the same; each half of D2 (the `transform` chaining and R6's await) gets its own mutation/red, recorded separately.
- [C2] R6's await of its own `withPermit` future in `finally` is bounded (a timeout) and must not mask the test body's own failure.
