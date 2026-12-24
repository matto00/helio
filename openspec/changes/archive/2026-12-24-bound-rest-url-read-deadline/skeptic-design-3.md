## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at 64907848335306dd1e8e8c8b78570093a48bb73d, with the change directory untracked and nothing implemented.

All round-1 and round-2 requests are resolved in the artifacts. I found no new blocking defect in the revision.

### What I verified (with evidence)

Probe on the build's pekko 1.1.3 / pekko-http 1.1.0 jars, run twice with the same result. Durable copies under
`/home/matt/Development/helio/.concertino/runs/HEL-2253/evidence/.concertino/scratch/HEL-2253/skeptic-design-3/`: `Probe3.scala`, `run1.txt`.

- **"A lane is given back only after a body read to its end" (D1) is a safe rule.** Earlier rounds measured it only against a
  keep-alive server. I tried servers that close after their answer, where the slot could look idle on a dying connection: 300
  immediate POSTs each for `Connection: close`, close-delimited, and HTTP/1.0 with and without a length, on a 1-connection lane and on
  today's 16. All 300 succeeded in every case, for example:
  ```
  RESULT full-read POST [close-delimited, no header] maxConnections=1 gap=0ms: ok=300 failed=Map() accepted=300
  RESULT full-read POST [HTTP/1.0, length, no header] maxConnections=1 gap=0ms: ok=300 failed=Map() accepted=300
  ```
  Control: the same harness shape reported 109 of 300 failures for a cancelled body in round 1.
- **The switch must be thrown with `abort`.** A clean `shutdown` turns a cut close-delimited body into a short success (note 1):
  ```
  RESULT close-delimited body cut by abort: Failure(java.lang.Exception: deadline)
  RESULT close-delimited body cut by shutdown: Success(3)
  ```
- **P3 specs against the revised design**, read for the kind of clash round 2 found:
  - `DefaultReadDriverSpec` "keep a mid-read body's capacity held after the paging deadline": its clock runs 29 s behind, so with the exchange
    timeout taken from `timeLeft` (D4) the abort is at 30 s and the body is still held when the 1 s timer answers. Green, if built as D4 says (note 2).
  - `DefaultReadLeakSpec` (probe outliving the fetch, parse-pool waiter), `DefaultReadExtractionSpec`, `RestPagedFetchDeadlineSpec`, `RestPagingEarlyStopSpec`:
    consistent with D6's "one more condition, never a replacement".
  - `ConnectionTestFailureWireSpec` "discard a response that arrives later": asserts the message and one log line only; both still hold.
  - `RestRetrySpec` and the specs that build `RestPagedFetch` by hand pass a 4-argument issue function. No signature change is forced:
    `ReadReservations.waitBound` already caps every wait at the pool's 30 s, so the time function can carry min(60 s, time left).
  - `PinnedPoolReuseSpec` asserts reuse, routing and one connection per address, never the 16 cap.
- **D3, D6 against the code.** `LargeReadGate.withPermit` releases on the answer, `RestPagedFetch.onDeadline` answers while `loop` can be inside `issue`, and an
  opt-in read has `ReadReservations.Off`: D6 names the real defect. `PageHold.toParse` releases slot and body only on a grant, as D6 now says.
- **D4.** `RestRetrier` caps retry and throttle waits together at `maxWaitSeconds`, so 60 s remain for requests. The connection-test exception
  keeps the "did not respond" message under the server's 20 s limit.
- **Spec deltas** do not contradict the main specs for egress guard, read limits, rate limit, paging budget and probe, or the 15 s connection test.
- **Scope.** The guard, `isBlockedAddress`, HEL-1997's timeout and migrations are untouched; HEL-2239's files are not in the impact list. AC1 to AC5 each
  have tasks (AC1 1.4-1.9; AC2 1.4, 1.6-1.10; AC3 1.10, 2.5; AC4 1.1, 2.1; AC5 2.10).

### Stated selection criterion
"Copying that would break the reuse requirement and drop the pool's connection retries. Instead `PinnedPoolSettingsCache`
becomes a per-ActorSystem registry of lanes, still keyed by validated `InetAddress`." Rejected: "a pool per read (breaks reuse across
reads, HEL-1254's churn again); marking requests in the shared pool (the transport sits below TLS and cannot see which request a
connection carries)."

### Prior change requests
- skeptic-design-1.md #1: "**D3 and `specs/outbound-egress-guard`: an aborted lane must not open another connection.** Remove "although no connection can open"
  from D3. It is false, and as designed the change breaks its own requirement ("no retry SHALL open another") on every aborted GET that
  has not had its headers. State the mechanism: the lane is marked aborted before its switch is thrown, and its transport refuses each
  new connection once marked, decided when the flow is **materialized**, not in the body of `connectTo` (called once per pool). The
  "every connection has terminated" watch must likewise count per materialization. Add a test that counts the server's accepts for
  longer than the pool's back-off (about 3 s) after a GET's deadline, and expects no more than before the abort. Add the matching P2
  mutation (refusal removed, or moved into `connectTo`). The planned "server saw the close" assertion passes with this defect."
  - False claim removed: RESOLVED (phrase absent). Mechanism: RESOLVED (D3 "Abort", C4, task 1.4). Watch per materialization: RESOLVED (D3 "`ended`").
  - Accept-count test: RESOLVED (P1 last sentence, 5 s; task 2.2). Mutation: RESOLVED (P2, second item).
- skeptic-design-1.md #2: "**D1, D3 and Risks bullet 1: a lane whose body was cancelled must not be handed out as idle.** Give a lane back only after its body was
  read to the end. After a cancelled entity, any error-body prefix read that cancels, an over-limit body, or an abort, drop the lane (or
  give it back only once its connection has terminated, which the D3 watch can report). Correct the Risks text. Task 2.2's
  "endless 429 body" test must send an **immediate, repeated POST** to the same address after the cancelled answer; a GET is retried by
  the pool and hides the failure, and one single POST can pass by luck. Add the P2 mutation "lane given back after a cancel"."
  - Rule: RESOLVED (D1 "Give back only after a body read to its end", C4, egress delta). Risks text: RESOLVED ("Less reuse after error answers").
  - Repeated POST test: RESOLVED (task 2.3). Mutation: RESOLVED (P2).
- skeptic-design-1.md #3: "**D3: say what the caller gets when an aborted exchange never ends.** D3 says the returned future completes only on the end and that
  after 5 s "capacity stays held", but not whether the caller is answered. Read literally, a single read, a connection test (answered by
  its 15 s timer today) and `fetchUrl` would hang without end, against AC2. Holding capacity does not need the caller to wait: D6 already
  separates the two for paged reads. State one rule for the other paths (recommended: answer the curated error at that 5 s mark, keep the
  slot, reservation and permit until the real end) and test it."
  - Rule: RESOLVED (D3 "`answer`"). Test: RESOLVED (task 2.5, P2 "no answer at the 5 s mark").
- skeptic-design-2.md #1: "**Proof plan P3 and tasks: decide what happens to `ConnectionTestLateBodySpec`.** The design makes this existing spec red (measured above),
  but the plan never names it, P3 calls such an edit "a finding to report", and task 2.7 expects the full suite green. Say in the proof plan
  that this spec's premise (a response arriving after the deadline) goes away because the connection is now closed at the deadline. Name the
  replacement: keep the message assertion, and assert on a `StallingServer` that the server sees the connection close shortly after the
  200 ms deadline, which is stronger than the cancel it checks today. Add a task for it. It must not be deleted or loosened quietly. A
  response that turns up late is still possible in a small race and D3 cancels it; if that branch is kept, say how it is covered."
  - Premise stated, replacement named: RESOLVED (P4). Task: RESOLVED (2.7). Late-response branch: RESOLVED (P4 last sentence, a `PinnedExchange` unit test).
- skeptic-design-2.md #2: "**D1 and D3: dropping a lane must close it, and the deadline must stay armed until `ended`.** D1 says a lane used for two hosts of one address
  is "harmless"; it is not. When a request fails before its headers with no abort, D3 completes `ended`, and so `answer`, only when "every
  connection the lane opened has terminated". That includes an idle keep-alive connection to the other host (or the other port), so the caller
  got a refused connection in 6 ms but would be answered at 4.5 s, with the slot, reservation or permit held meanwhile. State that dropping a
  lane for any reason marks it and throws its switch (`GuardedObjectFetch` already shuts its switch on every end), so nothing waits for an idle
  timeout. State also that the timer and the 5 s mark are cancelled only when `ended` completes, not when `singleRequest` fails: as written,
  the 5 s answer covers only "an aborted exchange", so an exchange that failed without an abort has no stated bound. Remove "harmless" and add
  a test: a lane reused for a second host whose port refuses answers promptly with its capacity free."
  - Drop marks and throws the switch: RESOLVED (D1 "Dropping a lane, for any reason"). Timers: RESOLVED (D3 "`answer`", last sentence, and "aborted or failed").
  - "harmless" removed: RESOLVED (D1 now states the two-host fact). Test: RESOLVED (task 2.6).
- skeptic-design-2.md #3: "**D6: the body reservation must not be released merely because the exchange ended.** D6 says "a page's slot and body reservation when its
  exchange has ended", and D3 ends the exchange once the body is in, before the parse reservation is taken. Built as written, up to 8 MiB sits
  in heap covered by no pool while the page waits for the parse pool. This breaks `source-read-limits` ("when the work they cover (buffering,
  parsing, extracting rows) ends") and `DefaultReadLeakSpec` ("page two's body and slot are held while it waits for the parse pool"). Say that
  the release points stay as they are today (`toParse` granted, or the page's outcome known) and that the exchange having ended is one more
  condition, never a replacement." — RESOLVED (D6 third sentence onward says exactly this).

### Criterion drift
Unchanged: same criterion and same rejected alternatives as both prior reports recorded.

### Verdict: CONFIRM

### Non-blocking notes
1. "Throws its switch" must mean `abort(exception)`, at least at the deadline. `GuardedObjectFetch` uses both `abort` and `shutdown`, so a copied `shutdown` is an easy
   slip, and it would turn a cut close-delimited body into a truncated success (measured above). The trickled-body red tests should include one
   answer without `Content-Length`; a declared length fails either way and hides it.
2. The paged abort should come from the exchange's own timeout (min(60 s, `timeLeft`), D4), not from `RestPagedFetch.onDeadline`. Wiring it to
   `onDeadline` makes `DefaultReadDriverSpec`'s "mid-read body" case race.
3. `specs/outbound-egress-guard` says the caller gets the error "once the request has ended and never later than a few seconds after the deadline".
   D4 answers a connection test AT its deadline, possibly before the request has ended. Add "(a connection test: at the deadline)" so the
   spec matches D4.
4. Release in the ordinary case must happen before the answer completes, not in a sibling callback: `DefaultReadLeakSpec` checks the pools
   immediately after `await`, without polling.
5. `GuardedObjectFetch` reads `pinnedPoolSettings(addr).connectionSettings`. Keep a plain-settings accessor for it, so it neither checks out a lane nor inherits one's switch.
6. In the transport, count a connection as open before testing the aborted mark (or do both under one lock), or `ended` can see zero while one is starting.
