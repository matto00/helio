## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `09196b18dbc2d6ee026ef94463d8a3418216dd16` against base `7b07fac3d812fb6f1533dd561ad3eabe2a47d2f3` (resolved live with `resolve-review-base.sh`). Commits: 0bdcd4989 (red), c657cf7fc (pool), 3acc1bf47 (guide, help text, evidence), 09196b18d (gate transcripts).

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC 1 (pooling): saved postgresql sources are pooled on all three saved-source callers (`SourceService.previewSql`/`refreshSql`, `InProcessPipelineEngine` SqlSource fetch, which also serves `/sample`). The pool is keyed by (source id, owner) plus a SHA-256 credential fingerprint. Each borrow re-runs the shape and egress check, then a conditional rollback, `setReadOnly(false)`, `setAutoCommit(true)` and `DISCARD ALL`, then the HEL-547 send check and read-only begin. The same reset runs on return. A connection is closed on SQLSTATE class 08 or 57014. Bounds come from `SqlPoolBounds`, and there is an LRU cap of 64 pools. `DataSourceService.delete` evicts the pool, and `Main.scala` calls `closeAll` in CoordinatedShutdown. D6 covers DNS rebinding. Unsaved configs and mysql keep the unpooled path.
- AC 2 (role guide): `docs/sql-source-roles.md` covers every privilege and residual risk the ticket lists, and it is linked from `README.md`, `docs/README.md` and the SqlTab help text. I checked each server-behaviour claim against `evidence/live-role-guide-verification.txt`. They all match:
  - PostgreSQL: `lo_export`, `lo_import`, `pg_read_file`, `COPY TO` a file and `COPY TO PROGRAM` are refused with permission denied. `dblink_connect_u` is refused. `dblink_connect` is executable by PUBLIC and needs a password; after the REVOKE it is refused. NOLOGIN leaves existing sessions open, and `pg_terminate_backend` ends them. A session can undo `default_transaction_read_only`.
  - MariaDB: `INTO OUTFILE` and `INTO DUMPFILE` give error 1227. `LOAD_FILE` returns NULL. `CALL` gives error 1370 and the procedure did not run (log count 0). INSERT, CREATE and `SET GLOBAL read_only` are refused. With `secure_file_priv` empty, a FILE user can write and read files. With it set to a directory, writes outside it give error 1290. With `NULL`, or a path that does not exist, the server fails to start. KILL ends a session.
- Design D4a's accepted residual (setseed and dblink state survive `DISCARD ALL`) is backed by the live transcript and stated in the spec delta and the guide. Task 6.0 requires the PR body to state it too.
- All tasks are checked and match the code. The spec deltas pass `openspec validate --strict` (I re-ran it).
- Constraints C1–C17 are honoured in the diff. On C17: `SqlConnectorDriver.scala` grew 302→346 lines, which is under 400. The new files are each under 175 lines. `DataSourceService.scala` grew 1530→1531, one import line. It was already over the limit, and task 1.2 allows this "where possible", provided the PR states it (see suggestions).

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates I ran myself, in `WORKTREE_PATH` at HEAD 09196b18d:
- `sbt testFull`, in 8 weight-packed shards (`HELIO_TEST_SHARD_INDEX` 0..7 of 8, `-J-Xmx3g`, `nice -n 19`, lane DB `helio_hel534`): 849 suites, **11,495 tests succeeded, 0 failed, 0 aborted**, 5 canceled (measurement-gated). Every shard's `[hel1468-guard]` reports failed=0 aborted=0. All 31 new pool tests and the 4 `SqlSourcePoolingServiceSpec` tests ran and passed, along with `SqlConnector*Spec` and `SqlReadOnlyTxnSpec`. Transcripts: `.concertino/scratch/HEL-534/eval1-shard{0..7}.txt`.
- `npm run lint`: exit 0. `npm run format:check`: clean. `npm run typecheck`: exit 0. `npm run check:scala-quality`: clean (soft warnings only).
- `npm test`: root 94 suites / 1030 tests and frontend 960 suites / 11,230 tests, all passed (run after `cd frontend && npm ci`).
- `npm --prefix frontend run build`: exit 0.

Checking that the red is a real behavioural red (C12): the committed red run (0bdcd4989) only fails because the API is missing (`NotImplementedError` stubs), so it shows nothing about behaviour. The behavioural red comes from the mutations. `mut.py` applies real one-line source edits, and I reproduced them independently in a throwaway detached worktree at 09196b18d (since removed):
- Pb (skip `DISCARD ALL` on borrow): 3 red, the same 3 tests the executor recorded.
- Pd2 (no fingerprint check): 1 red ("close the old pool when the stored password changes").
- Pf (no egress re-check on borrow): 2 red.
- N1 (my own mutant: `DISCARD ALL` replaced by `SELECT 1` in `reset`, which drops it on both borrow and return): 5 red, including both advisory-lock tests. This confirms the lock tests, not search_path, catch a missing `DISCARD ALL`, as design D4a says.
- `SqlSourcePoolingServiceSpec` (tasks 2.3/2.4) has no recorded red, because it was added after the red commit. I supplied it with three wiring mutants:
  - W1 (SourceService preview and refresh back to unpooled): 2 red.
  - W2 (engine fetch back to unpooled): 1 red (the source-sample reuse test).
  - W3 (no evict on delete): 1 red.

All my mutation transcripts are in `.concertino/scratch/HEL-534/eval1-mut-*.txt`. The executor's 16 mutants plus my 7 give the behavioural red C12 requires.

Code checks:
- Concurrency: lock order is always registry, then pool, and never the reverse. No connect, reset or close runs under either lock. A connection returned after its pool was swapped or closed is closed, because `giveBack` checks `closed` under the lock.
- `ResultSet` and `PreparedStatement` are now closed in `finally`. The refactor of the unpooled path (`runGuarded`/`queryRows`/`failureMessage`/`outcomeOf`) preserves behaviour: same messages, same order.
- The fingerprint is never logged. Reset failures log only the SQLSTATE.
- No dead code, TODO or inline fully-qualified names.

### Phase 3: UI Review — PASS
Issues: none blocking.

- I started the servers with `start-servers.sh` on 5966/8873 and confirmed them with `assert-phase.sh servers` (PASS), then stopped them with `stop-servers.sh` (`STOPPED ports=5966,8873`).
- The shared Playwright MCP page was on another lane's port (6029), so I did not navigate it. I used a separate headless browser pointed only at `http://localhost:5966`, signed in as a newly registered user in the lane DB, and opened Data Sources → Add source → SQL Database. Script: `.concertino/scratch/HEL-534/eval1-ui.cjs`.
- The help text renders verbatim between Password and Query. It is plain text, not focusable, and Tab moves from `#sql-password` to `#sql-query`.
- At 1440, 1100, 768 and 375 px there is no horizontal overflow: hint, dialog and document scrollWidth all equal clientWidth.
- Screenshots: 1440 px at `/home/matt/Development/helio/.concertino/runs/HEL-534/evidence/.concertino/scratch/HEL-534/eval1-sqltab-1440.png`, 375 px at `/home/matt/Development/helio/.concertino/runs/HEL-534/evidence/.concertino/scratch/HEL-534/eval1-sqltab-375.png`.
- The only console entry in the flow was one `401 (Unauthorized)` resource load. The user was still unauthenticated at that point in the register flow, so it is very likely the session probe. I did not confirm the URL. No error appeared while the modal or the SQL tab was open.
- Spacing and visual weight are left to the skeptic.

### Overall: PASS

### Non-blocking Suggestions
- `docs/sql-source-roles.md:12` and `:71` cite `openspec/changes/sql-source-connection-pooling/...`. That path moves under `openspec/changes/archive/<date>-.../` when the change is archived. Other docs in the repo already do this, but pointing at `openspec/specs/sql-connection-pooling/spec.md` and the archive path would keep the links working.
- The PR body must say that `DataSourceService.scala` grew by one import line (task 1.2, C17), and must include the D4a residual (task 6.0).
- `SqlPooledAccess.scala:51` calls `registry.poolFor` before the egress re-check at `:52`. A borrow that is then refused can still create a pool and LRU-evict another source's pool. Running `checkConfigEgress` before `poolFor` (and discarding any existing pool on refusal) would match design D4 step 2's order exactly.
- `SqlTab.tsx:173`: `id="sql-role-hint"` is not referenced anywhere. Adding `aria-describedby="sql-role-hint"` on the username/password fields would expose the guidance to screen readers, or else drop the id.
- `docs/sql-source-roles.md:69-70`: INSERT was refused by `default_transaction_read_only` ("cannot execute INSERT in a read-only transaction"), not with "permission denied". The missing grant was shown by `has_table_privilege`. Separating the two in the sentence would match the transcript.
- `SqlConnectionPoolBoundsSpec` "leak no thread…" counts JVM-wide `sql-pool-sweeper` threads. If another suite in the same fork first touches `SqlPoolRegistry.default` mid-test, the count is off. Suites run serially today (`testForkedParallel := false`), so this is latent only.
- `PipelineProposalAnalyze` has no service-level "never pools" assertion (task 2.3 names it). Its code path is unchanged and unpooled, so this is cosmetic.
- `DataSourceService.delete` touches `SqlPoolRegistry.default`, which starts the sweeper thread, on any source delete. Evicting only for `SqlSource` would avoid starting it for non-SQL deletes.
