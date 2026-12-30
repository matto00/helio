## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed: 387733ce59615cd30d8ee8910dfd1c64e43e2807, base 7e0506f5b (origin/main, resolved live).

### What I verified (with evidence)

**Scope.** No diff to the base in `backend/src/main`, `frontend`, `schemas` or `WebhookSigningSecretBodySpec.scala`. Only tests, test support and the change folder.

**1. Weaker than main?** No case found.
- `RootLogCapture`: same level, line text and throwable chain; detached before it is read. It differs in the collection and the open form.
- `OutboundHeadersNotQuotedSpec`: I ran main's version of the spec and the new one side by side with illegal-header warnings switched on. Both go red on
  the SAME 18 tests; the new one also on its last test (`meter-d5.txt`). The four header kinds that stay green (illegal name, control
  character, Content-Length, unusual name) stay green on main too, so the digit-first markers changed nothing.
- `OAuthTokenClientSpec`: the secret and ECHO checks still run over every line; only "exactly one line" is bound to the own connector.
- `FakePgTlsServer.settle`: one accept thread in arrival order, a sentinel that sets no flag, failure on expiry. The negative checks become stronger.
- `SamePortPair`: only the port order and the address changed; the decoy checks are as before.
- `contentKeys.sorted` keeps count and duplicates. SchemaHold's client is now truly stalled at the assertion. The byte check is the same on a larger body.
- SqlRowReader: same assertions, plus a finish-wins case that is red on its mutation (`mutation-d8-m2.txt`).

**2. Leaks, with plants of my own** at other places than the executor's, hidden in the CAUSE of a throwable: `OAuthTokenClient.request` on a success
call with body authentication (no per-call capture covers it), `PinnedExchange.onResponse`, `WebhookSignedIngestService.secretOf`.
- 1.3 s late: 92 tests, exactly 3 red, the new last test of each of the three specs (`late.txt`).
- At once: all three specs red, 12 tests in total, again with all three last tests (`atonce.txt`).

**3. The CPU meter.** A temporary spec ran one hashed map of the same-hash names on the calling thread, on a thread that ends inside the window, on a
virtual thread, on the global pool, and between about 1.5 GB of garbage. Each went through both call forms that the nine users have.
All 10 were red: plain 0.97 to 1.20 (limit 0.80), excess 0.87 to 1.10 (limit 0.50). Controls: garbage only 0.07, nothing 0.00. The base stays at about
480 ms, so no fault is hidden and the bar did not move (`meter-d5.txt`).

**4. Waits.** `settle` (30 s), `abortLatch` (15 s) and `awaitLateLines` end on the event or on a fixed observation time, and the first two fail on expiry. The
hel1684 wait is a precondition before the first edit; the recording and `toEqual([])` are untouched. `awaitLateLines` adds at most 1.5 s to a
spec. The 2 s deadline in D8 needs ten instant rows to stall 2 s before it can fail, and it then says so. No retry anywhere.

**Unmodified code.** The ten fixed backend specs (S3 and GCS split), `SqlConnectorRebindingSpec` and `WideRowConsumersSameHashSpec`, one session: 12 suites, 179 passed, 0
failed, exit 0. R2 excess 0.02.
The full suite's log agrees with the claim: 16,987 passed, 2 failed, both titles in `AuthorizationCodeTokensSpec`.

**Acceptance criteria.** AC1: a `red-*.txt` with the raw failure exists for each of the eleven (titles read). AC2: above. AC3: `mutation-*`/`leak-*` titles read,
each red on the named test, plus my own. AC4: `repeats.md`, browser 20 and 25 passed. AC5: product faults reported, product untouched.
`WebhookSigningSecretBodySpec` is not fixed, by the driver's word; that is an open item for the PR, not a finding.

UI: no product UI change, so no visual review.

Probes reverted (`git status` shows only the uncommitted report files). No process of mine is left.

### Verdict: CONFIRM

### Non-blocking notes
- `OutboundHeadersNotQuotedSpec`, "cannot be read at all": what the console prints is checked for 300 ms after each call only. A later printed quote is
  not seen. On main it could be caught only by luck, by the next test's shared marker. The design says that this group is outside the late check; the PR should say it too.
- When a `WebhookSigningSecretSpec` log check fails, ScalaTest prints the whole ALL-level capture (tens of thousands of lines). Asserting on a count, or on the matching lines'
  logger names, would make a red run readable.
- `SqlTlsMysqlSpec` lines 67 and 91 read `FakeMysqlServer.tlsCompleted` right after the client is done, the pattern that D7 fixed for Postgres. I did not test it.
- PR text: ten of eleven, D6, the uncovered late answer of hel1684 (against the spec), the two other `SqlRowReaderSpec` tests, and the two failures of the full suite.
