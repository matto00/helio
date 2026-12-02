## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `09196b18dbc2d6ee026ef94463d8a3418216dd16`. The base was resolved live with `resolve-review-base.sh` as `7b07fac3d812fb6f1533dd561ad3eabe2a47d2f3`, and the diff is `git diff 7b07fac3d...HEAD`. That covers 4 commits and 38 files.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/sql-connection-pooling-role-guide/HEL-534`.
- **Code, read in full:** `SqlConnectionPool.scala`, `SqlPoolRegistry.scala`, `SqlPooledAccess.scala`, the `SqlConnectorDriver.scala` diff (302 to 346 lines), and the caller rewires in `SourceService` (previewSql, refreshSql), `InProcessPipelineEngine` (fetchPooled), `DataSourceService.delete` (evict) and `Main.scala` (CoordinatedShutdown closeAll).
- **HEL-547 guarantees, pooled path.** The order is: `ReadOnlySqlGuard.check` runs before any borrow (`runGuarded`). Next, shape and egress are re-checked on every borrow. A reused connection is then reset (conditional rollback, `setReadOnly(false)`, `setAutoCommit(true)`, `DISCARD ALL`). After that the unchanged `queryRows` runs: `SqlDriverSendCheck` on the session mode read after the reset, `SqlReadOnlyTxn.begin`, then the query. On return the connection gets `SqlReadOnlyTxn.end` and the same reset before `pool.giveBack`. If a reset fails, the connection is closed and never queried. SQLSTATE `08*` and `57014` close the connection. The unpooled path keeps its order, its messages and its `end` + `close`. `ResultSet` and `PreparedStatement` are now closed in `finally`. Nothing is weakened.
- **Concurrency, adversarial walk-through:**
  - Lock order is always registry, then pool (`poolFor` → `touch` and `minBy(lastBorrow)`). No pool method takes the registry lock, so the two locks cannot deadlock.
  - Sweep vs borrow: the sweep can remove a pool that a borrower has just touched. The borrower then holds a closed pool. `takeIdle` gets nothing because `close` drained the deque, so the borrower connects fresh. On return, `giveBack` sees `closed` under the lock and the connection is closed. The cost is one wasted connect; nothing leaks or crosses sources.
  - Fingerprint swap: a connection is opened with the borrower's own `config` and returned to the pool built for `fingerprint(config)`, so a connection can never land in a pool with a different fingerprint. An old-fingerprint connection returned after a swap finds its pool closed and is closed.
  - Evict, closeAll and LRU eviction while a read is in flight: same as the sweep case, the connection is closed on return.
  - Exception paths: if the opener throws, nothing has been borrowed. If the reset throws, `Try` catches it and the connection is closed. If the body throws, `finally giveBack` runs, and `giveBack` wraps everything in `Try` and closes the connection on any failure.
  - I found no leak path.
- **Egress (D6):** a new physical connect is still the unchanged `connect` chokepoint, called on the borrowing thread (`registry.opener` defaults to it). Every borrow also re-checks `checkConfigEgress(failOnUnresolvable = true)`, and a refusal discards the pool. The DNS-rebinding argument in design D6 is sound.
- **Bounds:** `SqlPoolBounds` is 2 idle connections per pool, a 5 min idle timeout, a 30 min maximum lifetime, a 10 min pool idle timeout and 64 pools. That gives a ceiling of 128 retained connections. There is one daemon sweep thread, and it is shut down in CoordinatedShutdown.
- **Gates, run by me:**
  - `sbt -J-Xmx3g "testOnly com.helio.domain.connectors.SqlConnectionPool* com.helio.services.sources.SqlSourcePoolingServiceSpec ... SqlReadOnlyTxnSpec"`: exit 0, `Tests: succeeded 44, failed 0`. Transcript: `/home/matt/Development/helio/.concertino/runs/HEL-534/evidence/.concertino/scratch/HEL-534/skeptic-final-sbt.txt`.
  - `sbt -J-Xmx3g "testOnly *SqlConnector* *SqlEgress* *ReadOnlySqlGuard* *SourceServiceSpec* *SourceSampleServiceSpec*"` (covers the unpooled refactor and the callers): exit 0, `Tests: succeeded 659, failed 0` across 13 suites. Transcript: `/home/matt/Development/helio/.concertino/runs/HEL-534/evidence/.concertino/scratch/HEL-534/skeptic-final-sbt2.txt`.
  - After `npm ci`, jest `SqlTab.test.tsx` passed (11 of 11), and eslint `--max-warnings=0` on `SqlTab.tsx` and its test exited 0.
- **Red-first and mutations:**
  - The committed red (`evidence/red-run.txt`) only fails because the API is missing (30 of 30 fail with NotImplementedError), so it proves nothing about behaviour on its own.
  - The behavioural red comes from `evidence/mutations.txt` (16 mutants, each with named red tests) and the evaluator's independent mutants. I read the specs and judge them discriminating. The reset spec asserts the exact call sequence. The advisory-lock tests catch a missing `DISCARD ALL`. The 25P01 fake catches an unconditional rollback.
  - **There is one exception, and it is Change Request 1.**
- **Live proof:** `evidence/live-pool-verification.txt` runs real pgjdbc against PG 18.6 over a unix socket. It shows the same pid with 1 connect, `search_path` reverted, 0 advisory locks while idle, 25006 on a reused connection, 12 reads with no prepared-statement error, and a mid-transaction return rolled back. The `setseed` and `dblink` residuals are recorded.
- **Role guide:** `docs/sql-source-roles.md` covers every privilege the ticket lists for PostgreSQL and MariaDB/MySQL, plus all four HEL-547 PR #1333 residual risks, with HEL-1943 cited. It is linked from `README.md` and `docs/README.md`. I spot-checked its claims against `evidence/live-role-guide-verification.txt` (lo_export and COPY TO file/PROGRAM refused, and the MariaDB secure_file_priv and 1227/1290/1370 runs); they match.
- **UI.** The servers came up through `start-servers.sh`, `assert-phase.sh servers` printed PASS, and `stop-servers.sh` printed `STOPPED ports=5966,8873`. The shared MCP page was on port 6029, so I used my own headless browser on port 5966. Measurements:
  - The hint uses `.add-source-modal__hint` (`--text-sm`, `--app-text-muted`, `--space-2`), the class an existing sibling already uses.
  - In light mode the color is `rgb(100,94,86)`; in dark it is `rgb(170,164,156)`. Both are legible; parity is fine.
  - Console: one 401 during the register flow only.
  - Screenshots: `/home/matt/Development/helio/.concertino/runs/HEL-534/evidence/.concertino/scratch/HEL-534/skeptic-final-sqltab-light.png` and `/home/matt/Development/helio/.concertino/runs/HEL-534/evidence/.concertino/scratch/HEL-534/skeptic-final-sqltab-dark.png`.

### Verdict: REFUTE

### Change Requests

1. **The "reuse across refreshes" AC is not proven by any test. The test that claims it does not discriminate.**
   - The ticket says: "A pooled source reuses connections across refreshes — proven by test/observation, not by reading config."
   - `SqlSourcePoolingServiceSpec` "reuse one physical connection across two previews and two refreshes" checks three things: preview pid p1 == p2, each `refresh(...)` returns `isRight`, and afterwards `idleCount == 1` and the next preview pid == p1.
   - Consider the mutant `refreshSql` → `SqlConnectorDriver.inferSchema(source.config, ...)` (unpooled). Each refresh would open and close its own connection and never touch the registry. The idle deque would still hold the single preview connection (`idleCount` 1), and the next preview would reuse it (same pid). **Every assertion still passes.**
   - No other test or live transcript observes the refresh path. `live-pool-verification.txt` drives `executePooled` directly. The evaluator's W1 mutant reverted preview AND refresh together, so its 2 reds come from the preview assertions.
   - The fix:
     - Make the refresh half of that test observe the physical connection count across the two refreshes. For example, read `pg_stat_database.sessions` for `postgres`, or `count(*)`/`max(backend_start)` from `pg_stat_activity` for the pooled backend, before and after the refreshes, and assert no new backend was started. Or assert that the pooled backend's `query_start` advanced while its `backend_start` and pid stayed the same.
     - Record the red: the refresh-only mutant above (`SourceService.scala:433` back to `inferSchema`) must turn the test red. Append that to `evidence/mutations.txt`.

### Non-blocking notes

- `docs/sql-source-roles.md:12` and `:71` cite `openspec/changes/sql-source-connection-pooling/...`. That path moves under `openspec/changes/archive/<date>-.../` at archive time, so both references will dangle once merged. Other docs follow the same pattern, but pointing at the archive path or `openspec/specs/sql-connection-pooling/spec.md` would be better.
- SqlTab hint (light screenshot, around y=690-735):
  - It sits 8px below the Password input and 0px above the "Query" label, so by proximity it reads as belonging to Query rather than to the credentials it describes. The 0px gaps between field groups across the whole SQL tab are pre-existing; this PR did not cause them.
  - The bare path `docs/sql-source-roles.md` wraps mid-token ("docs/sql-" / "source-roles.md"). Rendering it in `<code>` with `white-space: nowrap`, or rewording, would read better.
  - `id="sql-role-hint"` is unreferenced; `aria-describedby` on the username/password fields would expose it to screen readers.
- `SqlPooledAccess.scala`: `poolFor` runs before the egress re-check, so a borrow that is then refused can still LRU-evict another source's pool. Re-checking egress first would match design D4 step 2's order.
- If the database stops responding without closing the socket, the reset's `DISCARD ALL` has no statement timeout and no socket timeout. That matches the unpooled path's pre-existing exposure (no socket timeout on any statement there either), but pooling adds two extra round-trips per read.
