## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed: `000886961...6644fb41e`. The code is that of `c75b95cd8`; the last commit ticks one box in `tasks.md`.
"The private note" is `evaluation-1-private.md` in the run's private evidence.

### Phase 1: Spec Review — FAIL
Issues:
- See change request 1.
- Everything else matches the plan. The ASCII price (D3, added after the design review) is an upper bound: see Phase 2.
- Changed tests: `SqlConnectorGuardSpec` has exactly the three cases the owner agreed to, and the write-through case was split without losing its
  assertion on the state of the server. `SqlTlsSpec` and `SqlRowReaderSpec` have one assertion each, following a setting. I found no other weakened
  guard, permission or TLS test.
- Nothing in the change goes beyond the plan. `SqlRowReader.scala` is not touched. No new user-facing text. I found no wording in the diff or the commit
  messages that breaks C1.

### Phase 2: Code Review — FAIL

Gates:
- `backend-test`: REUSED, on this code. Log `backend-test-1798792568825-1153096.log`: `sbt testFull`, 17,621 passed, 0 failed, 35 canceled (gated
  measurements), exit status 0.
- Frontend gates do not apply. `check:scala-quality`, `check:openspec`, `check:schemas`, `check:test-rules`: pass.

What I ran myself, on a detached copy that is removed again:
- 4,000 random answers (splits, read sizes, offsets, `skip`, single-byte reads, dropped notices, fetches): the driver's side got the right bytes each time,
  the charge equalled what the stream says is held after every read, and nothing stayed in the pool.
- `PgAnswerHeapSpec` with its switch on: every measured figure is within what is counted.
- The Room, Sync, Server and Account specs six times, and once held to one core: 61 of 61 each time, about 9 s (17 s on one core). Their waits are latches or
  polls with a bound. I see no timing risk.
- Seven mutations of my own. Four fail a test, as they should: the ASCII scan judging only the last part of a cell, `verify` without the
  wrapper, TLS input unchecked, a sync without the helper. See change requests 3 and 4.

Sound, read against the driver's source:
- State machine: messages split anywhere, dropped messages, the kept-back ready-for-query, end of stream, timeouts and repeated refusals.
- ASCII price: only `getString` can meet a cell over the mark, because the SQL type follows from the type id, and number, boolean and bit types have short
  limits. One byte outside ASCII, or a cell at or under the mark, has the full factor.
- TLS: `verify` and `insecure` keep their trust, host name and session checks. Any socket that is not a checked one is refused. Reconnects and cancels
  use the same factory.
- Pool: success, failure, cancel, deadline, refusal and close each leave the account at zero.

Issues: change requests 1 to 4.

### Phase 3: UI Review — N/A
Backend only. `ApiRoutes.scala` and `schemas/` are untouched, and the spec delta has no visible effect.

### Overall: FAIL

The approach and nearly all of the code are sound. The four requests are small: two corrections of a few lines, each tried on my copy with the affected
specs green, and tests for what is not yet shown.

### Change Requests

1. **`PgAnswerCheck.scala`: when the earlier batch is given back.** Add a case to `PgAnswerAccountSpec`. Private note, item 1.
2. **`SourceRowsPool.scala:183` (`RowsHold.repay`): start a waiting root when free share comes back.** `borrow` can take a run's free share, and `repay` returns it
   without calling `drain()`. If a sibling ends in between, a root whose whole claim fits again stays queued until the next sibling ends. In a
   request-bound run it can then be refused as busy. Shown with a unit of 1,000: A and C open 300 each, B waits for 500, A holds 700 beside its rows, C settles, A goes
   back to 0. B has 700 free and does not start; before this change it started when C settled. Call `drain()` after the lock is released when
   `toFree > 0`. Add that sequence to `RowsAccountBeyondSpec`.
3. **Show in a test that a read and a sync are charged**, where production does it. Private note, item 2.
4. **`PgAnswerAccountSpec`, "be charged with it, exactly ...": `read.stream.available() should be >= ready().length` cannot fail.** The next part of the test's own input
   already satisfies it; with `waiting.length` removed from `PgAnswerStream.available` all specs pass. Compare with the exact number, or ask when no further part follows.

### Non-blocking Suggestions
- `PgAnswerStream.charged`: if `held.attach` itself finds no room, `detach` is not run, because the inner `try` starts after it. With production limits it cannot happen, and the
  connection is closed anyway. Moving `attach` inside the inner `try` makes the rule hold without an argument.
- `PgAnswerWeightsSpec` takes 19 s of the suite, most of it `Thread.sleep(30)` and collections: four rounds per reading, four readings per case. Fewer rounds would do, given its margins.
- `PgScriptedServer.connections` is not used.
- `PgCheckedSockets.scala:36`: one word in a comment.
- `PgAnswerServerSpec`, the 16 MiB figure: private note, item 3.
- One of my commands (`sed -i`, on my own copy) was refused by the agent guard. I used the route it names, `git apply` on patches.

(Shortened after the review; the run's evidence keeps the full text.)
