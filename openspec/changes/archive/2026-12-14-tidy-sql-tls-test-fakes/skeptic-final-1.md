## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 86592fc825074ac6684679e557a055da0d5a03e2, diff base ac5ad0d1bd5c546188b194da60dcbf9ce9b51b4b (resolved live with resolve-review-base.sh, exit 0).

### What I verified (with evidence)
- Spawn-cwd guard: `assert-cwd.sh` -> READY, branch task/tidy-sql-tls-fakes/HEL-2126.
- Diff scope (`git diff BASE...HEAD -- backend/`): test-only. FakeMysqlTlsServer.scala deleted; FakeMysqlServer gains a `Tls` mode (`Off` default, `HandshakeProbe`); SqlTlsMysqlSpec, SqlHostSeamCancelSpec, SqlHostSeamMysqlCancelSpec edited. Nothing under backend/src/main changed; SqlConnectorDriver.scala is 397 lines (untouched). `grep -rn FakeMysqlTlsServer backend/` returns nothing. FakeMysqlServer is 253 lines (design limit about 300).
- Ticket item 1 (one MySQL fake): the probe-mode logic is a faithful port of the deleted fake: same SSLRequest classification (32 bytes + offered + context), the same break or upgrade branch, plaintext when longer than 32 bytes, the same four flags, no OK after the handshake, SO_TIMEOUT 10 s. Greeting adds CLIENT_SSL (0x800) only when `offerSsl`. The Off path keeps its prior behaviour (SO_TIMEOUT 30 s, OK, then the command loop).
- Ticket item 2 (Postgres scoped): `BeforeAndAfterAll` was removed. The Postgres case starts `VerifiedEmbeddedPostgres` itself and closes it in `finally`. The MySQL cases start nothing (mysql-cases-after.txt: no EmbeddedPostgres log lines, 1292 -> 691 ms).
- Ticket item 3 (always-true 127.0.0.2 checks): the two in SqlHostSeamMysqlCancelSpec (sessions.local, kills.local) and the one in SqlHostSeamCancelSpec (getInetAddress) are labelled GUARD with a correct rationale. The comments do not overclaim wildcard-bind detection. The KILL tuple is split so that `(byConnection, target)` stays a real assertion.
- AC1, the specs pass: I re-ran the four specs myself (`nice -n 19 sbt -J-Xmx3g "testOnly ...SqlTlsMysqlSpec ...SqlHostSeamCancelSpec ...SqlHostSeamMysqlCancelSpec ...SqlHostSeamSpec -- -oD"`). Result: exit 0, 28 succeeded, 0 failed, "Run completed in 6 seconds, 661 milliseconds" (scratch: .concertino/scratch/HEL-2126/skeptic-run1.txt).
- AC1, runtime did not grow. Before: 7764 / 7898 ms (baseline-before.txt, recorded at commit 4bd65b34c before the code change). After: the executor's 7509 / 7833 ms, and my own 6661 ms. No growth. The cut on the MySQL-only selection is about 0.6 s.
- AC2 (kept assertions shown red): I ran two independent mutations myself in one run and predicted the red cases in advance:
  - KILL recorded with `target + 1` (FakeMysqlServer.scala:147). Red as predicted: "send KILL QUERY ..." `List((2, 2)) was not equal to List((2, 1)) (SqlHostSeamMysqlCancelSpec.scala:96)`. This is the split real assertion. The guard line was not reached.
  - Probe never sets `plaintextResponse` (FakeMysqlServer.scala:116). Red as predicted: "insecure: send a plaintext HandshakeResponse ..." `false was not equal to true (SqlTlsMysqlSpec.scala:85)`.
  - Exactly 2 failed and 12 succeeded, with no collateral reds. I reverted both with `git checkout --`. `git status` afterwards shows only the untracked evaluation-*.md files, which were already there before my run.
- The executor's mutation evidence (a, b1, b2, c, d, e) gives a predicted and an observed red for each. I read d and e in full: d (setQueryTimeout(0)) shows that the scoped Postgres case still runs a real timeout. e (no server.close) shows that the scoped leak regex matches the fake's own tagged thread `fake-mysql-1-accept`. Together they cover the TLS probe flags, the Postgres case and the rewritten leak check. I confirmed c and the plaintext flag independently, as above.
- Nothing left running: the sbt runs were foreground and exited. I started no servers.

### Verdict: CONFIRM

### Non-blocking notes
- FakeMysqlServer.scala:20 still says each connection's LOCAL address is "the proof of which validated address it reached". After D5 relabelled the local-address assertions as guards, that wording is stale: the proof is the session and KILL ids plus the decoy. This is a one-line comment tidy for a later touch.
- In probe mode, the probe's connections are also recorded in `seen` and get session threads. That is harmless, and close() joins them.
