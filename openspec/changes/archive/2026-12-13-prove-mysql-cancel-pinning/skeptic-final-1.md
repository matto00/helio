## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `ec3c584bd031bcdfdec80a572cda4fe9af4bb244` against the live-resolved base
`112445887288de4e2ef3f4d7ae35e851ed9a0336` (`resolve-review-base.sh <worktree> main origin`, exit 0).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` → `READY ... branch=task/mysql-cancel-fake-server/HEL-2101`.
- **Production code unchanged:** `git diff 1124458...HEAD --stat` touches only
  `backend/src/test/**` (FakeMysqlServer.scala +192, SqlHostSeamMysqlCancelSpec.scala +118,
  SqlHostSeamCancelSpec.scala header comment 1 line changed) and change-dir files. Nothing under `backend/src/main`.
- **AC1 (a fake server makes a query time out, the cancel connection goes only to the approved address, no real DNS):**
  `SqlHostSeamMysqlCancelSpec.drive` sets `setQueryTimeout(1)` and runs `SELECT SLEEP(30)` against
  `FakeMysqlServer`, which is bound only to `127.0.0.2` and stalls that query until a `KILL QUERY` arrives. The host is
  `db.cancel-e2e.invalid`. Only the injected resolver maps it (to `127.0.0.2`). All the spec's other `InetAddress`
  values are literal IPs. The assertions: two sessions, both with local `127.0.0.2`; `KILL QUERY 1` received on
  connection 2 on `127.0.0.2`; the 127.0.0.1 decoy on the same port saw only its own sentinel connection; the resolver
  was asked only for the configured name, once. The fake's ERR 1205 at the stall cap turns a run where the cancel
  never arrives into a deterministic red, not a hang.
- **AC2 (a mutation where the cancel does its own lookup turns the test red):** `evidence-2.2-red-own-lookup.txt`
  carries the exact diff (`InetAddress.getAllByName(hostname)` when no thread-local target is set). It shows 3 of 5
  facts red.
- **AC3 (the fake is test-only and starts and stops inside the spec):** the fake lives in
  `backend/src/test/scala/com/helio/testsupport`. `runScenario` closes the decoy and the fake in a `finally`, by exact
  reference. Test 6 observes that no `fake-mysql-(accept|session-N)` thread is alive afterwards and that
  `127.0.0.2:<port>` can be bound again. Every wait is bounded: `await` at 5 s, the stall cap at 15 s, socket SO_TIMEOUT
  at 30 s, joins at 2 s, and the decoy pair is retried at most 10 times.
- **C1 (every assertion turned red by a recorded mutation that carries its diff):** facts 1–3 by 2.2, 2.3 and 2.3a;
  fact 4 by 2.3a; fact 5 by 2.3b; fact 6 by 2.6. Each .txt file holds its diff and its red output.
- **The spec, run by me (green):** from the worktree's own `backend/`, I ran
  `nice -n 19 sbt -J-Xmx3g -batch -Dsbt.server.autostart=false "testOnly ...SqlHostSeamMysqlCancelSpec ...SqlHostSeamCancelSpec"`.
  Both project-path lines named this worktree (the MISTAKES.md check). Result: Suites 2, Tests: succeeded 10, failed 0.
- **My own mutation, red, then reverted:** I chose a mutation none of the executor's runs covered. In
  `MysqlEgressSocketFactory.targetFor`, the None branch returns the pinned target with `predicate = _ => true`, so the
  cancel session's socket blocks every address. This tests whether the end-to-end path carries the original
  predicate, not only the addresses.
  - Patch: `.concertino/scratch/HEL-2101/skeptic/mut-predicate.patch`, applied with `git apply`.
  - Result: RED, 3 of 6. Fact 1 failed (`MySQLTransactionRollbackException` where `MySQLTimeoutException` was
    expected), fact 2 failed (`List(1)` where `List(1, 2)` was expected), and fact 3 failed (`List()`). The cleanup
    fact stayed green even on the stall-cap path, so `close()` holds there too.
  - Reverted with `git apply -R`. The file's sha256 is `807a6739…debde`, the same as before the mutation.
    `git status` shows only the change dir's untracked planning files, exactly as I found them. HEAD is unchanged.
- **Nothing left behind:** `ss -ltn` shows no listener on 127.0.0.2. No sbt or java process for HEL-2101 is running.
- **File lengths:** 192 and 118 lines, both under ~400. Neither file has an inline fully-qualified name.
- **MISTAKES.md hazards that apply:** I checked the sbt 2 cache and cross-worktree hazards (the project paths were
  verified and the tests actually ran: 10 and 6 executed). No env file was read, and no pkill or pgrep was used.

### Verdict: CONFIRM

### Non-blocking notes
- `evidence-2.1/2.2/2.3*` were captured against the earlier five-fact form of the spec. Their `SqlHostSeamMysqlCancelSpec.scala:NN`
  line numbers (73/78/83/88/92) no longer match the current file (91/96/101/...). The diffs and test names are still
  correct; only the cited line numbers are stale.
- `files-modified.md` says "four red mutation runs", but there are five (2.2, 2.3, 2.3a, 2.3b, 2.6).
- In the spec delta's cancel scenario, the `NOTE (proof level)` line sits between THEN and AND. It reads better after
  the AND. This is cosmetic.
- Delivery must commit the untracked planning files, including `specs/outbound-egress-guard/spec.md`. The orchestrator
  says this is intended.
- The "no real DNS" claim is proven structurally: an injected resolver, a `.invalid` name, and a red run under the
  own-lookup mutation. No DNS socket trace was taken. That is adequate for this AC.
