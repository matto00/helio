## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 9004b57f4b12d9a83744a71c47d49498ebb20d67. There is no code yet, and the change directory is untracked.

### What I verified (with evidence)

- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=task/bound-instance-source-read-heap/HEL-1987`.
- **Round-2 CR1 (proposal out of date): resolved.** What Changes now describes:
  - up-front claims by loader unit, with the claim as the only waiting acquisition;
  - non-waiting growth with an immediate busy refusal;
  - the file/dataset pre-read;
  - the secondary held until its step completes;
  - the two refusal paths, the fairness rule and the D9 modes.
  It no longer mentions the chunked top-up. It agrees with D1, D2 and D4.
- **Round-2 CR2 (file/dataset roots contribute 0): resolved, and the fix can be built.**
  - `EngineSourceLoadOps.loadRowsWithStats` (EngineSourceLoadOps.scala:24-109) gets its raw input in a separate step before it parses:
    - CSV: `urlFetch`/`fileSystem.read`, then `csvRowsWithinLimits` (EngineFileParseOps.scala:87);
    - text and PDF: the same shape;
    - dataset: `readDatasetRows`, then `parseStaticRows`.
  - So the file can be split into `preRead` and parse. It is 196 lines, well under 400.
  - `InProcessExecutionBackend.execute` (lines 52-65) is a plain for-comprehension, so a pre-read, a group claim and then the `Future.sequence` fit in front of `executeTree`.
  - D4 charges the pre-read roots against the group first, so the result does not depend on completion order. Tasks 2.5 and 4.2 ("make file/dataset roots contribute 0") cover it.
- **Round-2 CR3a (default-cap concurrency ceiling): resolved.** D9 (i-b) gives PostgreSQL 32 + 3.9 = 36 MiB (about 7 per instance) and MySQL 8 + 3.9 = 12 MiB (about 21). D6 (h) covers it with a scaled pool and a slow-holder variant. This matches `SqlReadCaps.driverReserve`.
- **Round-2 CR3b (starvation): named, and a fairness option was added to D5. It is not resolved as written (CR 1 below).**
- **Round-2 CR4 (meaning of D7 rule 1): resolved.**
  - Rule 1 is now the unit's concurrent in-flight peak, including driver reserves. For workload (c), 324 MB against about 260 MB of kept rows.
  - The rule-1/rule-2 conflict is stated in advance (66 MB left against about 130 MB of idle heap), with options A-D.
  - Task 1.6 has the executor list the numbers without choosing, then stop for the owner ruling. That hand-off is well defined.
- **Round-2 notes:**
  - the per-node `ctx.copy` mechanism for the secondary hold is now in D4;
  - the CSV/text/PDF/dataset pre-read residuals are in D8;
  - D5 now says which deadline bounds a claim wait;
  - a grow larger than the capacity is now the busy refusal, not the `require` exception (D5, task 2.1).
- **Fairness option and HEL-1961.**
  - `WeightedReadPool` (DefaultReadPools.scala:24-73) is built by `DefaultReadPools` with `new WeightedReadPool(bytes)`.
  - A constructor option that defaults to off leaves HEL-1961's pools unchanged.
  - C1 still holds: waiters hold nothing, and grows bypass the queue (`maxWait = 0` takes the synchronous `drop()` branch at line 40 when the grow does not fit, so the grow is decided at once).
- **D5's "sequential waits" statement.** It is accurate: `runGuarded` starts the SQL deadline inside `SqlRowReader.read` (SqlRowReader.scala:46), after the connection is acquired. But the "worst case 60 s" leaves out connection acquisition between the claim and the read (see notes).
- **HTTP request timeout.**
  - `HttpServer.scala:12` binds with `newServerAt(host, port).bind(routes)` and no settings override.
  - `application.conf` sets no `pekko.http.server.request-timeout`.
  - The `reference.conf` in pekko-http-core 1.1.0 has `request-timeout = 20 s` (line 51, read from the coursier jar).
  - So every synchronous source-reading route answers by 20 s. That leads to CR 2.

### Verdict: REFUTE

The round-2 change requests are substantively resolved. Two new defects remain:

- The fairness rule that mitigates starvation does not work against the pool's existing release path, and the spec contradicts it.
- The 30 s claim wait is longer than the server's 20 s request timeout, so on every synchronous route the curated busy refusal the AC requires can never reach the client.

Both are text-level fixes to the plan.

### Change Requests

1. **D5's fairness rule does not stop starvation as written, and the spec scenario contradicts it.**
   - D5 says only that once the oldest waiter is past `SourceRowsFairnessMillis`, a NEW claim "queues behind it". But `WeightedReadPool.release` (DefaultReadPools.scala:50-61) walks every waiter in arrival order and grants each one that fits, skipping a head that does not fit.
   - So a small claim that "queued behind" an aged whole-pool group claim is still granted on the next release, ahead of the head. A steady trickle of small claims keeps the pool from emptying, exactly as before. Fairness that changes only `acquire` is a no-op against round-2 CR3b.
   - The test plan cannot tell the two readings apart:
     - task 2.1 checks only that the new claim "queues behind it" (not granted at acquire time);
     - mutation 4.2 ("turn fairness off") passes either way.
   - Required:
     - D5 must state that, in fairness mode, `release` stops handing capacity at the first aged waiter that does not fit. Nothing queued after it is granted until it is granted or leaves. Say whether waiters that arrived before the head aged are also held.
     - Task 2.1 must assert that the queued small claim is still not granted after a release that frees less than the head needs, and is granted only after the head.
     - Add a 4.2 mutation: fairness checked in `acquire` only, `release` unchanged. It must turn 2.1 red.
     - Fix the spec scenario "A small read is not queued behind a large one". It currently says a small claim is granted at once whenever a large one waits, which contradicts the requirement text's fairness clause. Add "while the large claim has waited less than the fairness threshold", and add a scenario for the aged case.

2. **The 30 s claim wait is longer than the 20 s HTTP request timeout, so the curated busy refusal cannot reach a client on a synchronous route.**
   - Pekko's `request-timeout` is the default 20 s; there is no override in `application.conf` or `HttpServer.scala`. The routes affected are:
     - the sample;
     - source preview, refresh and infer;
     - analyze-proposal;
     - the dry run;
     - step and Output preview;
     - the synchronous run, hook trigger and proposal-apply routes.
   - On those routes, a claim still waiting past 20 s is answered by Pekko's generic timeout 503:
     - no `Retry-After`;
     - not the curated message;
     - not the "503 + Retry-After + the busy message naming the pool's limit" that the AC, the MODIFIED requirement and its new scenario require.
   - The server-side future keeps waiting. It may then be admitted and read rows for a response nobody receives, which holds pool capacity and adds to the contention.
   - The same holds for the slow-SQL path (claim wait plus a 30 s read deadline), and for a run's group wait plus its root reads.
   - HEL-1961's 30 s REST pool waits already have this latent gap. This design newly puts SQL, CSV and dataset reads, and every run root, behind a 30 s wait.
   - Task 2.6's route specs will pass with an injected short wait, while production behaves differently. That is evidence-shaped non-evidence.
   - Required:
     - State in D5 how a waiting claim relates to the 20 s server timeout on synchronous routes. Options include:
       - a shorter wait for request-bound units, kept below 20 s;
       - a wait bound passed by the caller;
       - an explicit, owner-ruled acceptance that synchronous routes may answer Pekko's generic 503 at 20 s.
     - Add the resulting failure mode to D9 for the owner ruling.
     - Add to 2.6, or to D6's workloads, one case that runs at the real route timeout. It should show what a client actually receives when the pool stays full.
     - Do not change `api/ApiRoutesServiceWiring.scala` or `TopLevelErrorHandlers.scala`. If the fix needs them, park and report as the ticket brief says.

3. **The dataset claim estimate has no defined formula or coefficient.**
   - D2 says a dataset load's claim is "the dataset rows' estimate". But `readDatasetRows` (DataSourceRowOps.scala:248-262) returns an already-parsed `JsObject` (columns plus a `JsArray` of parsed rows).
   - Task 1.6 fits four coefficients (`SourceRowsClaimBytesPerSqlRow`, `SourceRowsClaimBytesPerRestRow`, `restRowBytes`, `SourceRowsBytesFactor`). None of them is for datasets.
   - An implementer could:
     - re-serialise the object;
     - multiply the row count by a constant;
     - reuse `restRowBytes` over the `JsArray`.
   - Required: name the estimate in D2, for example `restRowBytes` applied to the pre-read `JsArray`, or a measured per-row dataset coefficient. Add it to task 1.6's fitted list and to `SourceReadLimits` in 3.1.

### Non-blocking notes

- **The spec's "never fails at once for lack of capacity" for CSV/text/PDF/dataset** is too strong. D9 (iii) says a load, or a run's file roots, whose estimate passes the pool capacity fails at once even when alone. Also say whether a standalone file load's claim is capped at the capacity as SQL's is. Uncapped, `WeightedReadPool.acquire`'s `require` would throw. Add the clause "unless its estimate alone exceeds the pool's capacity".
- **D5 "worst case 60 s"** for a standalone SQL read leaves out connection acquisition between the claim and the deadline start:
  - a direct `DriverManager.getConnection` (SqlConnectorDriver.scala:156) for unpooled and MySQL reads;
  - `SqlPooledAccess.withConnection` for pooled PostgreSQL.
  Say "60 s plus connection acquisition", or cite the bound on that step.
- **Capped-group sub-ledger semantics** (D4): when the uncapped sum passes the capacity, SQL and REST roots charge their real in-flight estimates against what the file roots leave. Say plainly that the outcome for those roots still depends on completion order on an idle pool (rule 1 territory, D7 already says so), so 2.5's "succeeds deterministically" is read only as the file-root part.
- **Abandoned request-bound waits:** whatever CR 2 resolves, consider cancelling a unit's waiting claim when the HTTP request is abandoned. `Acquisition.cancel` exists (DefaultReadPools.scala:13). That way a timed-out request does not later hold capacity.
- The test and mutation plan is otherwise sound. Task 1.6's stop is well defined, with options A-D and the D9 (i-a)-(v) list.
