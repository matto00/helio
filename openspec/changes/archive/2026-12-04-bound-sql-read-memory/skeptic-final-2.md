## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `d43aef95b0aa32e37181302c4fe6468f00ea5ce8`. I resolved the review base live with `resolve-review-base.sh` (exit 0): `1c0faea99256b358fc9abff0b34faad441dd9b58`. That is origin/main, which is the merge parent at `1198c2f39`, so main has not moved.

Since round 1, the production changes are:
- `SqlRowReader.scala`: the `finally` block was reordered and a comment added.
- `SqlConnectorDriver.scala`: one scaladoc line was fixed.

The test changes are in `FakeStreamingJdbc` (new `onAbort`, `closeBlocksUntilAbort` and `abortThreads` hooks) and two new specs in `SqlRowReaderSpec`.

Evidence is persisted under `/home/matt/Development/helio/.concertino/runs/HEL-1963/evidence/.concertino/scratch/HEL-1963/skeptic-final-2/`:
- `mut-diff.txt`, `mut-perrow.out`, `mut-perrow-rerun.out`
- `mut2-diff.txt`, `mut-cancel-first.out`
- `gate-connectors.out`, `gate-sources-engine.out`

### What I verified (with evidence)

**(a) Round 1's CR 1: the per-row abort is now pinned by a test that can fail. Met.**

I applied round 1's exact mutation in a detached scratch worktree at d43aef95b. The catch block's two abort lines were replaced by `if (mapped.isInstanceOf[SqlReadLimitException]) abort()` (`mut-diff.txt`).
- **Run 1** (`mut-perrow.out`): `SqlRowReaderSpec` went 15 passed, 1 failed. The failure is the new spec "abort from the reader thread ... when only the per-row check can reach the deadline", with `0 was not equal to 1 (SqlRowReaderSpec.scala:154)`: no abort was recorded at all.
- **Run 2** (`mut-perrow-rerun.out`): the same spec failed again, and so did "never both succeed and abort" (`:178`, a failed read with 0 aborts). That second spec catches the mutation only when the per-row path wins the race, which is why it passed in run 1.
- The new spec's red is stable across both runs.
- **Without the mutation it passes:** it is green in the full gate run at HEAD (`gate-connectors.out`).
- **Why the construction is sound:**
  - Read 1's timer abort blocks inside `onAbort` on a latch, which occupies the single `sql-read-deadline` thread.
  - Read 2's timer therefore cannot run, and only the reader thread can abort read 2.
  - The spec asserts exactly one abort, that it came from a thread other than `sql-read-deadline`, and that it happened before `rs.close`.
  - The latch is released in a `finally`, so a failure does not leak a blocked thread past the spec.

**(b) The `finally` reorder: close rs/stmt, then CAS RUNNING to FINISHED, then `task.cancel`.**

I worked through each path at `SqlRowReader.scala:42-77`:
- **Success:**
  - `:60` moves RUNNING to FINISHED before the `finally` runs, so a timer that fires during the closes loses its CAS and never aborts.
  - The connection is returned to the pool only after `read` returns, and by then the task is cancelled and the state is FINISHED.
  - If the timer wins first, `:60` loses its CAS and the read reports a deadline. There is no success with an abort.
- **Budget or packet refusal:**
  - The state is still RUNNING when the throw happens, and the catch aborts (`:66`).
  - A timer that fires during the closes can still win its CAS, but `abort()` is a no-op behind the `aborted` AtomicBoolean.
  - The thrown exception was decided before the `finally`, so there is no double outcome.
  - The refusal's message and mapping are unchanged.
- **Deadline:** the catch aborts before the `finally` closes, which is unchanged.
- **Ordinary failure (the drain case):**
  - The timer stays armed during `rs.close()`, so a Connector/J streaming drain is cut off at the deadline.
  - The thrown exception stays the original one.
  - If the timer aborted a pooled PostgreSQL connection here, `giveBack` runs `SqlReadOnlyTxn.end` and `reset` inside a `Try`. Both fail on an aborted connection, so the connection is closed and never kept (`SqlPooledAccess.scala:53-61`).
  - MySQL is not pooled.
- **Mutation that reverts to the round-1 order** (cancel before the closes; `mut2-diff.txt`, `mut-cancel-first.out`): the new drain spec goes red, `15.000284368 was not less than 5.0 (SqlRowReaderSpec.scala:168)`. The red the executor reported is real, and the drain is bounded only by the reorder.
- **Earlier defects stay closed:** the finish-vs-deadline CAS (`:60`), abort-before-close and the deadline type are untouched, and their specs pass at HEAD.

**(c) Acceptance criteria and stop rules.** The round-2 production delta touches only cleanup ordering and one doc line. None of the following is affected: the budget check, the fetch limits (`maxResultBuffer`, `maxAllowedPacket`, fetch sizes), the messages, the heap measurements, or the D2 latency figures. My round-1 trace of AC1-AC3 and of D2, D2a, D3, D4 and D6 therefore stands at this head.

skeptic-design-6's three additions:
1. **The scheduled abort is proven on its own.** Met, unchanged from round 1.
2. **Every deadline exit goes through one path, with abort-before-close.** Now met. The per-row exit's abort is pinned by a failable test, per (a).
3. **A distinct `SqlReadDeadlineException`.** Met, unchanged.

Other checks:
- **Scope:** grepping the branch diff for every file the driver brief forbids finds nothing (exit 1).
- **File length:** the largest changed Scala file is `SqlConnectorDriver.scala` at 354 lines.
- **Stale doc:** the scaladoc at `SqlConnectorDriver.scala:170` is fixed.

**(d) Gates (fresh, lane DB `helio_hel1963`, `nice -n 19 sbt -J-Xmx3g`)**
- `testOnly com.helio.domain.connectors.*` plus `SqlReadLimitMessagesSpec`, `SqlSourceReadLimitEngineSpec` and `SourceReadLimitsSpec`: 53 suites, 946 passed, 0 failed, 2 canceled (the gated heap specs). Exit 0. `RestApiConnectorDriverPendingGuardSpec` passed in this run.
- `testOnly com.helio.services.sources.* com.helio.domain.engine.*`: 118 suites, 2445 passed, 0 failed, 3 canceled. Exit 0.
- `npm run check:scala-quality`: exit 0 (clean, soft warnings only).

### Verdict: CONFIRM

### Non-blocking notes
- The new comment at `SqlRowReader.scala:70-71` says "a success or a refusal has already left RUNNING". That is true for a success and a deadline. A budget or packet refusal is still RUNNING until the `finally`'s CAS. Behaviour is still correct because the abort already happened and `aborted` dedups it, but the comment should say "has already aborted" for a refusal.
- Round 1's note still applies: CLAUDE.md points at `openspec/changes/bound-sql-read-memory/measurements.md`. Repoint it to the archived path at archive time.
- The JVM-wide single deadline thread is still a shared point. A blocking `abort` delays every other read's timer. The per-row check is now proven as the backstop, which bounds the impact for a read that is still receiving rows.

### Gate-defect check (CON-160)
No report I read says its evidence mtimes are unsound. No conclusion here rests on mtime ordering. The evidence is mutation transcripts (red twice, reproduced), green gate transcripts at a pinned HEAD, and cited line numbers.
