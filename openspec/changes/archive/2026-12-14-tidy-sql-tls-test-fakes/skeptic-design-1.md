## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `ac5ad0d1bd5c546188b194da60dcbf9ce9b51b4b`. The change dir is untracked (planning only). Spawn-cwd guard: `READY`.

### What I verified (with evidence)

- **File facts in design.md Context are correct.** `wc -l`: `FakeMysqlServer.scala` 192, `FakeMysqlTlsServer.scala` 93,
  `SqlTlsMysqlSpec.scala` 93, `SqlHostSeamCancelSpec.scala` 106, `SqlHostSeamMysqlCancelSpec.scala` 124. `grep` shows
  `FakeMysqlTlsServer` is used only by `SqlTlsMysqlSpec` (7 cases), and `FakeMysqlServer` only by `SqlHostSeamMysqlCancelSpec`.
- **The "two always-true 127.0.0.2 assertions" are identified correctly.** They are `SqlHostSeamMysqlCancelSpec.scala:179`
  (`outcome.sessions.map(_.local) shouldBe List(validated, validated)`) and the `k.local` element at `:183`. `FakeMysqlServer`
  binds `new ServerSocket(0, 50, bind)` with `bind = 127.0.0.2` (`FakeMysqlServer.scala:24`, spec `:134`), and it records
  `sock.getLocalAddress` (`:58`, `:96`). An accepted socket on a socket bound only to 127.0.0.2 always has that local address,
  so nothing the code under test does can change it. The real proof is elsewhere: session ids `:178`, KILL ids, the decoy
  `:188`, and the resolver `:192`. The design also flags `SqlHostSeamCancelSpec.scala:77` (`getInetAddress` after `isSuccess`
  against a listener bound only to 127.0.0.2). It is nearly the same shape: given `isSuccess`, only a coincidental foreign
  listener on that port could make it differ. Classifying it as a guard is right.
- **D1 compared with `FakeMysqlTlsServer` line by line.** The caps, the 32-byte SSLRequest check, break/upgrade, the read over
  TLS, the >32-byte plaintext check, the four flags and "close with no OK" all match. The specs depend on that close:
  `SqlTlsMysqlSpec:59/77/83` use `intercept[Exception]`. The differences D1 does not address:
  1. Server version: the TLS fake sends `8.0.0-fake`, `FakeMysqlServer` sends `8.0.33-fake`. "One greeting builder" means
     one of them changes.
  2. Connection id: the TLS fake always sends 1; the merged fake sends 1, 2, ... per accept.
  3. `SO_TIMEOUT`: 10 s against 30 s.
  4. Catch scope: `Exception` against `IOException`. `SSLException` is an `IOException`, so this one is fine.
  5. Accept model: serial accept against a thread per connection (already in Risks).
  6. `close()`: the TLS fake only closes the server socket; the merged one joins threads for up to 2 s each.
  None of these is blocking alone. Change Request 3 and the notes cover them.
- **D3 and the leak check.** `SqlHostSeamMysqlCancelSpec:121-124` scans every live JVM thread whose name matches
  `fake-mysql-(accept|session-\d+)`. The check is global: it does not look only at this spec's own fake. HEL-2101 evaluation-2
  (`:34`) cleared this specifically because the TLS fake's thread was named `fake-mysql-tls`, which the regex excludes. After
  the fold, `SqlTlsMysqlSpec` creates threads that match the regex. Suites in one fork run one after another
  (`build.sbt:128 Test / testForkedParallel := false`). Both specs are in the same connectors shard. A probe-mode session
  thread that is still alive after the bounded `join(2000)` would turn the cancel spec's leak check red with no relation to
  its own fake.
- **D4** is sound. `SqlHostSeamCancelSpec:31-35` starts Postgres in `beforeAll`, and only `:41-54` uses it.
- **D6 mutation (b) checked against the test code.** See Change Request 1.
- **Scope.** No production change is planned. `SqlConnectorDriver.scala` is not touched. Every acceptance criterion maps to a
  task: AC1 to 1.1/5.1 and 1.2/3.2, AC2 to 2.4/4.3. No API or schema contract is affected, and `skip_specs` is right for a
  test-only tidy.

### Verdict: REFUTE

### Change Requests

1. **D6 mutation (b) is predicted red, but as written it will stay green.** The mutation is "probe mode answers OK after
   the response". The positive control (`SqlTlsMysqlSpec:58-63`) and the insecure cases (`:76-86`) only assert
   `intercept[Exception]` and `not a[SqlTlsRefusedException]`. If the fake sends OK and then closes, which it does in probe
   mode because there is no command loop, Connector/J's post-auth variable fetch hits EOF. That throws a non-TLS
   `CommunicationsException`, and every assertion still passes. Restate (b) so the connect actually succeeds. Example: probe
   mode falls through to the Off-mode OK and command loop after a plaintext HandshakeResponse. Then the "insecure: send a
   plaintext HandshakeResponse" case goes red because `intercept` finds no exception. Name the case expected to go red.
   Alternatively, drop (b) and pick a mutation that reddens a flag assertion, e.g. probe mode never sets `tlsResponse`, which
   should redden `:62`.
2. **D3 leaves a correctness choice open.** Thread names "stay ... or gain an instance tag". After the fold, the leak check
   in `SqlHostSeamMysqlCancelSpec` matches threads started by another spec's fake in the same JVM. That brings back the
   cross-spec coupling that HEL-2101 avoided by naming the TLS fake's thread differently. Decide on one design: an
   instance-tagged thread name (e.g. a constructor or auto tag exposed as `threadTag`), with the spec's regex matching only
   its own fake's tag. Also add a task to re-show the leak check red after the rename or regex change. This is the HEL-2101
   `evidence-2.6-red-close-leaks-listener.txt`-style mutation, `close()` skipping the join, re-run against the new regex.
   The regex is a real assertion being edited, so AC2 covers it.
3. **D5's rationale for keeping the guards is wrong, and the guard comment must not repeat it.** D5 says the guards "would
   catch a fake that started binding a wildcard". They would not, for two reasons:
   - Under a wildcard bind, a correct cancel still connects to 127.0.0.2, so `local` is still 127.0.0.2 and the guard passes.
   - On Linux the same-port `127.0.0.1` decoy cannot bind while a wildcard listener holds the port. `pair()` would throw
     after its retries, before any assertion runs.

   Restate D5 and require the comment to say what is true: the guards only document the bind invariant, they are redundant
   with the decoy, id and resolver assertions, and no mutation of the code under test can turn them red. Keeping them is
   fine. Only the stated justification has to change.

### Non-blocking notes

- D1/D2: state which server version string probe mode sends. Keeping the shared `8.0.33-fake` is fine if the 1.1 command is
  green afterwards. Connector/J can branch on the server version, so this needs to be a stated choice, not an accident.
  Note also that the connection id in probe mode is no longer fixed at 1.
- The runtime comparison relies on one sbt run per side. Per-suite times of a few seconds are noisy. Take at least two runs
  per side, or state the noise margin, before saying "did not grow". Watch `SqlTlsMysqlSpec` in particular: the merged
  `close()` joins threads for up to 2 s each, where the old fake joined none. A stuck probe session would show up as
  +2 s per case.
- `SqlEgressSocketFactoriesSpec.scala:90` has the same `getInetAddress shouldBe 127.0.0.2` shape against a listener bound
  only to 127.0.0.2. It is out of this ticket's scope. Mention it in the final report, as the design does for the other
  out-of-scope files.
- D6 (d) is practical: `setQueryTimeout(0)` makes `pg_sleep(8)` run to the end, so `.failed.get` throws and `< 6.0` fails.
- `tasks.md` has an empty `## Standing Constraints` heading. Either fill it with the run constraints or remove it.
