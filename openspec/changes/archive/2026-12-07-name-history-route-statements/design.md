## Context

See proposal.md - Why. Current state, verified on 378def496:

- `backend/src/test/scala/com/helio/testsupport/CountingDataSource.scala` is a `DataSource -> Connection -> Statement`
  JDK proxy that increments one `AtomicInteger` per `execute*` call. It sees no SQL text.
- `OutputHistoryQueryCountSpec` wraps the app and privileged pools with it and asserts, per route,
  `small shouldBe large` (3 vs 150 points) and `(app + priv) should be <= Bound` (`AuthenticatedBound = 7`,
  `PublicBound = 10`; the "baseline-found" authenticated test checks only the bound).
- `DashboardListStatementCountSpec` (HEL-2002) and `PipelineContextAnalyzeQueryCountSpec` (HEL-1625) use the same
  `wrap(ds, counter)`; the first asserts only small == large, the second also `<= 16`.

## Goals / Non-Goals

**Goals:** each history-route cap is the length of a named list of statements, every name derived from the SQL text
actually executed; an extra or vanished statement fails naming it; one counting mechanism shared by all count specs.

**Non-Goals:** converting the other count specs (inventory only); changing any production code or statement count;
changing `DashboardListStatementCountSpec`'s or `PipelineContextAnalyzeQueryCountSpec`'s assertions.

## Decisions

**D1. Extend `CountingDataSource`, do not add a second proxy.** Add a recording variant (e.g.
`CountingDataSource.wrap(ds, counter, log)` where `log` is a thread-safe sequence of labels, or a small `StatementLog`
type holding both). The proxy already intercepts `prepareStatement`/`createStatement`/`execute*`; it additionally keeps
the SQL string of `prepareStatement(sql, ...)` with the returned statement proxy, or takes it from the `execute(sql)`
argument for a plain `Statement`, and appends one label per counted `execute*` call. The existing two-argument `wrap`
keeps its exact behaviour (count only), so the other two specs are untouched. Alternative rejected: a separate
labelling proxy beside the counter (two mechanisms that could disagree on what a statement is).

**D2. Labels come from the SQL text, by a pure function in test support** (e.g. `StatementLabel.of(sql)`):
whitespace collapsed, lower-cased; `select set_config(...)` -> `set_config`; `select ... from <t>` -> `select <t>`;
`insert into <t>` -> `insert <t>`; `update <t>` -> `update <t>`; `delete from <t>` -> `delete <t>`; `with ...` ->
`with <first table read>` (or the first CTE's FROM table); anything else -> its first keyword plus a bounded prefix,
so an unknown statement is still visible in a failure message. The executor confirms the real statement shapes by
printing the observed labels and raw SQL prefixes once (evidence), then pins the expected lists from that. A label may
repeat; expected lists are multisets. Where two different statements would collapse to the same label and the
distinction matters, the label function may take the next distinguishing table/function name, chosen from the real SQL.

**D3. Expected lists, caps derived.** In the spec: `AuthenticatedStatements` and `PublicStatements`, each a
`Vector[String]` of labels with a one-line comment per entry saying which read it is (findById, findConfigById,
history listRecent, the HEL-1863 creator-standing statement, ...). `AuthenticatedBound = AuthenticatedStatements.size`,
`PublicBound = PublicStatements.size`; no bare number remains. Longest path (the 3/150-point tests): observed label
multiset must EQUAL the expected multiset. Baseline-found path: observed must be a sub-multiset of
`AuthenticatedStatements` (it legitimately skips reads). A shared assertion helper computes `unexpected = observed --
expected` and `missing = expected -- observed` (multiset diff) and fails with a message naming every unexpected label
(with its raw SQL prefix) and every missing one. Test names lose their hard-coded `<= 7` / `<= 10`.

**D4. Few-vs-many assertion unchanged.** `s shouldBe l` (per-pool counts, 3 vs 150 points) stays verbatim in both
route tests, as do the `> 0` pool checks; the label check is added beside it, not instead of it.

**D5. Proof.** (a) A unit spec for the label function and the diff helper (real SQL strings, including an extra label
-> failure message names it), red before the helper exists. (b) A temporary route mutation (an extra unnamed read on
the public history path, not committed) runs the real spec red, with the failure message naming the statement;
that run is saved as evidence and the mutation reverted. (c) A mutation removing one expected entry fails as `missing`.

**D6. Inventory.** Grep the backend tests for other hand-set statement/query caps (`CountingDataSource` users,
`should be <= N` on statement or read counts, e.g. `PipelineContextAnalyzeQueryCountSpec` `<= 16`,
`ProvenanceServiceSpec` `readsA <= 7` / `userA <= 8` - verify what each counts). Write the list with file:line and
what is counted to `.concertino/runs/HEL-2003/evidence/` for follow-up triage. None converted here.

## Risks / Trade-offs

- [Slick may run a statement via `prepareStatement` + `executeQuery`/`executeBatch`/`execute` variants] -> label on
  every `execute*` from the SQL kept at prepare time; a statement with no known SQL labels as `<unknown>` and fails
  loudly rather than silently passing.
- [Labels coupled to SQL text: a harmless query rewrite changes a label] -> intended: the spec then names what moved;
  labels use statement kind + table, not full text, so formatting changes do not matter.
- [Concurrent pool use by the warm-up request] -> `measure` already resets after a warm-up; the log is cleared at the
  same point and uses a concurrent collection.

## Planner Notes

- Self-approved: test-only, `skip_specs: true`; no production code changes.
- Files expected: `CountingDataSource.scala`, a new small label/diff helper in `com.helio.testsupport`, its unit spec,
  `OutputHistoryQueryCountSpec.scala`. All stay well under 400 lines.
