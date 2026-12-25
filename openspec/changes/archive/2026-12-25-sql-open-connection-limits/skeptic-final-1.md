## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed at `d0db60a82d3f479b7b5ec4affd667a11a7ed6ec0` against `d398d6561` (origin/main, resolved live). My runs are in
`.concertino/runs/HEL-2264/evidence/skeptic1/` in the main checkout.

### What I verified (with evidence)

**Acceptance criteria, traced in the code**

- AC1: every call on an open source connection other than the query sits in a step: `SqlClaimedRead.queryRows` (setup), `SqlRowReader`
  (both closes), `SqlConnectorDriver.readOn` (rollback, close), `SqlPooledAccess.readyToBorrow` and `giveBack`, `SqlDriverCall.close`
  (sweep, eviction, shutdown, discard) and `SqlConnectionProbe`. `DriverManager` and `setQueryTimeout` have no other use for
  sources in `backend/src/main`. An expired setup poisons the connection, an expired return reset is never given back.
- AC2: the close step runs after the FINISHED compare-and-set and `cleanup` never throws for an expiry, so the rows stand.
- AC3: `readyToBorrow` turns an expiry into `false`, and the opener then runs under the same deadline.
- AC4: one `SqlConnectDeadline` covers connect, query and cleanup; the probe sets no driver timeout.
- AC5: `SqlRowReader.read` is outside every step; its own deadline, states and messages are unchanged.

**Races and capacity.** `step` settles by one compare-and-set, runs the body on the calling thread and returns only when the body has, so
neither thread nor claim is released by the timer. Nested closes have their own state, and a second `kill` is harmless.

**Egress (C1).** The factory diff changes only which holder receives the socket; addresses, port check, predicate and refusals are
unchanged. `loginTimeout=0` stays. No existing spec file is edited. The cancel session shares the original `PropertySet`
(driver source, `CancelQueryTaskImpl` line 95), so the login step finds the cancel's limit.

**My probes** (temporary specs, removed; copies kept beside the output)

| Probe | Result |
| --- | --- |
| 80 connections opened and closed, both dialects | map 81 entries before GC, 1 after (the one still held, its own limit kept); timer queue 0 |
| 3 threads, 180 pooled reads per step limit, limits 0.3 to 6 ms, so that steps end close to their timer | two runs, 8 and 11 reads failed with the curated text, every other read got its own row; every connection still open was idle in the pool and answered `SELECT 1`; claim 0 |
| mysql silent at each setup statement, the rollback and the quit | each ended at the limit, connection closed, claim 0; rows kept for the last two |
| Read deadline against the driver's own cancel, 16 reads per dialect in two runs | the race occurred once (postgresql, 2 connections): 1.7 s = 1 s deadline + 0.7 s cancel limit, as the spec says; all others at the deadline |
| 3 stuck connections beside 3 healthy ones, 200 steps each | only the stuck ones ended |
| mysql over TLS, rollback silent | step ended at 508 ms for a 500 ms limit, socket closed |

The TLS probe failed in its first two runs (`probe1.txt`, `probe2.txt`) through my mistake: autocommit was still on, so the driver
refused the rollback locally and sent nothing. Corrected in `probe-tls.txt`, it passes.

**Existing and new specs**, unedited, my run (`sql-specs.txt`): 43 suites, 554 passed, 0 failed, 2 canceled (gated), egress guard specs
and the five new specs included.

**Other evidence, read as claims.** `red.txt` holds 15 failures of 15. The seven full-suite shards read `exit=0` with 0 failed; they
predate the last commit, whose production change only clamps two time values at zero, and my run covers both files.
The lane backend log (`p6.txt`) shows the test ending at 10 s, rows kept after a silent rollback and return reset, and a silent idle
connection replaced after 5 s.

**Text (C7).** Commit messages, README, spec delta, comments and reports describe added limits in neutral words. Files stay under 400 lines.
The MODIFIED requirement keeps every existing scenario.

### Verdict: CONFIRM

### Non-blocking notes

- The PR text should carry the two behaviour notes of `changed-files.md` (setup or rollback over 10 s; the borrow reset's time counts in
  the limit for opening).
- `SqlOpenConnection.step` drops the driver's exception when a step expires. That keeps logs value-free, but its class name could
  help diagnosis. MINOR, no action needed here.
