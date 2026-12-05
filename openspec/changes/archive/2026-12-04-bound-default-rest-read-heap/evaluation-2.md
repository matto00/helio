## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `83556e0d221631c5d38aca62fea2e7f8e2dfd6b8`. The diff base `4e53a8b37851ab4ad9e0ea0c6b2f990e5cce2ba6` was resolved live. The cycle-2 delta is `6caf8dfeb..83556e0d2` (commits 63bb53a30 and 83556e0d2).
Scratch: `/home/matt/Development/helio/.concertino/scratch/HEL-1961/eval2/`.

### Fresh gate runs (evaluator's own, at 83556e0d2)

| Gate | Result |
| --- | --- |
| `sbt testFull`, all 10 shards (`HELIO_TEST_SHARD_COUNT=10`, lane DB `helio_hel1961`, `nice -n 19 sbt -J-Xmx3g`) | **green**: 11,770 succeeded, 0 failed, 5 canceled. The 5 cancels are the same measurement-only specs as cycle 1, which run only with `HELIO_MEASURE=1`. The shard partition check passed, so the new `DefaultReadLeakSpec` has its weights row. |
| `testOnly` DefaultReadLeakSpec + DefaultReadDriverSpec + DefaultReadPoolsSpec + DefaultReadRunLimitsSpec + RowCapReadPathsSpec, run 3 times | green 3/3 (55 tests each time; the timing-sensitive cases did not flake) |
| RowCapRunSpec | unchanged file; green (shard 7) |
| `format:check`, `lint`, `check:scala-quality`, `check:openspec`, `check:spec-structure`, `check:cloud-run-cpu` (+ selftest), `check:repo-integrity`, `check:no-credential-leak`, `check:test-temp-dir-hygiene`, `openspec validate … --type change` | green / valid |

**Is a full testFull needed?** I re-ran it in full rather than relying on the executor's partial re-run. Cycle 2 changed `SourceService.previewRest` and `ReadReservations.begin`, and their callers span api.routes suites that the executor's re-run did not cover. The full run is green.

### Phase 1: Spec Review — PASS

How each cycle-1 change request was resolved:

1. **Missing tests.** `DefaultReadLeakSpec` (new) covers:
   - (a) the HEL-1901 probe outliving the fetch: capacity is held while the probe runs and freed when it ends;
   - (b) a body-pool wait crossing the deadline: the result is the time-budget error with no request issued and no waiter left;
   - (c) the deadline firing while page two waits on the parse pool: the waiter is cancelled, and body and slot are held until the page ends;
   - (d) a request failure;
   - (e) a parse-pool busy timeout;
   - (f) a throwing body pool;
   - (g) a slot waiter that is really queued, cancelled at close, with the 4 holders untouched and `principalsTracked == 0`;
   - (h) slot keying through the Owned context (connector owner, not caller) and through the ephemeral caller;
   - plus a 24-read check that a principal never holds more than 4 slots.

   Each case asserts that capacity is held during the in-flight work and that everything is free afterwards.
2. **Red evidence.** Each guarded behaviour now has one mutation run under `evidence/red-*.txt`, and each file shows the intended test failing on its assertion. The mutations:
   - releaseAll is a no-op;
   - finish does not cancel the waiter;
   - pool release skips waiters;
   - slot cap off by one;
   - slot entry kept at zero;
   - principal is not the connector owner;
   - principal is not the ephemeral caller;
   - body weight is a flat 8 MiB;
   - `begin` leaks the slot on a throw;
   - run limits do not strip the page prefix (turns (a), (b), (d) and the SourceReadLimits case red).

   `red-cloud-run-selftest.txt` now fails on assertions, with the memory rule stubbed out and the export kept. Tasks 2.1, 6.1 and 6.2 now say honestly that red came from mutation runs after the code was written. That is the only remedy left for C1's ordering, and it is accepted here.
3. **Effective-limit weighting.** It has its own test (`maxResponseBytes = 1 MiB` reserves 1 MiB), and the old misleading title is gone.
4. **Per-owner cap.** The test now uses the production 4 slots. The 5th read is still waiting when owner-d's read completes (in under 1 s). The 5th takes no body capacity and then fails with `PerPrincipalBusyMessage`. This matches the spec scenario.
5. **DraftPreviewHeapSpec comment.** Corrected.

Also done: `DefaultReadHeapSpec`'s timing- and heap-dependent assertions are gated behind `HELIO_MEASURE=1`, while the deterministic ones (E <= 384 MB, and an empty pool admits E) always run. The preview route now names the source through `forSource` (RowCapReadPathsSpec asserts `Source "…": Server busy`). The inline `java.lang.StringBuilder` is now imported.

Task 4.3 is now marked done, and my full run above backs it.

**Constraints.** C2 is honoured: the opt-in path is untouched, and RowCapRunSpec is unchanged and passing. For C1, the red-first ordering was missed, as recorded in tasks.md and accepted above. No other C1 violation is visible.

### Phase 2: Code Review — PASS

**The production change in `ReadReservations.begin`** is correct and the smallest fix that works. `Future.fromTry(Try(p.body.acquire(...)))` turns a synchronous throw from the pool into a failed future. The `transform` then releases the principal slot on both `Left` and `Failure`, and passes the failure on unchanged. Before this, a throw escaped the `step(...).map` and leaked the slot for the life of the process. `red-begin-throw-leaks-slot.txt` shows this, and `DefaultReadLeakSpec` "release the slot when the body pool throws" now catches it.

There is no double release:
- `step` returns `Left` only after its `undo` has released any body grant.
- A slot is released on exactly one branch.

In production, `acquire` throws only on its `require`, and `w = min(bodyLimit, capacity)` keeps that from firing. So this is defence in depth, which is fine.

**The `SourceService.previewRest` change** wraps the error in `SourceReadLimits.forSource`. Only recognised limit messages get the source name; every other error passes through byte-identical.

The test-only additions `WeightedReadPool.waiting` and `PrincipalSlots.queued` are read-only, under the lock, and labelled for tests.

`DefaultReadStub` is a trait shared by two specs. It removes the duplicate stub server that the driver spec had in cycle 1.

All new and changed files are under 250 lines, except `DefaultReadHeapSpec` (227), which is also under. `check:scala-quality` is clean.

**The surviving mutation (`NOT-red-wait-ignores-paging-deadline.txt`)** makes `waitBound` ignore the paging time left. I accept it, for two reasons:
- The behaviour the spec requires ("A slot wait SHALL NOT outlast the paging time budget") is still guaranteed without it. When the deadline fires, the outermost future completes, and `ReadReservations.finish()` cancels whatever acquisition is pending. `step` and `toParse` register every slot, body and parse wait as `pending`, and `finish` cancels it.
- Three tests prove that cancel path with a real queued waiter, mutation-checked by `red-finish-does-not-cancel-waiter.txt`: the queued slot waiter, the parse-pool waiter and the body-pool waiter cases.

So the `timeLeft` bound is redundant with close-cancellation, and no observable outcome depends on it alone. It is not a gap in the guarantee. See the suggestion below for a cheap unit test of it.

### Phase 3: UI Review — N/A

This change touches only the backend, deploy files, docs and openspec. No file matches `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**`. I started no dev servers.

### Overall: PASS

### Non-blocking Suggestions

- **Fix before archive or delivery.** `measurements.md:76`, the §1.4 preview row, still says the preview surfaces `BadGateway(<msg>)` "(no source name, single page)". Since 63bb53a30 it names the source through `forSource`. Update that cell so the planning artifact matches the code.
- Add a unit test for `ReadReservations.waitBound`, for example `waitBound(() => Some(200.millis), 30.seconds) == 205.millis`, `waitBound(() => Some(Duration.Zero), …) == Duration.Zero` and `waitBound(() => None, …) == Duration.Zero`. This would kill the surviving mutation directly, without going through the deadline timer.
- RowCapRunSpec "(R8 default)" still says default bodies are "unscanned". The executor reported it as a follow-up, which is fine.
- The PR body must carry three things:
  - the per-owner cap section quoting owner ruling 2;
  - the RowCapReadPathsSpec race-fix section;
  - the 6.5(e) note.

  It should also state that red came from mutation runs after the code, not before it. I could not check any of this before the PR exists.
