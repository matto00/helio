## Skeptic Report — final gate (round 5, skeptic-final-5.md)

Reviewed HEAD `09a91bbdfc21335ae3fa13bd30885d87d0b2237a` on `bug/bound-default-rest-read-heap/HEL-1961`. The spawn-cwd guard printed `READY`. `resolve-review-base.sh` printed `af2a9bbeaa4202f63c9ce7df8748910acccf4d63`. The worktree was clean before this report. Scope: the owner extended the final gate for skeptic-final-4's CR1-CR3 only.

### What I verified (with evidence)

**1. Nothing else changed since round 4.**
- `git diff --stat 927a0718b..HEAD` lists 7 files:
  - `ReadReservations.scala` and `RestPagedFetch.scala` (the fix);
  - `DefaultReadExtractionSpec.scala` (the new tests);
  - `evidence/red-deadline-before-extraction.txt`, the `tasks.md` 7.4 line, `skeptic-final-4.md` and `evaluation-4.md`.
- No other production, test, script, infra or spec file changed.
- `6762beaf5` contains the test and the evidence file only. `2545c027d` contains the two production files and `tasks.md` only. `2545c027d..HEAD` is `evaluation-4.md` only.

**2. CR1: the check is now atomic, and the window is closed in both orderings.** I read `ReadReservations.scala:75-103`.
- `extracting` checks `closed` and sets `extractingNow = true` in one `lock.synchronized` block. If the holder is already closed, `body` never runs and the method returns `None`.
- `finish` sets `closed = true` under the lock. Then, in a second lock acquisition, it reads `extractingNow` and releases only when that flag is false.
- **Ordering A: finish takes the lock first.** Every later `extracting` sees `closed`, returns `None`, and `toRows` never runs. `finish` saw `extractingNow == false`, so it released `heldParse`. No extraction runs without a reservation behind it.
- **Ordering B: extracting takes the lock first.**
  - If `finish` then sees `extractingNow == true`, it skips the release. The `finally` in `extracting` then sees `closed == true` and releases.
  - If extraction ends between `finish`'s two lock blocks, both sides call `releaseHeldParse`. That swaps `heldParse` to 0 under the lock, so the second call releases nothing. There is no double release.
- **Call sites.** In the paging loop (`RestPagedFetch.scala:84-87`), `None` maps to `budgetError`. At the probe site (`:128-132`), `None` falls into `case _` and becomes `Inconclusive`. In both cases the deadline's `trySuccess` already completed the result with that same value, so nothing the caller can see changes.
- **`Off` is unchanged.** `finish` is `pools.foreach`, so `closed` is never set on `Off`, `extracting` always enters, and the `overdue` guards are untouched.

**3. CR2: the red is genuine, and I reproduced it myself.**
- The `DeadlineInWindow` seam captures the timer. On the first clock read after `arm()`, it runs the deadline `Runnable` and `finish()` inline, then reports "not overdue".
- I traced which clock read that is:
  - In the loop, `arm` fires in `afterIssue` for page 1. The next `nowMillis` call is the `Right(_) if overdue` guard, because `hit` is still false at that point.
  - At the probe site, `arm` fires on issue 2. The next call is the `Right(probe) if !overdue` guard. The pre-issue `if (overdue)` check runs before `arm`.
- So the seam reproduces exactly the interleaving round 4 described.
- **Red run.** I created a detached worktree at `6762beaf5` (pre-fix production code with the new test) in `.concertino/scratch/HEL-1961/sk5-red-wt` and ran `testOnly com.helio.domain.connectors.DefaultReadExtractionSpec` there. Log: `sk5-red.log`.
  - Exit 1, guard `failed=2`.
  - Both new cases fail at `DefaultReadExtractionSpec.scala:80` and `:95`. Those lines are the "toRows not run OR parse.inUse > 0" assertions.
  - The two pre-existing cases pass.
  - I removed the worktree afterwards with `git worktree remove`; `git worktree list` no longer shows it. I used no archive and no copy.
- `git diff 6762beaf5 HEAD -- backend` is only the two production files, so the green at HEAD comes from the fix and not from a change to the test.

**4. CR3: the text is truthful.**
- The class doc (`ReadReservations.scala:13-17`), the `extracting` doc (`:75-78`) and the `reads` parameter comment in `RestPagedFetch.scala` now describe the guarantee from section 2: once closed, extraction cannot start, and a started extraction holds its reservation until it returns.
- `tasks.md` 7.4 records the fix and its red evidence.
- The canonical spec's SHALL ("released ... when the work they cover (buffering, parsing, extracting rows) ends ... stay held until that work ends") is now held by the code.

**5. Gates at HEAD.**
- I ran `testOnly com.helio.domain.connectors.* ... RowCapReadPathsSpec RowCapRunSpec DefaultReadRunLimitsSpec` at HEAD (`sk5-head-connectors.log`). Exit 0, 913 succeeded, 0 failed, guard `failed=0 aborted=0 unreadable=0`.
- Round 4's run of the same set had 911 tests; the difference is the 2 new tests.
- Each of these suites appears once as a header: DefaultRead{Extraction,RunLimits,Driver,Leak,Heap,Pools}Spec, RowCapReadPathsSpec and RowCapRunSpec.
- **evaluation-4's shard logs.** All 10 `eval4-shard*.log` files show guard `failed=0`. Their succeeded counts sum to 11,813.
  - `eval4-shard2.log` contains both new DefaultReadExtractionSpec cases passing.
  - The new tests are red without the fix (section 3), so a pass shows the shard ran a tree that contains both the test and the fix. That is content evidence, not mtime evidence.
  - No production file changed after `2545c027d`, so these logs cover HEAD's production tree.

**6. Acceptance criteria.**
- The AC-bearing code that round 4 traced is unchanged apart from the extraction-entry fix:
  - AC1: the pre-parse scan and estimate in `RestRequestIssuer.decode`, with the 384 MB budget.
  - AC2: the body and parse pools, and 4 slots per principal.
  - AC3 and AC4: `measurements.md` and `DefaultReadHeapSpec`, green above.
- The fix tightens AC2's bound: no extraction can now run without its parse reservation. It touches nothing else.

Gate-defect check: no report I relied on discloses unsound evidence mtimes. I made no mtime-ordering inference.

### Verdict: CONFIRM

### Non-blocking notes
- In the two new cases, `withClue(msg)(bool) shouldBe true` wraps only the boolean, so the failure output shows "false was not equal to true" without the clue text (see `sk5-red.log`). This is cosmetic. Moving `shouldBe true` inside the `withClue` would surface the message.
