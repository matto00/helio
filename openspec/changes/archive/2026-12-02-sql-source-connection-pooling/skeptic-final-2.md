## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `7ebf701f9b7851bd18801674d6e43c4b78ffe924`. The base was resolved live with `resolve-review-base.sh` as `7b07fac3d812fb6f1533dd561ad3eabe2a47d2f3`; the diff is `git diff 7b07fac3d...HEAD` (5 commits, 38 files). This round focuses on the cycle-2 commit 7ebf701f9 and on whether round 1's Change Request 1 is genuinely resolved. The round-1 trace of every other AC (skeptic-final-1.md) was re-checked against the current code where the cycle-2 commit touches it.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/sql-connection-pooling-role-guide/HEL-534`.
- **Cycle-2 diff, read in full (`git show 7ebf701f9`):** `SqlPooledAccess.withConnection` now runs the shape check and the egress re-check before `registry.poolFor`, and each refusal calls `registry.discard(id, owner)`. `SqlPoolRegistry.discard` now removes and closes the source's own pool if one exists, and creates or evicts nothing else. The service spec gained a `pg_stat_activity` observation of the refresh path. `docs/sql-source-roles.md` repoints its two links. `SqlTab.tsx` adds `aria-describedby="sql-role-hint"` on Username and Password.

#### CR1 (refresh reuse not proven): RESOLVED, red reproduced by me

- The test `SqlSourcePoolingServiceSpec` "reuse one physical connection across two previews and two refreshes" (lines 109-126) now reads `(pid, backend_start, query_start)` of the idle pooled backend before and after the two refreshes. It asserts that the pid and `backend_start` are unchanged and that `query_start` advanced (lines 114-121). An unpooled refresh would not touch that backend, so `query_start` could not advance.
- **The red, run by me.** I made a throwaway detached worktree at 7ebf701f9 (since removed), changed only `SourceService.refreshSql` back to the unpooled `SqlConnectorDriver.inferSchema(source.config, ConnectorResolveContext.Internal, ...)`, and ran `testOnly com.helio.services.sources.SqlSourcePoolingServiceSpec`. Result: `should reuse one physical connection across two previews and two refreshes *** FAILED ***` with `"2026-12-02 13:07:03.006543-08" was equal to "2026-12-02 13:07:03.006543-08" (SqlSourcePoolingServiceSpec.scala:121)`, which is the `query_start` assertion. This confirms the refresh path is the one being observed.
  - The second red that `mutations.txt` lists for m1 ("open a fresh connection and create no pool…", line 147, `1 was not equal to 0`) is a cascade: test 1 aborted before its `registry.evict`, so its idle backend was still there. It is not independent evidence. See the non-blocking notes.
  - Transcript: `/home/matt/Development/helio/.concertino/scratch/HEL-534/skeptic-final2-mut-m1.txt`.
- **The determinism of the observation is sound.** PostgreSQL reports `STATE_IDLE` before it sends ReadyForQuery, so once the borrower's `DISCARD ALL` on return has completed, the backend already reads as idle with `query = 'DISCARD ALL'`. `query_start` has microsecond resolution, and the two refreshes are separate statements.

#### Round-1 note b (re-check before pool lookup): implemented, red reproduced by me

- m2 (moving `poolFor` back above the egress check), applied by me in the same throwaway worktree: `SqlConnectionPoolBoundsSpec` gave `Tests: succeeded 11, failed 1`. The failing test was "should not evict another source's pool when a borrow is refused", with `true was not equal to false (SqlConnectionPoolBoundsSpec.scala:44)`. That means the other source's connection was closed by the LRU eviction.
- Transcript: `/home/matt/Development/helio/.concertino/scratch/HEL-534/skeptic-final2-mut-m2.txt`.

#### Did cycle 2 break anything?

- **`registry.discard` semantics.** It is keyed by `(source id, owner)`, only removes and closes, and is called only on a refusal of the source's own config. A concurrent in-flight borrower on that pool gets its connection closed on return, because `giveBack` checks `closed`. That is the same path round 1 walked for evict and closeAll. No other source's pool is touched, and the m2 test proves this.
- **A shape refusal now closes the pool.** This brings the code in line with the spec delta, which was previously not met for shape refusals. `specs/sql-connection-pooling/spec.md:61` says "when either refuses … the source's pool SHALL be closed", and design D4 step 2 says the same. A saved source whose config no longer passes the shape check can never be read, so closing its pool loses nothing.
- **The doc link to `openspec/specs/sql-connection-pooling/spec.md`.** That file does not exist at HEAD (`openspec/specs` has only `read-only-sql-guard` and `sql-database-connector`). The change's `specs/sql-connection-pooling/spec.md` is a `## ADDED Requirements` delta, so the archive step (which runs before the PR in the delivery workflow) creates it. The link is valid once merged, and is better than the old change-dir path that would dangle after archive. Removing the transcript path from line 71 is fine, because the claims it supported are stated inline.
- **`aria-describedby`:** the jest test asserts it on both fields through `getByLabelText`, so `TextField` forwards the prop. It is not visual.

#### Gates, run by me at HEAD 7ebf701f9

- `sbt -J-Xmx3g "testOnly com.helio.domain.connectors.SqlConnectionPool* com.helio.domain.connectors.SqlPool* com.helio.services.sources.SqlSourcePoolingServiceSpec *SqlConnector* *SqlEgress* *ReadOnlySqlGuard* *SqlReadOnlyTxn* *SourceServiceSpec* *SourceSampleServiceSpec* *DataSourceServiceSpec*"` (nice 19, lane DB): `Suites: completed 18, aborted 0`, `Tests: succeeded 704, failed 0`, `[hel1468-guard] ScalaTest summary: failed=0 aborted=0`. This includes the two cycle-2 tests by name. Transcript: `/home/matt/Development/helio/.concertino/scratch/HEL-534/skeptic-final2-sbt.txt`.
- **Why I did not re-run the full suite in shards.** Cycle 2's production diff is two private-to-`connectors` files, `SqlPooledAccess` and `SqlPoolRegistry` (12 changed lines). Their only callers are `executePooled`, `inferSchemaPooled` and `fetchPooled`, reached from `SourceService` and `InProcessPipelineEngine`, and the 18 suites above cover those plus every SQL connector suite. The evaluator's full 8-shard run (11,495 tests, 0 failed) was at 09196b18d, which differs from HEAD only by this commit.
- After `cd frontend && npm ci` (exit 0): jest `SqlTab.test.tsx` gave 11 passed of 11. eslint `--max-warnings=0` on SqlTab.tsx and its test exited 0. prettier `--check` passed on SqlTab.tsx, its test and docs/sql-source-roles.md.
- `npm run check:scala-quality`: clean (soft warnings only). For files this PR touches, only `SqlConnectorDriver.scala` at 347 lines (under ~400) and the pre-existing `DataSourceService.scala` at 1532 (+1 import; task 1.2 says the PR body must state it) and `SourceService.scala` at 548 (a line-for-line swap, no growth) appear.

#### ACs (re-traced at HEAD)

- **AC1, pooling.**
  - Refresh reuse is now proven by observation (above).
  - Preview reuse and engine/sample reuse are proven by the service spec, which passed in my run.
  - Keying by `(id, owner)` + SHA-256 fingerprint: `SqlPoolRegistry.scala:145-167`.
  - Reset on every borrow and on return, with conditional rollback: `SqlPooledAccess.scala:45, 53-77`.
  - Egress on every new physical connect goes through `registry.opener`, which defaults to `SqlConnectorDriver.connect`. A re-check now runs before any pool lookup.
  - Bounds and LRU cap: `SqlPoolBounds`, `poolFor`. Evict on delete: `DataSourceService.scala:658`. `closeAll` on shutdown: `Main.scala`.
  - DNS rebinding: design D6.
  - Unchanged from round 1, all hold.
- **AC2, role guide.** The `docs/sql-source-roles.md` content I checked in round 1 is unchanged except for the two link edits. The SqlTab help text is unchanged, and it is now also exposed to screen readers.
- **Evidence AC.** The committed red plus 18 recorded mutants (now including m1 and m2), and I reproduced m1 and m2 myself. The live pg/MariaDB transcripts are unchanged from round 1.

#### UI

- Cycle 2 made no visual change; it added only `aria-describedby` attributes, which do not render. The round-1 light/dark screenshots and measurements still describe the rendered hint, so I did not start servers this round. No servers were started or left running.

### Verdict: CONFIRM

### Non-blocking notes

- `SqlSourcePoolingServiceSpec`: when the first test fails, it skips its `registry.evict(src.id)` (line 125), and that cascades into a false second failure at line 147. Putting the evict in a `try/finally` would keep a future red to one test. `mutations.txt` lists the cascaded test as a second "red test" for m1, which overstates the independent evidence.
- No test asserts that a **shape** refusal closes an existing pool, only that an egress refusal does. The behaviour matches the spec, but it is not pinned by a test.
- The PR body still owes the two items the evaluator listed: `DataSourceService.scala` +1 line past the length limit (task 1.2 / C17), and the D4a residual (task 6.0).
- Round-1 visual notes stand: the hint sits closer to Query than to the credentials, and the bare path wraps mid-token.
