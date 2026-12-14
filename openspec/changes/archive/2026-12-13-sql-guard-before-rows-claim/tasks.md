## Standing Constraints

- [C1] Never read, cat, grep, source or print any .env file (including scripts/concertino/.concertino.env); no env-dumping commands; never read /proc/*/environ.
- [C2] Quoted heredocs only (<<'EOF'); file edits via separate Write/Edit calls; no python/perl/sed in-place edits; no pipes or redirects on test runs.
- [C3] No pkill/pgrep/killall; stop anything you start by exact PID; servers only via start-servers.sh/stop-servers.sh with the lane DB (helio_hel2122, JDBC form) exported in the same command.
- [C4] sbt runs start with exactly `nice -n 19 sbt -J-Xmx3g`; testOnly shards that finish under the 600000 ms Bash timeout; never a background run past it.
- [C5] Red first: commit the red run as .txt in the change dir before implementation code; mutations after the fix, recorded.
- [C6] Scratch only in the main checkout's .concertino/scratch/HEL-2122/ (TMPDIR for git hooks: /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-2122).
- [C7] No file this PR creates or grows may pass ~400 lines; SqlConnectorDriver.scala (389) must not pass 400.

## 1. Red

- [x] 1.1 Verify the seams the design names: `WeightedReadPool` API (how to fill it, what state is observable), `RowsHold` constructor, `ClaimBudget` short-budget factory, `ReadOnlySqlGuard.check`'s exact refusal message for the chosen query. Record in this file what was found.
- [x] 1.2 Add the driver-level spec with cases (a)-(f) of design D3 (execute, executePooled postgres, fetchPooled on an UNCLAIMED hold = sample/secondary path, accepted-query control, empty-pool parity, null-query throw).
- [x] 1.3 Add the run-path spec with cases (g)-(i) of design D3 (engine with `rowsPoolOverride` = full pool, stored refused SQL root; name the entry point used here).
- [x] 1.4 Add the route case to `SqlDirectClaimRoutesSpec` via `seedSql(user, "DELETE FROM t")`: refresh and preview, full injected pool vs empty pool: equal `ServiceError`, never busy 503. Record the observed status here.
- [x] 1.5 Run the new specs on current code; (a), (b), (c), (f), (g) and the route case red, (d), (e), (h), (i) green. Save the output as `red-run.txt` in this change dir with the Write tool and commit it before any implementation change.

### Findings recorded (1.1, 1.4)

- 1.1: `WeightedReadPool(capacity)` exposes `inUse` and `waiting`; a filler claim holds it full. `RowsHold(pool, budget, group)` exposes `heldBytes`. `ClaimBudget.requestDeadline(wait)` gives a short request budget. `SqlRowsClaim(pool, () => budget)` is the direct-read seam; the engine's `rowsPoolOverride` is the run seam. `ReadOnlySqlGuard.check` refuses `DELETE FROM t` with its own message (asserted verbatim in `SqlGuardBeforeClaimSpec`); a `null` query makes it throw (NPE in `wireText`).
- 1.4: refresh and preview of a stored guard-refused source answer `ServiceError.BadGateway(<guard message>)` (502) on an empty pool, both before and after the fix: `SourceReadRefusal.connectorFailure` does not classify a guard refusal as a limit or busy refusal. Before the fix the same requests on a full pool answered the busy `ServiceUnavailable` (503); after it they answer the same 502 as on an empty pool. This PR does not change that mapping.
- Correction to design D3: case (e) (full-vs-empty parity) was RED on current code, not green: the full-pool side returned the busy message. It is the same defect and is green after the fix.

## 2. Fix

- [x] 2.1 Add the one shared helper on `SqlConnectorDriver` (design D1: `Try` around `ReadOnlySqlGuard.check`, `Option[Throwable]`, plus a message form for the backend).
- [x] 2.2 Site 1: in `runGuarded`, call it before `newUnit()`/`claimAndOpen`; on `Some(e)` return `Future.successful(Left(e))`; remove the now-dead in-Future check; keep `SqlDriverSendCheck` where it is.
- [x] 2.3 Site 2: in `InProcessExecutionBackend.loadRoots`, before the pre-reads and the group claim, check every `SqlSource` root in root order; on the first refusal fail with `IllegalArgumentException(<failure message>)` (D1, D2).
- [x] 2.4 New specs green; mutations M1-M4 each turn their named cases red; record them in `mutations.md` in this change dir.

## 3. Regression

- [x] 3.1 Run, in shards under the timeout: the new specs, `SourceRowsPool*`, `SqlRowReader*`, `SqlConnector*` (incl. `SqlConnectorConfigShapeSpec`, `SqlConnectorEgressGuardSpec`), `SqlDirectClaim*`, `SourceRowsDeadlockSpec`, `ReadOnlySqlGuard*`, the run/group-claim specs (`SourceRowsRunSpec`, `SourceRowsGroupAllotmentSpec`, `SourceRowsJoinDeadlineSpec`, `SourceReadLimitClassificationSpec`, `SourceRowsRefusalSpec`, `SourceReadRefusalSpec`, `InProcessPipelineEngineConnectorsSpec`, `SourceRowsSqlSpec`, `SourceRowsWorkloadSpec`, `PipelineRunRoutesSpec`, and any other hit of grep `groupClaim|newRunHold|busy = true|rowsPoolOverride` in backend/src/test), and the HEL-1964 status specs touching SQL refusals (grep `SqlQueryRefused`/`SourceRowsBusyMessage` in backend/src/test). All green.
- [x] 3.2 Scala code-quality check and the pre-commit hook pass; no file over ~400 lines created or grown.
