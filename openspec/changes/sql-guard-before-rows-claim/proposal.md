## Why

`SqlConnectorDriver.runGuarded` takes the rows-pool claim (`unit.claimAndOpen`) first and runs the stored-query
guard (`ReadOnlySqlGuard.check`) only once the claim is granted. Under a full rows pool a query the guard refuses
waits out the whole claim budget (10 s request-bound, 30 s background) and then fails with the busy message
("try again shortly", 503 + Retry-After on HEL-1964 routes). That query can never succeed, so the busy answer is
wrong and the wait is wasted pool-queue time.

## What Changes

- One shared helper on `SqlConnectorDriver` runs `ReadOnlySqlGuard.check(config.query, config.dialect)` (a thrown
  exception captured, not propagated) and is called in TWO places, each before any rows-pool claim:
  1. `runGuarded`, before it creates or claims a direct-read unit. A refusal returns
     `Left(SqlQueryRefusedException(msg))` (a throw: `Left(e)`, exactly as today) with no claim, no unit, no
     connection. This covers every read that claims inside `runGuarded` or on an unclaimed hold: refresh, preview,
     SQL infer, create/config-edit fetch, analyze-proposal, the sample route, and join/union/lookup secondaries.
  2. `InProcessExecutionBackend.execute`'s `loadRoots`, on every `SqlSource` root, before any root's pre-read and
     before the run's ONE group claim (`hold.claim(engine.groupClaim(...))`). Real runs, dry runs, step/Output
     previews and Output backfill all take that group claim before any root reaches `runGuarded`, so move 1 alone
     does not reach them. A refused root fails the run with exactly the failure it produces today on an empty pool
     (`IllegalArgumentException(<failure message>)`, from `EngineSourceLoadOps`).
- The in-session re-check (`SqlDriverSendCheck`, which needs a live connection to read the session's mode) stays where
  it is, after the claim and connect: it cannot run earlier.
- Accepted queries: claim, connect, read exactly as today.
- A red-first spec fills an injected pool, sends a guard-refused query, and asserts the guard's message, a prompt
  return, and no claim taken.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `read-only-sql-guard`: adds that the stored-query guard decides before any rows-pool claim is taken.

## Impact

- `backend/src/main/scala/com/helio/domain/connectors/SqlConnectorDriver.scala` (`runGuarded` and the new helper).
- `backend/src/main/scala/com/helio/domain/engine/InProcessExecutionBackend.scala` (`loadRoots` pre-check).
- New backend spec(s) under `backend/src/test/scala/...` for the ordering; no API, schema, migration or frontend change.
- HTTP status of a guard refusal and of a busy refusal on every route: unchanged (pinned by test).
