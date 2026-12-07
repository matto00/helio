## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 378def496153542a25ef8f91f6746a770fc0b550 (change dir untracked: ticket.md, proposal.md, design.md, tasks.md).

### What I verified (with evidence)

- **Current-state claims in design.md Context are accurate.**
  - `backend/src/test/scala/com/helio/testsupport/CountingDataSource.scala`: JDK proxy over DataSource -> Connection -> (Prepared)Statement, increments on any method whose name starts with `execute`, sees no SQL text. Confirmed.
  - `OutputHistoryQueryCountSpec.scala:51-53`: `AuthenticatedBound = 7`, `PublicBound = 10` (HEL-1863 comment on :52). `s shouldBe l` at :116 and :141; `> 0` pool checks at :118-119; baseline-found test (:122-128) checks only the bound. Confirmed.
  - CountingDataSource users: exactly the three specs named (grep). `DashboardListStatementCountSpec` asserts only small == large (:80-81); `PipelineContextAnalyzeQueryCountSpec:82` asserts `<= 16`. Both use `wrap(ds, counter)`; D1 keeps that signature/behaviour, so HEL-2002's guarantees are untouched.
- **Will SQL-text labelling see every statement Slick runs here?**
  - RLS context: `DbContext.scala:39` issues `sql"SELECT set_config('app.current_user_id', ...)"` -> Slick `prepareStatement(sql)` + `execute*` -> counted today and labellable from prepare-time SQL. D2 special-cases `set_config`. Good.
  - The privileged pool's `SET LOCAL ROLE` is `connectionInitSql` on the raw connection (Hikari), not through the proxy, so it is neither counted now nor labelled later — consistent.
  - HEL-1863's standing statement (`OutputStandingOps.scala:43`, `SELECT o.id FROM outputs o ...`) is a plain prepared select -> `select outputs`; may collide with findById's label, which D2's multiset + optional disambiguation covers.
  - `executeBatch` after `prepareStatement`: SQL kept from prepare (D1). `createStatement` + `execute(sql)`: SQL from the argument. `Statement.addBatch(sql)` + `executeBatch` (no SQL at execute): labels `<unknown>` and fails loudly (Risks). Acceptable.
- **AC1** (cap derived from named statements): D3 — `*Bound = *Statements.size`, one comment per entry, labels from real SQL (D2), lists pinned from printed observed SQL (task 2.1). Not a list merely as long as the old number. Met by design.
- **AC2** (few-vs-many unchanged): D4 keeps `s shouldBe l` and `> 0` checks verbatim. Met.
- **AC3** (unnamed-statement mutation goes red naming it): D3 multiset diff names every unexpected label with its raw SQL prefix; D5(b)/task 2.3 proves it with a real route mutation. An extra statement whose label already appears in the list still surfaces as an excess of that label in `observed -- expected`. Met.
- **Equality vs sub-multiset:** equality on the longest path (3/150 points, 7d compare -> listRecent + nearestAtOrBefore + earliest) is correct — it is the full path and catches both additions and silent removals. Sub-multiset on the baseline-found path is correct (it legitimately skips reads) and is strictly stronger than today's `<=`. Sound.
- **Scope:** test-only; files touched (testsupport + one spec + new helper/unit spec) do not overlap the SQL driver/pool (HEL-2000) or assistant (HEL-2011) areas. Inventory (D6/2.5) matches the driver note "list, convert none". `.concertino/` is gitignored (`.gitignore:103`), so the evidence path is non-tracked, as intended.
- No TODO/TBD/deferred decisions blocking implementation; tasks map 1:1 onto D1-D6.

### Verdict: CONFIRM

### Non-blocking notes

1. **Stability of exact equality.** Today's check is `<=`; equality makes any non-deterministic statement (a cache hit/miss, a conditional read) a flake. Task 2.1 should capture the observed label multiset from at least two separate runs (and both the 3- and 150-point requests) before pinning the lists.
2. **Pool attribution.** Labels as designed drop which pool ran the statement; a read moving from the privileged to the app pool would pass the label check (the per-pool `s shouldBe l` and `> 0` checks still bound it loosely). Cheap hardening: keep one log per pool (the spec already has one counter per pool) or prefix labels `app:`/`priv:`.
3. **Label function details.** Slick-generated SQL uses quoted identifiers and aliases (`select x2."id" from "outputs" x2`); the label function must strip double quotes and schema qualifiers. A scalar subquery in the select list makes "first FROM" pick the inner table — harmless as long as labels are stable, but the unit spec (1.1) should include a real Slick-generated string, not only hand-written SQL.
4. **`prepareCall`** (CallableStatement) is not proxied today, so it is neither counted nor labelled. Not used on these routes; mention it in the CountingDataSource doc comment or the inventory so the gap is known.
5. Task 1.1 says "commit the red output as .txt" — save it under `.concertino/runs/HEL-2003/evidence/` (gitignored) rather than committing a `.txt` into the source tree, unless the orchestrator intends otherwise.
