## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `d350e8d70ad570b9a658ea440c3b0bdb00c250fb`. Review base resolved live with `resolve-review-base.sh` (exit 0):
`112445887288de4e2ef3f4d7ae35e851ed9a0336`. Spawn-cwd guard: `READY`.

### Phase 1: Spec Review — PASS
Issues: none blocking.
- AC1: a real Connector/J 8.3.0 query timeout through `SqlConnectorDriver.connect` against `FakeMysqlServer` on `127.0.0.2`,
  for a `.invalid` host only the injected resolver maps. The spec asserts the KILL connection arrived on `127.0.0.2`, carried
  `KILL QUERY 1`, the same-port `127.0.0.1` decoy accepted nothing, and the resolver was asked once.
- AC2: the "cancel does its own lookup" mutation turns 3 of 5 facts red (executor evidence 2.2, and my own re-run below).
- AC3: the fake is test-only (`backend/src/test/scala/com/helio/testsupport/`), started and closed inside `runScenario`'s `finally`.
- Tasks 1.1 to 2.5 are all checked and match the diff. Scope is test-only. The spec delta changes only the proof-level NOTE.
  `openspec validate prove-mysql-cancel-pinning --strict` reports valid.
- C1 (every assertion red under at least one recorded mutation, each red .txt carries its diff): honored. Coverage map in
  `evidence-2.3b-red-second-resolution.txt`: facts 1-3 by 2.2/2.3/2.3a, fact 4 (decoy) by 2.3a, fact 5 (resolver count) by
  2.3b. Each red file carries an exact diff, and the red facts it lists match what that mutation should break.

### Phase 2: Code Review — FAIL
Gates (run by me, in WORKTREE_PATH):
- `git diff --stat 1124458...  -- backend/src/main frontend schemas build.sbt`: empty. Production code is byte-identical to
  the base. `SqlEgressSocketFactories.scala` sha256 `807a6739…debde` matches the base blob.
- Connectors shard (`SqlHostSeam*`, `SqlTlsMysqlSpec`, `SqlEgressSocketFactoriesSpec`): Suites completed 6, Tests succeeded
  66, failed 0.
- My own mutation re-run (D3 / task 2.2, "cancel session does its own lookup", the same diff as the executor's evidence,
  applied with `git apply` from `.concertino/scratch/HEL-2101/eval-1-mutation-own-lookup.patch`): RED, 3 failed, 2 succeeded.
  The failures are the same as the executor's 2.2 evidence: `MySQLTransactionRollbackException` (not `MySQLTimeoutException`),
  `List(1)` (not `List(1, 2)`), and `List()` (not `List((2, /127.0.0.2, 1))`). I reverted it with `git checkout -- <file>`.
  The sha256 matches the base again, `git status` shows only the change dir's untracked planning files (as before), and the
  spec is green again (5/5).
- `npm run check:scala-quality`: clean. The script does not cover `java.io.`/`java.net.` (see change request 1).
- File lengths: `FakeMysqlServer.scala` 191 lines, `SqlHostSeamMysqlCancelSpec.scala` 95 lines, `SqlHostSeamCancelSpec.scala`
  106 lines. All under the ~400-line limit.
- No real DNS: the spec uses IP literals (`InetAddress.getByName("127.0.0.2"/"127.0.0.1")`) and an injected resolver. The
  green path performs no system lookup, and the own-lookup mutation proves that any system lookup of the `.invalid` name
  turns the spec red.
- Bounded waits: session sockets have `setSoTimeout(30000)`. The stall is bounded by `stallCap` (15 s) and answered with
  ERR 1205. `await` is bounded at 5 s. `close()` joins the accept thread and each session thread with a 2 s cap. No
  listener on `127.0.0.2` remained after the runs (`ss -ltn`).

Issues:
1. **[mechanical] CONTRIBUTING.md "Imports & Qualifiers" (line 70: "never inline a fully-qualified name when an `import`
   would do")** is violated. Both files already import from these packages, so an import would do:
   - `backend/src/test/scala/com/helio/testsupport/FakeMysqlServer.scala:85`, `:86` and `:119`: `java.io.IOException`
   - `backend/src/test/scala/com/helio/domain/connectors/SqlHostSeamMysqlCancelSpec.scala:50`: `java.net.UnknownHostException`
   The owner's fix-in-the-causing-PR rule applies.
2. **Thread cleanup is asserted only in prose.** Task 2.5 and the driver constraint ("verify none is left after the run")
   ask for confirmation that the fake's accept and session threads and its port are gone. `evidence-2.5-shard-green.txt`
   only describes what `close()` does. It does not observe the result. `close()` also ignores its `join` results, and it
   cannot end a session thread that is waiting in `latches.get(id).await(stallCap)`. Closing the socket does not interrupt
   that wait, so if `close()` runs mid-stall the thread outlives `close()` by up to 15 s. The current scenario cannot reach
   that path, but nothing would catch it if it did.

### Phase 3: UI Review — N/A
No file matches the UI triggers (`frontend/**`, `ApiRoutes.scala`, `schemas/**`). The only `openspec/` change is
the change-dir delta, not `openspec/specs/**`. No dev servers were started.

### Overall: FAIL

### Change Requests
1. Replace the inline FQNs with top-of-file imports:
   - `FakeMysqlServer.scala`: add `IOException` to the existing `java.io.{...}` import and use `IOException` at lines 85,
     86 and 119.
   - `SqlHostSeamMysqlCancelSpec.scala`: add `UnknownHostException` to the existing `java.net.{BindException, InetAddress}`
     import and use it at line 50.
2. Make cleanup a tested fact, not a description:
   - (a) In `FakeMysqlServer.close()`, count down every latch in `latches` before closing the sockets, so a session that is
     stalled at close time is released at once.
   - (b) In `SqlHostSeamMysqlCancelSpec`, after `runScenario`'s `finally` (or in one extra test over the snapshot), record
     and assert two things: no live thread whose name starts with `fake-mysql-` (`Thread.getAllStackTraces.keySet`), and
     the fake's `127.0.0.2:<port>` can be bound again by a new `ServerSocket` (which is then closed).
   - Update `evidence-2.5-shard-green.txt` with the observed run.
   - Per C1, record a mutation that turns 2(b) red, for example removing the `sockets.forEach(... close ...)` line from
     `close()`.

### Non-blocking Suggestions
- `FakeMysqlServer.await` (`:48-52`) spins with `Thread.onSpinWait()` for up to 5 s and burns a core while it waits. A short
  `Thread.sleep(10)` in the loop is enough here.
- `Session.remotePort` and `queriesReceived` have no caller now that the probe `println` is gone. Drop them, or keep
  `queriesReceived` with a comment saying it is the probe hook.
- `design.md`, `proposal.md`, `ticket.md`, `skeptic-design-1.md` and `specs/outbound-egress-guard/spec.md` are untracked
  in the worktree. The orchestrator must commit the spec delta (or archive it) before the PR, or the proof-level NOTE change
  will not ship.
