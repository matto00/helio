# HEL-2122: SQL connector: run the read-only query guard before taking a rows-pool claim

## Description

Found while delivering HEL-2102 (pre-existing). The SQL connector's `execute` takes a rows-pool claim (`SqlRowsClaim`) before it runs the read-only query guard. When the rows pool is full, a query the guard would refuse (for example a write) waits for the claim and then gets the "server busy, try again" message, instead of the guard's real reason. The user is told to retry something that can never succeed.

## Acceptance criteria

- The query guard runs before any rows-pool claim, so a refused query gets the guard's message whatever the pool state.
- A test fills the pool, sends a guard-refused query, and asserts the guard message and no claim taken (red on current code).
- Accepted queries keep today's claim behaviour; the existing pool and busy-refusal specs stay green.

## Driver notes (claims to verify)

- Verify the order on every SQL read path (engine run, sample, refresh, preview, infer, analyze-proposal, create/config-edit fetch), not just `execute`.
- Red first, committed before the fix, using the injectable small full pool + short budget seam (`SqlRowsClaim`, `SourceService.sqlRowsClaim`).
- The HEL-1964 status mapping is unchanged for a guard refusal (whatever it returns today with an empty pool) and for busy refusals (503 + Retry-After).
