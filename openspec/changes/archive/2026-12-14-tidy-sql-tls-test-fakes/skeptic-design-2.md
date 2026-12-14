## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed cold against the live tree at HEAD `ac5ad0d1bd5c546188b194da60dcbf9ce9b51b4b` (the planning artifacts are
uncommitted in the change dir). I did not run sbt: this is a design review.

### What I verified (with evidence)

- **Driver claims in ticket.md.** `SqlConnectorDriver.scala` is 397 lines (`wc -l`). `FakeMysqlTlsServer` is used only by
  `SqlTlsMysqlSpec` (grep over `backend/src`). `backend/build.sbt` sets `Test / testForkedParallel := false`. The
  "two always-true assertions" match HEL-2101's `skeptic-final-1.md:16-17`: both sessions on local `127.0.0.2`, and the
  KILL on `127.0.0.2`. All claims hold.
- **Round-1 CR1 (mutation b) is resolved.**
  - (b1), "probe mode never sets `tlsResponse`": the only assertion that the flag is `true` is
    `SqlTlsMysqlSpec.scala:62`, so that case goes red. The other `tlsResponse` reads (`:38`, `:52`) expect `false` and
    stay green. Correct.
  - (b2), "fall through to the Off-mode OK and command loop after a plaintext HandshakeResponse": in
    `SqlHostSeamMysqlCancelSpec` the same fake, OK at seq 2 (`FakeMysqlServer.scala:74`), and the variables/SET loop
    (`:88-103`) already give a successful insecure `SqlConnectorDriver.connect`. So `intercept[Exception]` at
    `SqlTlsMysqlSpec.scala:77` finds no exception and goes red. Correct, and the case is named.
- **(a) CLIENT_SSL dropped.**
  - Positive control: Verify against a server with no CLIENT_SSL is refused as `SqlTlsRefusedException`. The
    `:68-71` case proves this path. So `:60` goes red, and so does `:61`.
  - Insecure self-signed: the client sends a plaintext response, `tlsCompleted` stays false, and `:85` goes red.
  - The prediction holds.
- **(c)** The split `(byConnection, target)` line is the only KILL assertion that reads `target`, so it goes red. See note 2
  on where the mutation is placed.
- **(d)** Confirmed in round 1: with `setQueryTimeout(0)`, `pg_sleep(8)` completes, so `.failed.get` throws.
- **(e) checked against HEL-2101's recorded evidence. It does not hold.** See Change Request 1.
- **D3 scoping is sound.**
  - Each tag comes from a companion `AtomicInteger`, so the format `fake-mysql-<n>` plus a full-match regex
    `<tag>-(accept|session-\d+)` cannot cross-match. For example, `fake-mysql-7` does not match `fake-mysql-70-accept`,
    because a `-` must follow the tag. Regex `matches` is anchored.
  - The TLS spec's fakes get different tags, which removes the cross-spec coupling flagged in round 1.
  - Residual (non-blocking): a fake that `pair()` closes on a decoy-bind retry has its own tag and is no longer covered
    by the leak check.
- **D5 wording is accurate.**
  - The fake binds only `127.0.0.2` (`FakeMysqlServer.scala:24` with `bind`), so the local address is fixed by
    construction.
  - Under a wildcard bind a correct cancel still lands on `127.0.0.2`. On Linux the specific-address decoy bind on the same
    port fails while a wildcard listener holds it, so `pair()` throws after its retries (`SqlHostSeamMysqlCancelSpec.scala:40-46`).
  - The comment is required not to claim wildcard-bind detection. Round-1 CR3 is resolved.
  - The `SqlHostSeamCancelSpec.scala:77` guard label ("given `isSuccess`, only a coincidental foreign listener could make
    it differ") is also accurate. A wrong-address connect fails at `:76` first, and `:79` `awaitAccepted(2)` is the real
    proof.
- **D4** is unchanged and sound. Postgres is used only at `SqlHostSeamCancelSpec.scala:41-54`.
- **Scope and contracts.** The change is test-only, `SqlConnectorDriver.scala` is not touched, and `skip_specs` is right.
  Each AC maps to tasks (AC1: 1.1/1.2/3.2/5.1; AC2: 2.4/3.3/4.3). The round-1 empty `Standing Constraints` heading is now
  filled.

### Verdict: REFUTE

### Change Requests

1. **D6 (e) / D3 / task 2.4: "`close()` skips the thread joins" is not a reliable red. Restate it as the mutation HEL-2101
   already proved red.**
   - HEL-2101's `openspec/changes/archive/2026-12-13-prove-mysql-cancel-pinning/evidence-2.6-red-close-leaks-listener.txt`
     records two results:
     - Dropping the session-socket close is NOT red: the client closes both sessions before `close()`, so the session
       threads end on EOF by themselves.
     - The red mutation was removing `server.close()`.
   - With only the joins skipped, `server.close()` still runs first. The acceptor's `accept()` then throws at once, and the
     sessions are already ending. The snapshot at `SqlHostSeamMysqlCancelSpec.scala:53` races microseconds of thread exit.
   - The result would be green most runs and red only by timing. A race-dependent red recorded as proof is evidence-shaped
     non-evidence.
   - D3's hedge "(and the socket closes, if needed...)" leaves the executor to find this out, and closing the session
     sockets alone is still green.
   - **Required fix:** change (e) in D6, D3 and task 2.4 to "remove `server.close()` from `close()` (joins kept)".
   - **Predicted red:** the leaked-thread case, with `List("<tag>-accept")` in the thread list, and the same case's `rebind`
     also failing.
   - This red also proves the new scoped regex actually matches the fake's own tagged thread names. That is the point of
     re-showing it after the rename. A wrongly built tag regex that never matches would pass vacuously, and this mutation
     catches it.

### Non-blocking notes

1. D6 (a) calls both named cases "verify cases". The second ("complete the TLS handshake with a self-signed server") is an
   insecure case. Fix the label in the evidence file.
2. D6 (c): change only the RECORDED value, i.e. `Kill(id, sock.getLocalAddress, target + 1)` at
   `FakeMysqlServer.scala:96`, not the parsed `target`. If `target` is changed, the latch countdown at `:97` releases the
   wrong connection. Connection 1 then stalls for the 15 s cap, which also turns the timing case red and muddies "predicted
   vs observed".
3. In the final report, mention that the leak check no longer covers fakes that `pair()` closes on a retry (an accepted
   consequence of D3's scoping).
4. `SqlEgressSocketFactoriesSpec.scala:90` stays out of scope, as D3/Context says. Report it at the end.
