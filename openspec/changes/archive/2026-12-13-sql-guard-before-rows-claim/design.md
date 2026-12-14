## Context

`SqlConnectorDriver.runGuarded` (`backend/src/main/scala/com/helio/domain/connectors/SqlConnectorDriver.scala`) is
the one query path of every driver-level SQL read: `execute`/`executeRaw`, `executePooled`/`executePooledRaw`
(non-postgres delegates to `executeRaw`), both `inferSchema` overloads, `inferSchemaPooled`, `fetch`, `fetchPooled`.
Today it:

1. creates its own unit from `SqlRowsClaim` (direct read) or uses the caller's `RowsHold`;
2. `unit.claimAndOpen(claim)` — the only waiting acquisition (HEL-1987 C1); `None` → `SqlRowsBusyException`;
3. inside the granted Future: `ReadOnlySqlGuard.check(config.query, config.dialect)` → `SqlQueryRefusedException`;
4. connect, `SqlDriverSendCheck` (session-mode re-check, needs the connection), read-only txn, read.

There is a SECOND claim site above the driver (skeptic design round 1, CR1): `InProcessExecutionBackend.execute`
(`backend/src/main/scala/com/helio/domain/engine/InProcessExecutionBackend.scala`, `loadRoots`) creates the run's
group hold (`engine.newRunHold(..., group = true)`), pre-reads file/dataset roots, then takes ONE group claim for
every root (`hold.claim(engine.groupClaim(claims))`; `false` → `SourceReadLimitException(SourceRowsBusyMessage,
busy = true)`) BEFORE any root loads. Its callers: `PipelineRunExecutor` (real and dry runs), `PipelineRunPreview`
(step and Output preview), `PipelineRunBackfill`. A SQL root then reaches `fetchPooled` → `runGuarded` with an
already-claimed group hold, whose `claimAndOpen` never touches the pool. So for run roots the busy refusal happens
before the driver is reached; a fix inside `runGuarded` alone does not change them.

A SQL root's load today (`EngineSourceLoadOps`, `case s: SqlSource`): `withRowCap(s)` then `fetchPooled(..., rowsHold
= hold)`; `Left(err)` → `Future.failed(new IllegalArgumentException(err))`. Unclaimed holds reach `runGuarded` and
claim there: the sample route (`loadRowsWithStats` with `rowsHold == null`) and join/union/lookup secondaries
(`secondaryLoader`).

Service entry points that build a config from a request (infer/test, create/config-edit validation, proposal
structure ops, analyze-proposal) already run the guard before any read. The order matters for stored queries
re-checked at read time (HEL-547 D6: a source saved before a guard tightening) and direct driver callers.

## Goals / Non-Goals

**Goals:**
- A query `ReadOnlySqlGuard.check` refuses is refused with today's refusal (the guard's message), without taking or
  waiting for any rows-pool claim, on every SQL read path: direct reads, sample, secondaries, AND run roots (real
  run, dry run, step/Output preview, Output backfill).
- Accepted queries: claim order, claim size, busy behaviour and every message unchanged.
- HTTP status per route, and a run's `errorLog`, for a guard refusal and for a busy refusal unchanged (pinned by
  empty-pool parity tests, not by assumption).

**Non-Goals:**
- Moving `SqlDriverSendCheck` (needs a live connection and the session's mode; it stays after claim + connect).
- Changing how any route maps a guard refusal.
- The HEL-2000 stated residuals (N x 10 s per request), the connection probe, REST paths.

## Decisions

**D1. One shared helper, two call sites.** Add to `SqlConnectorDriver` one helper, e.g.
`private[helio] def queryRefusal(config: SqlSourceConfig): Option[Throwable]`, that runs
`Try(ReadOnlySqlGuard.check(config.query, config.dialect))` and returns:
- `Some(SqlQueryRefusedException(msg))` on `Success(Left(msg))`;
- `Some(e)` on `Failure(e)` (the guard throws NPE on a `null` query via `wireText` → `getBytes`; `Try` catches
  NonFatal only, as today's `Try` does);
- `None` on `Success(Right(_))`.
The exact name/visibility is the executor's call; there must be exactly one place that calls
`ReadOnlySqlGuard.check` for the stored-query read path, so the driver and the backend cannot diverge.

- **Site 1, `runGuarded`:** first statement, before `claimSource.newUnit()`. `Some(e)` →
  `Future.successful(Left(e))`; `None` → today's body, with the in-Future `ReadOnlySqlGuard.check` line removed
  (identical input, identical pure function; it can never refuse what the early check accepted, and keeping it would
  hide mutation M1). No unit is created on refusal, so nothing to close or settle. The guard now runs on the caller's
  thread instead of the `ec` thread inside `blocking`: it is a pure CPU lexer, and the service entry points already run
  it synchronously, so this is acceptable.
- **Site 2, `InProcessExecutionBackend.loadRoots`:** before the `preRead` sequence (so before any pre-read and before
  the group claim), for each `(rootId, ds)` in `roots` with `ds: SqlSource`, call the helper in root order; on the first
  `Some(e)`, return `Future.failed(new IllegalArgumentException(<failure message of e>))` — the failure message being
  exactly what `fetchPooled` would put in its `Left` today (`SqlFailureMessage(e)`: the guard's message verbatim for a
  refusal, "SQL execution failed" for a throw). Expose that through the helper or a sibling
  (`queryRefusalMessage(config): Option[String]`) rather than making `SqlFailureMessage` public. The existing
  `.transform { r => if (r.isFailure) hold.close(); r }` closes the (unclaimed) hold, as on any root failure.

Ordering consequence, stated: a SQL root with BOTH a refused query and another pre-load fault (e.g. a stored
out-of-range `rowCap` caught by `withRowCap`, or a different root that fails earlier) now reports the guard refusal
first. Today the order among such faults depends on root-load order; no test pins it, and the guard refusal is the
more fundamental fault. Accepted. Also: in a multi-root run with a refused SQL root, today's empty-pool path still
pre-reads file/dataset roots and starts other remote roots (real HTTP reads, HEL-1901 paging observations); after site
2 none of that happens. That matches what today's full-pool path already does (the claim fails before any root
starts) and is not a regression.

**D2. Failure shape identical to today's empty-pool refusal.**
- Driver: today, empty pool, a refused query returns `Left(SqlQueryRefusedException(msg))` from `runGuarded`; after D1
  the same value, earlier. `SqlFailureMessage`, `fetchPooled`'s generic `Left(e)` branch, and every route mapping
  untouched.
- Run: today, empty pool, the root fails with `IllegalArgumentException(msg)` from `EngineSourceLoadOps`; after D1
  site 2 the same exception type and message, earlier. How each run caller maps that (run `errorLog`, dry-run status,
  preview status) is untouched.
Parity tests (D3) compare full-pool against empty-pool results for the same query rather than assuming a status.

**D3. Proof (red first, committed before the fix).**

Driver spec (new file in `backend/src/test/scala/com/helio/domain/connectors/`), each case its own small
`WeightedReadPool` filled by a filler claim (`inUse`/`waiting` are observable), a `SqlRowsClaim(pool, () => <budget
of several seconds>)`:
- (a) `execute(<config with "DELETE FROM t">, claim = full)` → `Left(<the guard's exact message>)`, not
  `SourceRowsBusyMessage`; the returned Future is already completed when `execute` returns (or completes well under
  half the budget); `pool.waiting == 0` and `pool.inUse == <filler>` right after the call.
- (b) the same through `executePooled` with a postgresql `SqlSource` (the pooled branch of `runGuarded`).
- (c) SAMPLE/SECONDARY path (relabelled): `fetchPooled(..., rowsHold = <an UNCLAIMED RowsHold on the full pool>)` →
  `Left(<guard message>)` (not a failed Future with `busy = true`), promptly, hold's `heldBytes == 0`.
- (d) control, green before and after: an ACCEPTED query (`SELECT 1`) on a full pool still ends with
  `SourceRowsBusyMessage` after the budget.
- (e) parity: the refused query on an EMPTY pool returns the same `Left` as (a).
- (f) throw: a config with `query = null` (if `SqlSourceConfig` can carry one in a test; else record that it cannot)
  → `Left("SQL execution failed")` through `execute` with a full pool, promptly, no claim. Red on current code (busy).

Run-path spec (new file in `backend/src/test/scala/com/helio/domain/engine/`, modelled on `SourceRowsRunSpec` /
`SourceRowsGroupAllotmentSpec`; engine built with `rowsPoolOverride = <full pool>`; the stored SQL root carries a
refused query; the executor names the entry point actually used — `InProcessExecutionBackend.execute` directly or
through `PipelineRunExecutor`/`PipelineRunPreview`):
- (g) full pool → the run fails promptly with the guard's message (class exactly `IllegalArgumentException`, asserted
  explicitly since `PipelineRunTerminalWrites` branches on the class; never a
  `SourceReadLimitException` with `busy = true`), no group claim taken (`pool.waiting == 0`, `inUse` = filler).
  Red on current code.
- (h) parity: the same run on an EMPTY pool fails with the same exception type and message (and, if the chosen entry
  point records one, the same run `errorLog`).
- (i) control: an accepted SQL root on a full pool still fails busy after the budget, as today.

Route/service case (in `SqlDirectClaimRoutesSpec`, 110 lines, via `SqlDirectClaimFixture.seedSql(user, "DELETE
FROM t")`): refresh and preview on a full injected pool vs an empty pool give equal `ServiceError` values, never the
busy 503. Red on current code. Record the observed status in tasks.md.

Red evidence: (a), (b), (c), (f), (g) and the route case fail on current code; (d), (e), (h), (i) pass. Committed as
`red-run.txt` in the change dir before any implementation change.

Mutations after the fix, recorded in `mutations.md`:
- M1: move site 1 back after the claim → (a), (b), (c), (f) red.
- M2: delete the site-1 early check entirely (and the in-Future check stays removed) → (a)-(c) red (no guard message).
- M3: drop the `Try` in the helper → (f) red (failed Future / thrown, not `Left("SQL execution failed")`).
- M4: delete the site-2 pre-check while keeping site 1 → (g) red.

**D4. Files and length.** `SqlConnectorDriver.scala` is 389 lines: the helper plus the early return must keep it at or
under ~400 (move a doc comment or put the helper in a small new `SqlQueryGuardGate.scala` in the same package if it
would pass). `InProcessExecutionBackend.scala` is 93 lines. New spec files stay under ~400 each.

## Risks / Trade-offs

- [A stored query the guard now refuses used to fail busy under load and now fails with the guard message] → intended;
  the status is the existing guard-refusal status on that route/run (D2).
- [Timing assertions] → prefer the structural observables (Future already completed, `waiting == 0`, `inUse`
  unchanged) over elapsed time; if elapsed is used, a budget of several seconds and `< budget/2`.
- [Pool state leaks between cases] → each case builds its own pool and releases its filler in `finally`.
