## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `ec3c584bd031bcdfdec80a572cda4fe9af4bb244`. The review base was resolved live with `resolve-review-base.sh`
(exit 0): `112445887288de4e2ef3f4d7ae35e851ed9a0336`. Spawn-cwd guard: `READY`. Scope: the cycle-1 change requests
(commit `ec3c584bd`), plus a full re-run of the gates.

### Phase 1: Spec Review — PASS
Issues: none. The ACs are still met; the cycle-1 findings stand. C1 is honored:
- Test 6 (thread and port cleanup) is turned red by the recorded mutation in `evidence-2.6-red-close-leaks-listener.txt`,
  which carries its exact diff.
- Facts 1-5 keep their cycle-1 mutation coverage.

### Phase 2: Code Review — PASS
Gates (run by me, in WORKTREE_PATH):
- **Production code:** `git diff --stat <base> -- backend/src/main frontend schemas backend/build.sbt` is empty, so it is
  byte-identical to the base.
- **Connectors shard** (`SqlHostSeam*`, `SqlTlsMysqlSpec`, `SqlEgressSocketFactoriesSpec`): Suites completed 6, Tests
  succeeded 67, failed 0. The project-definition line names this worktree.
- **`npm run check:scala-quality`:** clean.
- **Inline-FQN grep** (`java.*.X` / `scala.*.X` outside imports) over both new files: zero hits. Change request 1 is resolved:
  `IOException` and `UnknownHostException` are now imported.
- **File lengths:** `FakeMysqlServer.scala` 192 lines, `SqlHostSeamMysqlCancelSpec.scala` 118 lines.
- **My own re-run of the 2.6 mutation:** I removed `server.close()` from `FakeMysqlServer.close()` with `git apply` from
  `.concertino/scratch/HEL-2101/eval-2-mutation-no-server-close.patch`. Result: RED, 5 passed and 1 failed, with
  `List("fake-mysql-accept") was not equal to List()` at `SqlHostSeamMysqlCancelSpec.scala:114`, the same as the
  executor's evidence.
  - I reverted it with `git checkout -- <file>`. The sha256 is back to `d43f2f38…fb36`, the same as before the mutation.
    `git status` shows only the change dir's untracked planning files, as before. The spec is green again (6/6).
  - `ss -ltn` showed no listener left on `127.0.0.2`.

Change request 2 is resolved:
- `close()` now counts down every stall latch before closing the sockets.
- Test 6 observes the result. It checks for live threads with `Thread.getAllStackTraces`, using an exact-match regex. That
  regex does not match `FakeMysqlTlsServer`'s `fake-mysql-tls` thread, so another spec's fake cannot make it fail. It also
  rebinds `127.0.0.2:<port>`.

**Is the `server.close()` mutation adequate under C1? Yes.**
- C1 needs each assertion to be failable by a recorded mutation. Test 6 fails when `close()` leaves the fake's listener (and
  so its accept thread and port) alive, and that is the leak it exists to catch.
- The executor's explanation for why removing the session-socket close stays green holds up. Both client sessions are
  closed (`conn.close()`, and the cancel session's `forceClose()`) before `fake.close()` runs, so the session threads end on
  EOF by themselves. That line and the new latch countdown are defensive code for paths the scenario cannot reach. They are
  not assertions, so C1 does not require a mutation for them.
- Test 6's second check (`rebind`) is not shown failing on its own, because the first `shouldBe` stops the test. It checks
  the same fact (the listener was not closed), and on Linux a second bind to a still-listening address fails with
  EADDRINUSE. Cycle 1 already accepted the same per-fact treatment for fact 1 (exception class and `< 8 s`).

Cycle-1 non-blocking items are addressed:
- `await` now sleeps 10 ms between checks instead of spinning.
- `Session.remotePort` is removed.
- `queriesReceived` is documented as the packet-probe hook.

Issues: none.

### Phase 3: UI Review — N/A
No file matches the UI triggers. No dev servers were started.

### Overall: PASS

### Non-blocking Suggestions
- If test 6 ever fails, it reports only the thread list. Asserting `(liveFakeThreads, rebind.isSuccess)` as one tuple
  would show both halves in a single red run. This is optional.
- Reminder for Delivery: the change dir's planning files and the `specs/outbound-egress-guard/spec.md` delta are still
  untracked, which the orchestrator says is intended. They must be committed or archived before the PR, or the spec's
  proof-level note change will not ship.
