## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 05557c0cc161200ab7b70f9e585b07f9b0d163f3 (base ac5ad0d1bd5c546188b194da60dcbf9ce9b51b4b, live-resolved).

### Phase 1: Spec Review — PASS
- AC1 (specs keep passing, runtime not grown, before/after reported): baseline-before.txt (2 runs, 7764/7898 ms) vs
  after.txt (2 runs, 7509/7833 ms), per-suite sums and noise margin stated (C2 honoured). My own run: 28/28 green,
  6844 ms total, consistent with "no growth".
- AC2 (every kept real assertion shown red under a mutation): mutations (a), (b1), (b2), (c), (d), (e) each name the
  predicted and observed red case (C1 honoured). The always-true 127.0.0.2 checks are kept as labelled GUARDs (D5), with
  wording that does not over-claim (explicitly says it would NOT catch a wildcard bind).
- Item 1 (fold FakeMysqlTlsServer into FakeMysqlServer): done; FakeMysqlTlsServer.scala deleted, no remaining reference
  (`git grep FakeMysqlTlsServer` empty). Item 2 (Postgres scoped to its case): done with try/finally (D4);
  mysql-cases-after.txt shows no EmbeddedPostgres log line. Item 3: done (D5), KILL tuple split so `(byConnection, target)`
  stays real (mutation c red at SqlHostSeamMysqlCancelSpec.scala:95).
- D1-D6 all implemented as designed; D3 scoped leak regex proven to match the fake's own tag (mutation e lists
  `fake-mysql-1-accept`).
- No production code change; SqlConnectorDriver.scala untouched (397 lines). All tasks [x] and match the diff.
- Executor deviations judged: (1) baseline run 2 read through grep: disclosed, run 1 unfiltered, totals corroborate -
  acceptable. (2) FakeMysqlServer.scala 254 lines (soft-budget warning at 250): within design's ~300 budget and far below
  the binding ~400 split line; the file was 192 before, so CONTRIBUTING rule 1 does not require a split - acceptable.
  (3) Mutation (a) stack line truncated: I re-ran it; the positive control fails at SqlTlsMysqlSpec.scala:66
  (`ex should not be a[SqlTlsRefusedException]`) and the insecure case at :91, 6 green / 2 red, exactly as predicted.

### Phase 2: Code Review — FAIL
Gates (fresh, by me, in WORKTREE_PATH):
- `nice -n 19 sbt -J-Xmx3g "testOnly ...SqlTlsMysqlSpec ...SqlHostSeamCancelSpec ...SqlHostSeamMysqlCancelSpec ...SqlHostSeamSpec -- -oD"`:
  Tests: succeeded 28, failed 0; Run completed in 6 s 844 ms.
- Mutation spot-check (a) re-applied (`greeting(id, probe.offerSsl)` -> `greeting(id, false)`): red as predicted (2 of 8,
  lines 66 and 91); reverted with `git checkout --`, worktree clean afterwards.
- `npm run check:scala-quality`: clean (only the soft-budget warning for FakeMysqlServer.scala among 386 repo-wide).
- No frontend files changed; frontend gates N/A.

Issues:
1. Drive-by formatting corruption: `backend/src/test/scala/com/helio/testsupport/FakeMysqlServer.scala:194` reads
   `private val KillPattern  ="""(?i)KILL\s+QUERY\s+(\d+)""".r` - the diff removed the space after `=` on a line it had no
   reason to touch (base had `KillPattern  = """...`, aligned with `AliasPattern = """` on the next line). Unintended edit
   in a tidy ticket; owner rule: formatting findings are fixed in the PR that causes them.

Otherwise: DRY improved (one greeting/packet framing), names clear, error handling preserved (SSLException is an
IOException, so the narrower `catch IOException` still covers the probe's TLS failures), no dead code, imports at top of
file, no inline FQNs. Per-connection threads instead of serial accept: Connector/J opens one connection per connect and no
TLS case reads the connection id; all 8 TLS cases green and no +2 s join stall visible in per-test times.

### Phase 3: UI Review — N/A
No UI-affecting files changed (backend test code and openspec change artifacts only; no `openspec/specs/**`).

### Overall: FAIL

### Change Requests
1. `backend/src/test/scala/com/helio/testsupport/FakeMysqlServer.scala:194`: restore the space so the line reads exactly
   `  private val KillPattern  = """(?i)KILL\s+QUERY\s+(\d+)""".r` (as on base ac5ad0d1b). No other change needed;
   re-run the four specs once after.

### Non-blocking Suggestions
- `serveCommands` was split out of `commandLoop` only so mutation (b2) could call it (mutation-b2 evidence says so); it
  has one caller. Inlining it back is optional; keeping it is harmless.
- Design's accepted residual (a fake closed by `pair()` on a decoy-bind retry is outside the scoped leak check) should
  appear in the final report as stated in D3.
