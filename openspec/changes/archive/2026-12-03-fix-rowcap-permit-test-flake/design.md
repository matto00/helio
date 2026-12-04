## Context

See proposal.md - Why. Relevant mechanics, read from source (to be confirmed by the probe, not assumed):

- `PagingRunHarness.log` is one `ConcurrentLinkedQueue[String]` shared by every test in the suite; the stub server appends each request path, and `RowCapRunSpec.recordingGate` appends `ACQUIRED` / `RELEASED`.
- `recordingGate` logs `ACQUIRED` synchronously inside `super.withPermit`'s read thunk, and logs `RELEASED` via `f.onComplete(...)` on the read future — a callback scheduled on the execution context, unordered relative to the downstream callbacks that complete the pipeline run the test awaits, and unordered relative to anything the test does next.
- The preceding test (R6 busy) calls `recordingGate.withPermit(tenMiB, ...)(held.future)` and completes `held` in `finally`; its `RELEASED` callback is therefore still pending when that test returns and the M11 test calls `log.clear()`.
- Line 162 (`RELEASED` count) failed with 2 while line 161 (`ACQUIRED` count) passed — consistent with one stray late `RELEASED` from another test, but not proof.

Two latent races follow from the above, both to be tested by the probe:
1. A foreign `RELEASED` (R6 busy test) lands after M11's `log.clear()` -> count 2 (the CI symptom).
2. M11's own `RELEASED` lands after `run(pid)` returns -> count 0 (not yet seen on CI, same root cause).

## Goals / Non-Goals

**Goals:**
- A probe that shows which event is the extra one and which test produced it (e.g. tag each gate event with an owning-test / read id, and/or inject a delay before the R6 test's release callback), recorded and committed as `.txt` evidence.
- A deterministic reproduction (forced delay) that fails the unmodified M11 test (red) and passes after the fix.
- The M11 test keeps every assertion it makes today and its exact title.

**Non-Goals:**
- Changing `LargeReadGate` / HEL-1012 permit semantics unless the probe proves a defect.
- Splitting or restructuring the rest of `RowCapRunSpec`.

## Decisions

**D1 — Root cause first (systematic-debugging iron law).** No fix is written until a probe identifies the extra event and its source. If the probe shows a genuine second acquire/release of the permit for one read, stop the test-race plan, revise this design, and fix production code red-first with mutations.

**D2 — Preferred test-race fix: make each gate event part of the future chain, and make each test that holds the permit wait for its own release.** Candidate shape (executor to confirm against the probe): `recordingGate` logs `RELEASED` in a `transform` on the read future and returns that transformed future, so any consumer awaiting the read (and hence the run) only observes completion after `RELEASED` is in the log; the R6 busy test awaits the future returned by its own `withPermit` call in `finally`, so its `RELEASED` is in the log before the next test starts. This removes both races at their source instead of filtering events.
Alternatives considered: (a) `eventually` around the counts — tolerates a late own `RELEASED` but cannot remove a foreign one, rejected alone; (b) tag events with a per-test id and filter — valid as the probe, and acceptable as the fix if D2 proves insufficient, but filtering hides rather than removes the cross-test coupling; (c) a fresh gate per test — loses the R6 test's purpose of contending on the same gate the driver uses, rejected unless the harness makes it trivial; (d) sleeping before `log.clear()` — timing-dependent, rejected.

**D3 — Assertion strength is unchanged.** Exactly one `ACQUIRED`, exactly one `RELEASED`, four `/paged1500` requests strictly between them. The test title is byte-identical (it is on the CI flake list by title).

**D4 — Evidence.** Red: the instrumented probe output naming the extra event's owner, plus the forced-delay reproduction failing on the unfixed test — committed as `.txt` before the fix. Green: the same forced-delay reproduction passing after the fix, then 50+ iterations of the full `RowCapRunSpec` file under `HEL924_TEST_GROUP_CONCURRENCY=2`, `nice -n 19`, `-J-Xmx3g`, in batches each under the 600 s tool timeout, with the run count stated. Mutation: reverting the fix (or the R6 test's await) with the forced delay in place must turn the test red again.

## Risks / Trade-offs

- [The failure does not reproduce naturally locally] -> rely on the forced-delay reproduction plus the tagged probe; local natural runs are corroboration, CI is the first real measurement.
- [The forced delay is left in the committed test] -> the delay is a probe-only toggle or a separate probe commit; the final spec has no sleeps.
- [Another test in the suite also leaks gate events] -> the tagged probe covers the whole suite, not just R6.

## Migration Plan

None (test-only change).
