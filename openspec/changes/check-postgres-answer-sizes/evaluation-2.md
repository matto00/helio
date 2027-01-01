## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed: `6644fb41e..d3326a4c5`, and what it touches. Private detail: `evaluation-2-private.md` in the run's private evidence.

### Change requests of evaluation-1.md

1. **When the earlier batch is given back: RESOLVED, with a test.**
2. **Start a waiting root when free share comes back: RESOLVED.** `RowsHold.repay` calls `drain()` after it releases its lock. The new `RowsAccountBeyondSpec` case fails without it.
   The group claim specs pass. `settle` and `close` keep their order: a closed unit has no root left to start.
3. **Show that a read and a sync are charged where production does it: RESOLVED.** With `null` in place of the account in `SqlClaimedRead`, the new `PgAnswerRoomSpec` case
   fails. With `null` in `SqlSyncRead`, the new `PgAnswerSyncSpec` case fails. In both, the kept rows alone fit.
4. **The assertion on `available()`: RESOLVED.** It compares with the exact number and fails without the kept-back bytes.

The suggestions are taken too: `attach` inside the `try`, fewer rounds in `PgAnswerWeightsSpec` (2 s instead of 19 s, with the same margins), the unused method, the comment and
the figure in `PgAnswerServerSpec`, which still fails in all three transports when the cell rule is removed.

### Phase 1: Spec Review — PASS
Issues: none. D3 says when a batch is given back, as built. No guard, permission or TLS test changed
since evaluation 1. Nothing was added beyond the requests and suggestions. The new text follows C1.

### Phase 2: Code Review — PASS

Gates:
- `backend-test` was **not** run on this code. It last passed on `c75b95cd8`. On the orchestrator's instruction the one full suite on the final code comes after the reviews,
  so this verdict rests on the affected specs. The full suite must pass before the merge.
- `check:scala-quality`, `check:openspec`, `check:test-rules`: pass. The frontend gates do not apply.

Run by me on a detached copy, removed again:
- All `PgAnswer*` (with `PgAnswerHeapSpec` switched on), `PgChecked*`, `PgStatement*`, `RowsAccount*`, `SourceRows*` and `SqlSync*` specs, with two probes of my own:
  271 passed, 0 failed, 1 canceled (a gated measurement).
- The group claim specs of the engine, services and routes, and the `SqlRowReader`, `SqlConnectionPool`, `SqlTls*` and `SqlConnectorGuard` specs: 330 passed, 0 failed, 8 canceled (gated).
- 4,000 random answers with new splits, many of them of one to four bytes: right bytes, exact charge after every read, nothing given back before a fetch's last byte has passed,
  nothing left in the pool.
- Seven mutations: the order of giving back, no `drain()`, a read without its account, a sync without its account, `available()` without the kept-back bytes, no cell rule, no detach. Each fails a test.
- The Room, Sync, Server, Weights and RowsAccountBeyond specs five times and once held to one core: 67 of 67 each time, 11 s (20 s on one core).

Issues: none.

### Phase 3: UI Review — N/A
Backend only.

### Overall: PASS

### Non-blocking Suggestions
None.

(Shortened after the review; the run's evidence keeps the full text.)
