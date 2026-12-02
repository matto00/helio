## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD 7b07fac3d812fb6f1533dd561ad3eabe2a47d2f3 (the worktree is main plus the untracked change dir). The spawn-cwd guard returned `READY ambient=/home/matt/Development/helio branch=task/sql-connection-pooling-role-guide/HEL-534`.

Artifacts read in full: ticket.md, proposal.md, design.md, tasks.md (C1-C17), both spec deltas, skeptic-design-2.md and -3.md, and workflow-state.md.

### What I verified (with evidence)

**Round-3 CR1 (contract deltas): resolved for real.**
- `specs/sql-database-connector/spec.md` now has MODIFIED blocks for "Preview a SQL data source" and "Refresh a SQL data source".
  - Their headers match the living spec exactly (`openspec/specs/sql-database-connector/spec.md:66` and `:84`).
  - Each block keeps all three of its existing scenarios word for word, and preview keeps `setMaxRows(10)`.
  - The wording that contradicted pooling is gone: "opens a JDBC connection" and "re-opens the JDBC connection" are replaced by a reference to `sql-connection-pooling`.
- `openspec validate sql-source-connection-pooling --strict` → "Change 'sql-source-connection-pooling' is valid".
- `GET /api/data-sources/:id/sample` is now named in four places: the proposal's What Changes, the design's caller list, the first requirement of the `sql-connection-pooling` spec, and task 2.3, which adds a test that two sample reads reuse one connection.

**Round-3 non-blocking notes were taken up.**
- D1 now specifies `registry: SqlPoolRegistry = SqlPoolRegistry.default` on each pooled entry point, so specs build their own registry.
- Task 6.0 requires the PR body to name the D4a residual as a deliberate deviation from "no state leaks". The hot-standby probe stayed optional, which is acceptable.

**Earlier rounds' CRs are still resolved in the current text.**
- The conditional rollback, the idle invariant and the "no `isValid`" statement are in D4 step 3.
- Reset on return is D4 step 5.
- The state enumeration is D4a.
- The entry points take a `SqlSource`, and the SPI is unchanged.
- `secure_file_priv` must never be empty (D8, task 5.1).
- The 25P01 fake and mutation (c2) are in tasks 1.1 and 3.1.
- Round 3 proved the protocol live against pgjdbc 42.7.13 (`.concertino/scratch/HEL-534/sd3/probe3.txt`). Nothing in D4 has changed since.

**Call sites re-read against the code.**
- `SourceService.scala:433` (refreshSql → `inferSchema`), `:476` (previewSql → `execute`) and `InProcessPipelineEngine.scala:842` (`SqlSource` → `fetch`) are each a single call expression. Swapping in the pooled entry point is a line-neutral edit.
- `DataSourceService.deleteAfterPrecheck` deletes the row first, which is where D7 puts the eviction.

**New check: pgjdbc's query-timeout cancel on a reused connection.**
- `SqlConnectorDriver.scala:187` sets `setQueryTimeout(30)`.
- I read `PgStatement.killTimerTask`/`cancel` in the 42.7.13 sources jar (extracted to `.concertino/scratch/HEL-534/sd4-src/`). The executing thread waits until the cancel request has been sent before it returns.
- The server applies a cancel asynchronously, so a late cancel can still land on whatever that backend runs next. Under D4 the next statement on that thread is the return reset. If the reset fails, D4 closes the connection, so the failure mode is safe.
- The residual: a later read fails with 57014. That is a spurious failure, with no data or privilege consequence. See the notes.

**Ticket ACs, traced.**
- Every pooling AC maps to D3-D7, a spec scenario, and a task or mutation:
  - verify current behaviour first;
  - reuse proven by test and observation (1.1, 2.3, 4.1(i));
  - keying (D3, 3.1(d));
  - the per-borrow read-only setup and reset (D4, 3.1(a)-(c2), 4.1);
  - egress for each new connection, with the rebinding argument (D1, D6, 3.1(e)(f));
  - bounds, eviction and pool-count cap (D5, D7, 3.1(g)(h)).
- The role-guide ACs map to D8 and tasks 5.1/5.2. The residual-risk list matches the ticket.
- The escalate clause is not triggered, because no HEL-547 guarantee is weakened.

### Verdict: CONFIRM

The artifacts are sound enough to implement. Every earlier change request is genuinely resolved, and round 3's live proof of D4 still applies to the unchanged protocol. The remaining points are non-blocking.

### Non-blocking notes

- **C17 and the already-long files.** `SourceService.scala` (547 lines), `InProcessPipelineEngine.scala` (1015) and `DataSourceService.scala` (1530) are already past ~400.
  - The two wiring call sites can be swapped line-for-line. Keep them that way.
  - The delete eviction will add a line or two to `DataSourceService.scala`. That file's length predates this PR and is HEL-1944's backlog.
  - C17's "not grown" wording reads two ways for a +1/+2-line edit. Keep the net growth at zero where you can, and say so in the PR either way. Do not start an unplanned 1530-line split.
  - C17 also applies to the new test file. Task 1.1's scenario list will likely push `SqlConnectionPoolSpec` past 400 lines, so plan two or three cohesive spec files from the start.
- **Query timeout.** Treat a read that ended in SQLSTATE `57014` (query canceled or timed out) like class `08`: close the connection instead of returning it. This removes the stray-cancel window above at no cost.
- **Sweep thread lifetime.** Only `SqlPoolRegistry.default` should own the daemon sweep executor, or `closeAll()` should shut down each registry's executor. Otherwise test-constructed registries each leak a thread.
- **Help text.** On the hosted app a repository path (`docs/sql-source-roles.md`) is not something a user can open. The help sentence itself must carry the essentials, as the spec already requires: SELECT-only, not a superuser, no file or server-program privileges.
