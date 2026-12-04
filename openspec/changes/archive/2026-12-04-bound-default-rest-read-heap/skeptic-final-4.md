## Skeptic Report — final gate (round 4, skeptic-final-4.md)

Reviewed HEAD `927a0718b9cf0a0453b3143b0ad259b7960ebb9d` on `bug/bound-default-rest-read-heap/HEL-1961`. Spawn-cwd guard: `READY`. `resolve-review-base.sh` returned `af2a9bbeaa4202f63c9ce7df8748910acccf4d63`, which is the freshly fetched `origin/main`. `origin/main` is an ancestor of HEAD. The worktree was clean before this report.

### What I verified (with evidence)

**1. What changed since the round-3 CONFIRM (`ad46a04fe`)**
- `git diff ad46a04fe HEAD` over every non-archive file the branch touches shows only two files. `openspec/specs/source-read-limits/spec.md` has the archive sync of the delta. `backend/project/test-suite-weights.tsv` has main's wave-4f rows. The production and test Scala, the scripts, the infra files, CLAUDE.md and the docs are byte-identical to what round 3 reviewed.
- `git diff 22a74c83e HEAD` is `evaluation-3.md` only. So evaluation-3's shard logs, if they ran at 22a74c83e, also cover HEAD's tree.

**2. Weights and partition after the merge**
- `git diff af2a9bbea...HEAD -- backend/project/test-suite-weights.tsv` adds exactly 6 rows: DefaultReadDriverSpec, DefaultReadExtractionSpec, DefaultReadHeapSpec, DefaultReadLeakSpec, DefaultReadPoolsSpec and DefaultReadRunLimitsSpec. It changes or drops no row of main's.
- Each of the 6 rows names a class that exists under `backend/src/test`. There are no duplicate class rows.
- I ran `HELIO_TEST_SHARD_COUNT=10 HELIO_TEST_SHARD_INDEX=0 sbt testFull` at HEAD (`sk4-shard0.log`): exit 0, `[hel1468-guard] failed=0 aborted=0 unreadable=0`, 442 succeeded, 1 canceled. `TestShards.select` runs `verifyExactlyOnce` over all shards before any test runs, so this proves the whole partition. The counts match evaluation-3's shard 0 exactly (442/1), which supports the claim that its logs come from this tree.
- On trusting evaluation-3's other shards: the log mtimes (13:58 to 14:29) fall after 22a74c83e's commit time (12:33). That is mtime evidence, so I disclose it as weak. The 442/1 match is content evidence and is the stronger of the two.

**3. Connector package and related specs, my own run**
- `testOnly com.helio.domain.connectors.* DefaultReadRunLimitsSpec RowCapReadPathsSpec RowCapRunSpec` (`sk4-connectors.log`): exit 0, 911 succeeded, 0 failed, guard clean.
- Each of these appears in that log as a suite header: DefaultRead{Driver,Extraction,Heap,Leak,Pools,RunLimits}Spec, JsonValueScanSpec, LargeReadHeapSpec, RowCapReadPathsSpec and RowCapRunSpec.
- `check-cloud-run-cpu.mjs` passes (`check-cloud-run-cpu OK`), and so does its selftest. `--memory=2Gi` is set in both `cd-backend.yml` `flags:` and `infra/deploy-backend.sh`.

**4. Tracing the ACs to the code**
- **AC1.** `RestRequestIssuer.decode` scans and estimates the body, and a page over budget gets `tooDenseMessage` before it is parsed (`RestRequestIssuer.scala` `case Some(h)` branch). The budget is `SourceReadLimits.DefaultReadBudgetMb = 384`.
- **AC2.** The bound is the body pool (256 MB), the parse pool (384 MB) and 4 slots per principal (`DefaultReadPools`, `ReadReservations.begin`, `PageHold.toParse`).
- **AC3/AC4.** These are covered in measurements.md and by `DefaultReadHeapSpec` (green above).
- **Owner rulings.** Both are implemented as ruled: the 2 GiB container, and the separate pool with 4 slots per principal and its busy message.
- **Error surfacing.** `SourceReadLimits.isLimitError` strips the `Page n:` prefix.

**5. The evaluation-3 window. This contradicts the SHALL.**

I read `RestPagedFetch.scala:79-84`, `RestPagedFetch.scala:124-126` and `ReadReservations.scala:74-98`.

The paging loop runs in this order:
1. It evaluates `case Right(_) if overdue`, which is false.
2. It then calls `reads.extracting(toRows(page.json)...)`.
3. `extracting` sets `extractingNow = true` only on entry.

Meanwhile the deadline timer runs `onDeadline`: `hit.set(true)`, then `result.trySuccess`. That completes the outer future, and `withReads`' `transform` calls `reads.finish()` on another thread.

If `finish()` runs between steps 1 and 3, it sees `extractingNow == false` and runs `releaseHeldParse`. It returns the page's parse reservation to the pool. Then `extracting` runs `toRows` over the live AST and builds `acc ++ rows`, with no reservation behind it. The HEL-1901 probe site (`case Right(probe) if !overdue => reads.extracting(...)`) has the same window.

This is not a measurement artefact. It follows from the code: the `overdue` check and the flag are not atomic with respect to `finish`.

Why this breaks the binding text, not only an ideal:
- The spec delta, and now the canonical spec, says: "SHALL release them ... when the work they cover (buffering, parsing, extracting rows) ends ... When a read is abandoned while such work is still running, the reservation SHALL stay held until that work ends." Here the reservation is released before the extraction it covers has even started, and the extraction then runs.
- The code's own comment at `RestPagedFetch.scala:35` says extraction runs "so a deadline that completes the fetch cannot release it". `ReadReservations.scala:14-15` says "a page still being extracted ... keeps it". Both claims are false in this window.
- skeptic-final-1 (finding on this same invariant) required exactly this: fix it, or correct the spec sentence and the doc comment to disclose the window. Round 2 fixed the main case. This residue was then called "non-blocking" by skeptic-final-2 and evaluation-3, but nobody fixed it or disclosed it.

The impact is small:
- The pool over-commits by at most one page's estimate, for the length of one extraction.
- It happens only when the deadline fires within a few instructions of the check.
- The pools' accounting stays consistent: no double release and no leak.

That is why the fix is cheap. It is still a spec-divergence: the heap-bound requirement this ticket exists to deliver claims an invariant the code does not hold. The cost of closing it is a few lines.

### Verdict: REFUTE

### Change Requests

1. **Make the "already closed" decision atomic with entering extraction** (`ReadReservations.scala:76-83`, `RestPagedFetch.scala:79-84` and `:124-126`).
   - Have `ReadReservations.extracting` check `closed` under the same lock that sets `extractingNow`. If the holder is already closed, it must NOT run the body: return a signal the loop maps to `budgetError` (and the probe maps to `Inconclusive`).
   - Equivalently, set the flag first and evaluate `overdue` inside the extracting scope. Since `onDeadline` sets `hit` before it completes the result, either `extracting` sees the close, or `finish` sees `extractingNow`.
   - With `ReadReservations.Off`, behaviour must stay as it is today: `closed` is never set, and the `overdue` guard remains.
2. **Add a deterministic regression test that is red on the current code**, for example in `DefaultReadExtractionSpec`, using the existing `startTimer` and `nowMillis` seams.
   - Make the `nowMillis` read that the post-page `overdue` check performs run the captured deadline `Runnable` synchronously. Then wait (`eventually`) until the holder is closed and `finish` has run, and only then return a not-yet-overdue time.
   - Assert that `toRows` is not invoked. Or, if the design keeps extracting, assert that `parse.inUse` is still non-zero while `toRows` runs. Then assert all pools return to 0.
   - Cover both the paging-loop site and the probe site.
   - Record the red output under the change dir's `evidence/`. Do not use `mutate.sh`: its path points at the pre-archive change dir.
3. **Keep the text truthful.** After the fix, the comments at `RestPagedFetch.scala:35` and `ReadReservations.scala:14-15/74-75` must describe the guarantee the code actually gives. Add a tasks.md entry (7.4) recording the fix and its red evidence.

### Non-blocking notes
- evaluation-3's other suggestions are still fair and remain optional: an `extractingNow` counter or a comment, the lagging-clock comment, and the stale "768 MB" wording in two other canonical specs.
- Gate-defect check: no report I drilled into disclosed unsound evidence mtimes. The only mtime inference I relied on (evaluation-3's log times) is disclosed in section 2 and corroborated by content (the shard-0 counts).
