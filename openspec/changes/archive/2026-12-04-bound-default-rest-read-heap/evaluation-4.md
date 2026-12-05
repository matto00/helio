## Evaluation Report — Cycle 4 (evaluation-4.md)

Reviewed HEAD `2545c027dfd2480687bce838b3a2d47e38482af6` on `bug/bound-default-rest-read-heap/HEL-1961`. This equals the pushed `origin/bug/bound-default-rest-read-heap/HEL-1961`. Fresh `origin/main` (`af2a9bbea`) is an ancestor of HEAD. The spawn-cwd guard printed `READY`. `resolve-review-base.sh` printed `af2a9bbeaa4202f63c9ce7df8748910acccf4d63`.

Scope: the owner extended the final gate only for skeptic-final-4's CR1-CR3. This report reviews the delta `9fe291b86..2545c027d`. It is two commits:
- `6762beaf5` adds the red test and its evidence. It contains only `DefaultReadExtractionSpec.scala` and `evidence/red-deadline-before-extraction.txt`.
- `2545c027d` adds the fix. It contains only `ReadReservations.scala`, `RestPagedFetch.scala` and `tasks.md`.

The whole backend suite was re-run at HEAD (below).

### Phase 1: Spec Review — PASS
Issues: none.
- **CR1 (atomic closed check).** `ReadReservations.extracting` (`ReadReservations.scala:79-88`) checks `closed` and sets `extractingNow = true` in one `lock.synchronized` block. If the holder is already closed, it returns `None` and the body never runs. Both call sites now treat `None` as the read having closed:
  - The paging loop (`RestPagedFetch.scala:85`) maps it to `budgetError`.
  - The probe (`RestPagedFetch.scala:132`) falls to the `case _` arm, which is `Inconclusive`.

  With `Off`, behaviour is unchanged (see Phase 2).
- **CR2 (red test).** `DefaultReadExtractionSpec` gained a paging-loop case and a probe case. Each uses the `startTimer`/`nowMillis` seams. I verified the red result myself (Phase 2).
- **CR3 (truthful text).** The class doc, the `extracting` doc and the `reads` parameter comment in `RestPagedFetch` now describe the actual guarantee: extraction cannot start once the read is closed, and once started it keeps the reservation until it returns. `tasks.md` 7.4 records the fix and its red evidence.
- The spec's SHALL ("the reservation SHALL stay held until that work ends") now holds. A page either never starts extraction, or keeps its reservation for the whole extraction.
- `workflow-state.md` constraints are honoured by this delta: no `.env` access, and no rendered-file edits.

### Phase 2: Code Review — PASS
Issues: none blocking.

**Red evidence is genuine.** I created `git worktree add --detach <scratchpad>/eval4-red-HEL-1961 6762beaf5`. That commit is `9fe291b86` plus the test and evidence only, with no production change. I ran `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.domain.connectors.DefaultReadExtractionSpec"` there, against the lane DB.
- Exit was 1. Both new cases FAILED, at `DefaultReadExtractionSpec.scala:80` and `:95`.
- Those are the key assertions: `toRows` did not run, OR `parse.inUse > 0` while it ran. They are not the pool-at-zero lines.
- The two pre-existing cases passed.
- This matches `evidence/red-deadline-before-extraction.txt` exactly.
- The log is `.concertino/scratch/HEL-1961/eval4-red.log`.
- I then removed the scratch worktree with `git worktree remove --force`, and `git worktree list` shows no straggler.

**The test models the window faithfully.**
- In the paging loop, `afterIssue(1)` arms the clock. The next `nowMillis` read is the `overdue` call in `case Right(_) if overdue`. The `Left` guards are not evaluated for a `Right`, and the stub issuer makes no clock read after arming.
- That read runs the captured `onDeadline` (`hit=true`, result completed) and then `finish()`. It returns 0, which is less than `deadlineAt` (60 000), so `overdue` is false and the code proceeds into `extracting`. That is exactly the interleaving skeptic-final-4 described.
- The probe case arms on issue 2 and hits `case Right(probe) if !overdue` in the same way.

**The fix closes the window in both orderings.**
- *`finish` first:* `closed = true`, and `extractingNow` is false, so `releaseHeldParse` runs. `extracting` then sees `closed` and returns `None`, so `toRows` never runs.
- *`extracting` first:* `extractingNow = true` under the lock, so a later `finish` sees it and skips the release. The `finally` reads `closed == true` and releases.
- *Interleaving inside `finish`:* `finish` sets `closed` and then reads `extractingNow` in a second synchronized block. If an in-flight extraction's `finally` runs between the two blocks, both sides may call `releaseHeldParse`. That method swaps `heldParse` to 0 under the lock, so the second call releases 0 and there is no double release. A new extraction cannot enter between the two blocks because `closed` is already true.

**No leak.** In the `None` path, the page's parse reservation was already handed to the holder by `parsed()`.
- If `parsed()` ran after the close, it released at once.
- If it ran before the close, `finish` released it, because `extractingNow` was false.

The new tests assert that every pool (`parse`, `body`, `slots`) returns to 0 in both cases, and they pass at HEAD.

**`Off` and the opt-in path are unchanged.**
- `Off` is `new ReadReservations(None)`. Its `finish` is `pools.foreach`, a no-op, so `closed` is never set and `extracting` always returns `Some(body)`.
- The `finally`'s `pools.foreach(releaseHeldParse)` is a no-op too.
- The opt-in path (`RestApiConnectorDriver.scala:84`, `limit > issuer.defaultLimit` gives `Off`) therefore behaves exactly as before: `Some(Left)`/`Some(Right)` carry the old `Left`/`Right` semantics, and the `overdue` guards are untouched.
- Only these two call sites use `extracting` (grep of `backend/src/main`).

**The outcome mapping is sound.** `closed` is set only by `finish`, which runs after the outer result has already completed (deadline `trySuccess`). So the loop's `budgetError` / `Inconclusive` value for `None` is discarded by `tryComplete`. It changes nothing observable.

**File length.**
- Touched in this round: `ReadReservations.scala` 168 lines, `RestPagedFetch.scala` 146, `DefaultReadExtractionSpec.scala` 133.
- Over the whole branch, the only touched code file over 400 lines is `SourceService.scala` at 505. It is 505 on main too, not grown (net 0, 3+/3-), and pre-existing, as evaluation-3 also noted. `test-suite-weights.tsv` is data.

**Gates. My own fresh runs at HEAD `2545c027d`, logs in `.concertino/scratch/HEL-1961/eval4-*`:**

| Gate | Result |
|---|---|
| `sbt testFull` shard 0/10 | exit 0, guard failed=0 aborted=0 unreadable=0, 442 succeeded, 1 canceled |
| shard 1/10 | exit 0, guard clean, 1005 succeeded |
| shard 2/10 | exit 0, guard clean, 1067 succeeded (includes `DefaultReadExtractionSpec`, all 4 cases green) |
| shard 3/10 | exit 0, guard clean, 1271 succeeded |
| shard 4/10 | exit 0, guard clean, 1260 succeeded |
| shard 5/10 | exit 0, guard clean, 1889 succeeded |
| shard 6/10 | exit 0, guard clean, 1179 succeeded, 1 canceled |
| shard 7/10 | exit 0, guard clean, 1373 succeeded |
| shard 8/10 | exit 0, guard clean, 1227 succeeded |
| shard 9/10 | exit 0, guard clean, 1100 succeeded, 3 canceled |
| `npm run lint` | exit 0 |
| `npm run format:check` | exit 0, "All matched files use Prettier code style!" |
| `npm run check:cloud-run-cpu` | exit 0, "check-cloud-run-cpu OK" |
| `npm run check:cloud-run-cpu:selftest` | exit 0, "check-cloud-run-cpu selftest OK" |

- Every sbt run used `nice -n 19`, `-J-Xmx3g`, one JVM at a time, and the lane DB (`helio_hel1961`).
- No known flake fired. `RowCapRunSpec` (shard 0) and `RowCapReadPathsSpec` (shard 1) passed.
- `openspec validate` was skipped (the change is archived), as instructed.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change in this delta. The canonical spec sync was reviewed in cycle 3 and is unchanged.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- In `DefaultReadExtractionSpec.scala:80` and `:95`, the form is `withClue(msg)(cond) shouldBe true`. This applies `shouldBe` outside `withClue`, so the clue is never attached to a failure. The red log shows only "false was not equal to true".
  - The assertion is still correct and red.
  - Writing `withClue(msg)(cond shouldBe true)` would make the diagnostic message appear.
