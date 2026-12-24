## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at 64907848335306dd1e8e8c8b78570093a48bb73d, with the change directory untracked and nothing implemented.

The three round-1 requests are fixed in the artifacts. The approach stays sound. Three gaps remain: one existing spec that the
design makes red without saying so, one wrong "harmless" claim about shared lanes, and one release rule that, read as written,
frees the body reservation too early. All three are text-sized fixes to design.md and tasks.md.

### What I verified (with evidence)

Probe: a standalone program on the build's pekko 1.1.3 / pekko-http 1.1.0 jars, with a D1/D3 lane (one connection, kill switch,
aborted mark checked at materialization). Run twice, same result. Durable copies (under
`/home/matt/Development/helio/.concertino/runs/HEL-2253/evidence/.concertino/scratch/HEL-2253/skeptic-design-2/`): `Probe2.scala`,
`run1.txt`. The second run is `run2.txt` in `.concertino/scratch/HEL-2253/skeptic-design-2/`.

- **`ConnectionTestLateBodySpec` cannot stay green (request 1).** Its server answers at 600 ms, the test deadline is 200 ms, and it
  asserts that the server-side endless body stream *ends* within 4 s. With the connection aborted at 200 ms, the body stream is
  never started, so its end is never seen. First line is the positive control (today's behaviour):
  ```
  RESULT late-body abortAtDeadline=false handlerRan=true bodyStreamEndedWithin4s=true
  RESULT late-body abortAtDeadline=true handlerRan=true bodyStreamEndedWithin4s=false
  RESULT late-body abortAtDeadline=true handlerRan=true bodyStreamEndedWithin4s=false
  ```
- **A lane used for two hosts is not harmless (request 2).** One lane: a good GET to host a, then a POST to host b on the same
  address, whose port refuses. No abort is involved:
  ```
  RESULT failed-POST on shared lane: failure at 6 ms (Some(StreamTcpException)), lane connections still open=1
  RESULT all lane connections terminated at 4510 ms
  ```
- **Budget race (D3, D6):** checked in `RestPagedFetch`. An exchange deadline that fires just before the 120 s timer still ends as the
  budget error: `case Left(_) if overdue`, and the exchange cannot fire before `deadlineAt`.
- **D4 unpaged total:** `RestRetrier` caps retry and throttle waits together at `maxWaitSeconds`, so 60 s always remain for requests.
  `timeLeft` is already a parameter (`None` for unpaged today), so the change has a seam. The only unpaged messages that change are ones
  that were unreachable before.
- **D5 waits:** `DefaultReadPools.acquireTimeout` is 30 s and `waitBound` caps every wait with it, so separating the times is possible
  without changing the waits.
- **BigQuery:** `withReader` answers at 30 s, `finish` leaves in-flight page holds alone, and `ended` maps a late failure to the timeout
  message. An aborted exchange fits.
- **`PinnedPoolReuseSpec`:** uses only `fetchUrl` and the driver, never `settingsFor`, so the registry can change shape. Its "one connection
  per address while the resolver alternates" case is met by the most-recently-used rule per address.
- **Spec deltas:** consistent with the main specs I read (`outbound-egress-guard` reuse, `source-read-limits`,
  `rest-source-rate-limit`, paging budget and probe). The egress guard, blocked ranges, HEL-1997 and migrations stay out of scope.
  AC1 to AC5 are each covered by a task.

### Stated selection criterion
"Copying that would break the reuse requirement and drop the pool's connection retries. Instead `PinnedPoolSettingsCache`
becomes a per-ActorSystem registry of lanes, still keyed by validated `InetAddress`." Rejected: "a pool per read (breaks reuse across
reads, HEL-1254's churn again); marking requests in the shared pool (the transport sits below TLS and cannot see which request a
connection carries)."

### Prior change requests
- skeptic-design-1.md #1: "**D3 and `specs/outbound-egress-guard`: an aborted lane must not open another connection.** Remove "although no
  connection can open" from D3. It is false, and as designed the change breaks its own requirement ("no retry SHALL open another") on every
  aborted GET that has not had its headers. State the mechanism: the lane is marked aborted before its switch is thrown, and its transport
  refuses each new connection once marked, decided when the flow is **materialized**, not in the body of `connectTo` (called once per pool).
  The "every connection has terminated" watch must likewise count per materialization. Add a test that counts the server's accepts for longer
  than the pool's back-off (about 3 s) after a GET's deadline, and expects no more than before the abort. Add the matching P2 mutation
  (refusal removed, or moved into `connectTo`). The planned "server saw the close" assertion passes with this defect."
  - Remove the false claim: RESOLVED (the phrase is gone from D3).
  - State the mechanism: RESOLVED (D3 "Abort", C4, task 1.4).
  - Watch per materialization: RESOLVED (D3 "`ended`": "watched per materialization").
  - Accept-count test: RESOLVED (P1 last sentence, 5 s; task 2.2). The back-off measured in round 1 ended under 3 s.
  - Mutation: RESOLVED (P2: "the aborted mark removed, or checked in the body of `connectTo`").
- skeptic-design-1.md #2: "**D1, D3 and Risks bullet 1: a lane whose body was cancelled must not be handed out as idle.** Give a lane back only
  after its body was read to the end. After a cancelled entity, any error-body prefix read that cancels, an over-limit body, or an abort, drop
  the lane (or give it back only once its connection has terminated, which the D3 watch can report). Correct the Risks text. Task 2.2's
  "endless 429 body" test must send an **immediate, repeated POST** to the same address after the cancelled answer; a GET is retried by the
  pool and hides the failure, and one single POST can pass by luck. Add the P2 mutation "lane given back after a cancel"."
  - Give-back rule: RESOLVED (D1 "Give back only after a body read to its end", C4, spec delta sentence and scenario).
  - Risks text: RESOLVED ("Less reuse after error answers").
  - Repeated immediate POST test: RESOLVED (task 2.3).
  - Mutation: RESOLVED (P2).
- skeptic-design-1.md #3: "**D3: say what the caller gets when an aborted exchange never ends.** D3 says the returned future completes only on
  the end and that after 5 s "capacity stays held", but not whether the caller is answered. Read literally, a single read, a connection test
  (answered by its 15 s timer today) and `fetchUrl` would hang without end, against AC2. Holding capacity does not need the caller to wait: D6
  already separates the two for paged reads. State one rule for the other paths (recommended: answer the curated error at that 5 s mark, keep the
  slot, reservation and permit until the real end) and test it." — RESOLVED (D3 "`answer`" and "`ended`", spec scenario "An aborted request that
  does not end", task 2.5, P2 "no answer at the 5 s mark").

### Criterion drift
Unchanged: same criterion, same rejected alternatives. The give-back and aborted-mark rules are additions under it.

### Verdict: REFUTE

### Change Requests

1. **Proof plan P3 and tasks: decide what happens to `ConnectionTestLateBodySpec`.** The design makes this existing spec red (measured above),
   but the plan never names it, P3 calls such an edit "a finding to report", and task 2.7 expects the full suite green. Say in the proof plan
   that this spec's premise (a response arriving after the deadline) goes away because the connection is now closed at the deadline. Name the
   replacement: keep the message assertion, and assert on a `StallingServer` that the server sees the connection close shortly after the
   200 ms deadline, which is stronger than the cancel it checks today. Add a task for it. It must not be deleted or loosened quietly. A
   response that turns up late is still possible in a small race and D3 cancels it; if that branch is kept, say how it is covered.
2. **D1 and D3: dropping a lane must close it, and the deadline must stay armed until `ended`.** D1 says a lane used for two hosts of one address
   is "harmless"; it is not. When a request fails before its headers with no abort, D3 completes `ended`, and so `answer`, only when "every
   connection the lane opened has terminated". That includes an idle keep-alive connection to the other host (or the other port), so the caller
   got a refused connection in 6 ms but would be answered at 4.5 s, with the slot, reservation or permit held meanwhile. State that dropping a
   lane for any reason marks it and throws its switch (`GuardedObjectFetch` already shuts its switch on every end), so nothing waits for an idle
   timeout. State also that the timer and the 5 s mark are cancelled only when `ended` completes, not when `singleRequest` fails: as written,
   the 5 s answer covers only "an aborted exchange", so an exchange that failed without an abort has no stated bound. Remove "harmless" and add
   a test: a lane reused for a second host whose port refuses answers promptly with its capacity free.
3. **D6: the body reservation must not be released merely because the exchange ended.** D6 says "a page's slot and body reservation when its
   exchange has ended", and D3 ends the exchange once the body is in, before the parse reservation is taken. Built as written, up to 8 MiB sits
   in heap covered by no pool while the page waits for the parse pool. This breaks `source-read-limits` ("when the work they cover (buffering,
   parsing, extracting rows) ends") and `DefaultReadLeakSpec` ("page two's body and slot are held while it waits for the parse pool"). Say that
   the release points stay as they are today (`toParse` granted, or the page's outcome known) and that the exchange having ended is one more
   condition, never a replacement.

### Non-blocking notes
- A connection test whose abort does not end is answered at 15 + 5 = 20 s, the same moment as the server's 20 s timeout. A test holds no
  capacity, so it could answer at its deadline and never wait. If the 5 s wait stays, a shorter mark for tests keeps the message.
- D7's default blocking-IO pool has 16 threads. A user whose hosts resolve slowly can still delay other users' lookups; the risk is disclosed and is
  better than today. Record the thread count in the README or `outbound-clients.md`.
- P3 could also name `RestPagingEarlyStopSpec`, `ConnectionTestFailureWireSpec`, `DataSourceRoutesConnectionTestErrorsSpec`, `LargeReadGateSpec` and
  `CsvUrlFetchSpec`, which exercise the changed code.
