## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD 74bdfe76a64340a8600596afc370990b756d3fd9. The diff base was resolved live with `resolve-review-base.sh`: 1cb6090c421e7accbe2e692c56da0d83cb1fe464. The cycle-3 delta is 6f5925f54 and 9969d4e8c; 74bdfe76a merges main.

Logs are in `/home/matt/Development/helio/.concertino/scratch/HEL-1961/`. Mutation runs used throwaway `git archive` copies of the backend under that directory. The worktree source was not touched.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned READY on the branch.

- **CR1 (scan key count) is resolved.**
  - `JsonValueScanSpec` now asserts `scan(...).keys` for:
    - flat objects;
    - nested objects and objects inside arrays;
    - a key with escaped quotes, colons and brackets;
    - whitespace before `:`;
    - string values that look like keys;
    - empty objects;
    - the 8 KiB buffer boundary.
  - `DefaultReadHeapSpec:117/139` asserts that the production `JsonValueScan.scan` equals the harness counter for every shape. The assertion sits outside the `HELIO_MEASURE` gate.
  - I reproduced the `keys += 1` → `keys += 0` mutation myself (`sk2-mut/mut1.log`). All 7 key tests fail on their assertions, and the heap spec fails at S5a (as in `evidence/red-keys-never-incremented.txt`).

- **CR2 (hold the parse reservation through extraction) is resolved on both sites.**
  - `ReadReservations.extracting` wraps the paging loop's `toRows` plus `acc ++ rows` (`RestPagedFetch.scala:83`) and the probe's `toRows` (`:126`).
  - `finish()` skips `releaseHeldParse` while `extractingNow` is set. `extracting`'s `finally` releases it if the holder closed meanwhile.
  - I reproduced three mutations myself; each fails exactly the test it claims to guard, on the `parse.inUse shouldBe 5000` assertion:
    - loop site not wrapped (`mut1.log`): the paging-loop test fails, the probe test passes. This mutation is not in the executor's evidence.
    - probe site not wrapped (`mut2.log`): only the probe test fails.
    - `finish` ignores `extractingNow` (`mut3.log`): both tests fail.

- **No new leak, and no double release.**
  - `releaseHeldParse` swaps `heldParse` to 0 under the lock. So when `finish` and the end of `extracting` race (finish sets `closed`, extraction then ends and releases, and finish's check finds `extractingNow == false`), only one of them releases a non-zero weight.
  - If `toRows` throws, the `finally` still runs. It releases when the holder is closed; otherwise `finish` releases later.
  - A `parsed()` after close releases at once.
  - `extractingNow` is a boolean, not a counter. That is sound because one read's extractions are sequential (the loop, then the probe after page one).
  - Residual windows (non-blocking): the nanoseconds between the `overdue` check and entering `extracting`, and the probe's `probeRows != rows` comparison, which runs after `extracting` returns. Neither affects accounting correctness.

- **Visibility change is acceptable.** `ReadReservations` and `PageHold` became public because the public `RestPagedFetch` constructor now takes a `ReadReservations`. A package-private type there would escape its scope. `DefaultReadPools`, `WeightedReadPool` and `PrincipalSlots` were already public. The `ReadReservations` constructor stays private, and its mutators (`parsed`, `register`, `clearPending`, `isClosed`) stay `private[connectors]`.

- **File length.** No file the PR creates or grows is over about 400 lines. The largest new file is `DefaultReadPoolsSpec` at 252 lines. `SourceService.scala` is 505 lines but changed only +3/-3, so it did not grow.

- **CLAUDE.md "Per-source read limits" matches the code:**
  - 82 B per value and per key, plus 4.25 B per byte (`SourceReadLimits:45-48`);
  - a 384 MB parse pool and a 256 MB body pool;
  - a 30 s pool timeout (`DefaultReadPools:137`);
  - 4 slots per principal (`SourceReadLimits:43`), with the matching busy message.

- **HEL-1012 is unchanged.**
  - `LargeReadGate.scala` is not in the diff.
  - `withReads` returns `ReadReservations.Off` when the limit is above the default, so opt-in reads still hold only the permit.
  - `RowCapRunSpec` is not in the diff, so its permit-order test title is byte-identical.

- **Shards I ran (lane DB, `nice -n 19 sbt -J-Xmx3g`):**
  - `com.helio.services.sources.*`: 463 passed, 0 failed, 3 canceled (measurement-only), EXIT 0.
  - `com.helio.services.pipelines.*`: 963 passed, 0 failed, 2 canceled, EXIT 0.
  - `com.helio.domain.connectors.*`: **1 failure, reproduced.** See CR1 below.

### Verdict: REFUTE

### Change Requests

1. **`DefaultReadDriverSpec` "keep a mid-read body's capacity held after the paging deadline completes the fetch, and free it when the body ends" (lines 151-161) is a timing race. It fails reproducibly when the connectors package runs.**
   - **Results at HEAD (74bdfe76a):**
     - 2 of 2 package runs failed (`skeptic2-connectors.log`, `skeptic2-connectors-2.log`), each with `0 was not equal to 1 (DefaultReadDriverSpec.scala:157)`.
     - It also failed at 9969d4e8c (`sk2-old/connectors.log`).
     - It is latent from cycle 2: round-1 HEAD 83556e0d2 failed 1 of 3 package runs (`sk2-r1/connectors-1.log`, `0 was not greater than 0 (DefaultReadDriverSpec.scala:156)`).
     - It passes when run alone or in its own fork group (6/6 and 3/3). That is how the 3/3 green in evaluation-2 and the round-1 gate missed it.
   - **Root cause (from the logs):**
     - `RestPagedFetch.bodyTimeout` is `min(timeLeft, 30 s)`. So page two's `toStrict` timeout ends at the same instant as the 1 s paging deadline. The logs show `HttpEntity.toStrict timed out after 996/997 milliseconds` next to each failure.
     - When the body timeout runs first, the page path releases its body and slot (`releaseBodyAndSlot` releases the body, then the slot). That can happen before line 156 or 157 reads them.
     - The test's premise, "the body of page 2 is still buffering", therefore has a window of about zero. Production behaviour is correct (the body reservation is released when buffering ends). The test is not.
   - **Impact:** CI runs fork groups concurrently (`HEL924_TEST_GROUP_CONCURRENCY=2`) on slower runners, so this will fail main intermittently.
   - **Required:**
     - Make the case deterministic: the deadline must fire well before the body read can time out. One option is the existing `startTimer` seam or a fake `nowMillis`, so `timeLeft`/`bodyTimeout` still see time left when the deadline fires. Another is a stub whose page-two body is held where no deadline-aligned timeout applies.
     - Keep the assertions that the body and slot are held after close and freed after `block(...)`.
     - Show the fixed case green in at least 3 consecutive `testOnly com.helio.domain.connectors.*` runs.
     - Commit a mutation red: for example, `finish()` releasing the page's body/slot, with the test failing on its assertion.
     - Check the similar deadline cases in `DefaultReadLeakSpec` ((a) probe outliving the fetch, (c) parse-pool waiter) for the same deadline-aligned body timeout, and fix any that share it. They passed in all my runs.

### Non-blocking notes

- The executor did not run a full testFull after cycle 3. I ran the connectors, sources and pipelines packages. I did not run `api.*`. Once CR1 is fixed, the evaluator should run the full testFull (10 shards), because main was merged in.
- The evidence set has no loop-site-only mutation (`evidence/red-finish-ignores-extraction.txt` covers both sites at once). My `mut1.log` run shows the loop-site test is independently red. Committing that red run is optional.
- No gate defect: no report in this chain relies on mtime ordering.
