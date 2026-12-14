## Standing Constraints

- [C1] Every mutation names the case predicted red and records the case observed red; a prediction not observed red is reported as such, never assumed (design-gate round 1).
- [C2] Runtime is compared on at least two sbt runs per side, per suite, with the noise margin stated (design-gate round 1).

## 1. Baseline (before any change)

- [x] 1.1 Run `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.domain.connectors.SqlTlsMysqlSpec com.helio.domain.connectors.SqlHostSeamCancelSpec com.helio.domain.connectors.SqlHostSeamMysqlCancelSpec com.helio.domain.connectors.SqlHostSeamSpec"` twice and record per-suite runtimes; commit as `baseline-before.txt` in the change dir
- [x] 1.2 Run only the three MySQL cases of `SqlHostSeamCancelSpec` (`-z`) and record runtime and that Postgres starts; commit as `.txt`

## 2. One MySQL fake (D1-D3)

- [x] 2.1 Add the TLS handshake-probe mode to `FakeMysqlServer` (default `Off` unchanged; shared `8.0.33-fake` version; probe `SO_TIMEOUT` 10 s; instance-tagged thread names exposed as `threadTag`); keep the file ≤ ~300 lines
- [x] 2.2 Switch `SqlTlsMysqlSpec` to `FakeMysqlServer` in probe mode bound to `127.0.0.1`; delete `FakeMysqlTlsServer.scala`
- [x] 2.3 Scope `SqlHostSeamMysqlCancelSpec`'s leaked-thread check to its own fake's `threadTag`
- [x] 2.4 Mutations (a), (b1), (b2) and (e: remove `server.close()` from `close()`, joins kept) from D6, each run committed as `.txt` (predicted vs observed red), then reverted

## 3. Postgres scoped to its case (D4)

- [x] 3.1 Move the embedded Postgres start/close into the Postgres case of `SqlHostSeamCancelSpec`; drop `BeforeAndAfterAll`
- [x] 3.2 Re-run the three MySQL cases (`-z`) and show no Postgres start and lower runtime; commit as `.txt`
- [x] 3.3 Mutation (d) from D6 (`setQueryTimeout(0)`), committed as `.txt`, then reverted

## 4. Always-true assertions (D5)

- [x] 4.1 Label the `127.0.0.2` local-address assertions in `SqlHostSeamMysqlCancelSpec` as guards with D5's wording; split the KILL tuple so `(byConnection, target)` stays a real assertion
- [x] 4.2 Label `SqlHostSeamCancelSpec`'s `cancel.get.getInetAddress` check as a guard the same way
- [x] 4.3 Mutation (c) from D6, committed as `.txt`, then reverted

## 5. Verify

- [x] 5.1 Re-run the 1.1 command twice; record runtimes as `after.txt`; runtime must not grow vs baseline beyond the stated noise margin
- [x] 5.2 Confirm no fake listener/thread or sbt/java process you started is left running (exact PIDs); `SqlConnectorDriver.scala` untouched
