## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: `429f9acd3965a1bc11c967893cd18fdedbb27c8c`, against base `64907848335306dd1e8e8c8b78570093a48bb73d`.

### Phase 1: Spec Review — FAIL
Issues:
- Design D4 is not fully implemented. It says that when the limit of an unpaged run read refuses an attempt or a wait, the
  message says "read time limit", and that only paged messages keep the paging text. `RestRetrier` does this, but
  `RestRequestIssuer` does not: an unpaged read whose time runs out at a capacity wait fails with
  `Pagination total time budget exceeded`, on a source that has no pagination. See Change Request 1.

Clear:
- AC1 to AC4: one deadline on every named path, the abort closes the connection, capacity is released on `ended`. AC5: I
  searched `backend/src/main/scala` for other client APIs and found none missing from `outbound-clients.md`.
- C1: the red commit holds only specs and the recorded run (26 of 28 failed). The green commit changes two fixture lines
  of `RestReadDeadlineSpec` (the injected deadline) and no assertion.
- C2: `validateAndResolve`, `isBlockedAddress` and the pinned settings are unchanged. No P3 spec is in the diff.
  `ConnectionTestLateBodySpec` changed as P4 allows.
- C3, C4, C5: honoured in the code (see Phase 2).
- Mutations: I read all 13 diffs and outputs. Each changes what its name says and each output has the matching failures.

### Phase 2: Code Review — FAIL
Issues:
- Change Request 1 (wrong user-facing message).
- Change Request 2 (formatting slip).

Gates run by me:
- Backend suite in five shards (`testOnly` by package, 2 GB test JVM): 14,951 passed, 0 failed, 23 canceled. The passed and
  canceled totals equal the executor's.
- `check:scala-quality`, `check:openspec`, `format:check`, `openspec validate --strict`: clean.
- The 23 canceled tests are existing opt-in measurement specs. The ones whose cancel reason I read name an unset switch
  (`HELIO_MEASURE`, `HELIO_LOGIN_TIMING`, `HELIO_SLEEPER_PATH`); most of the others are marked "gated" or named as heap,
  timing or recording measurements. None is a spec of this change.

Concurrency review (code reading, plus probes run in a throwaway worktree that is now removed):
- Double release: `end` runs once (`done` under the lock) and `PageHold.releaseAll` is idempotent. None found.
- Lost release: a thrown `send` or `read` and a failed connect all reach `ended`; a request that never ends keeps its
  capacity on purpose and logs an ERROR. None found.
- Lane given to two requests: `checkOut` removes the lane under the registry lock, `done` is set before `giveBack`, and an
  abort that fires late does nothing. Probe: 4,800 requests in batches of 12 with the deadline set at the server's usual
  answer time gave 3,196 answers, 1,604 failures, 0 wrong bodies, 0 connections serving two requests at once, and all
  capacity back.
- Missed wake-up: `OpenWork` checks and registers under one lock. None found.
- Ordinary path: over 3,000 reads each, the permit was free at the answer every time for opt-in paged and unpaged reads,
  and so were the slot and pools for default paged and unpaged reads.
- `LargeReadGate` unchanged is acceptable: `gated` completes the inner future only after `reads.idle`, and answers the
  caller separately.

Probe source: `/home/matt/Development/helio/.concertino/runs/HEL-2253/evidence/openspec/changes/bound-rest-url-read-deadline/evaluation-1-probe/EvalProbeSpec.scala.txt`
Probe output: `/home/matt/Development/helio/.concertino/runs/HEL-2253/evidence/openspec/changes/bound-rest-url-read-deadline/evaluation-1-probe/output.txt`

`DefaultReadLeakSpec` "on a request failure", failed once (a "closed" port answered with the stub's rows):
- I found no way for the lane code to cause it. Pekko keys a pool on host, port and settings, each lane has its own
  settings, and the pinned transport connects to the port it is given. Probe: 1,560 requests to a closed port, each just
  after a successful request to the stub on the same address, gave 0 answers from the stub.
- The fixture can cause it. `DefaultReadStub.beforeAll` closes the "closed" port and only then binds the stub on port 0. I
  measured the kernel giving the same port straight back 22 times in 200,000 (about 1 in 9,000).
- The failing run did not log its ports, so the collision is the best explanation, not a proven one. It is a fixture fault
  that this change did not introduce.

### Phase 3: UI Review — N/A
Backend HTTP client code only, with no route, schema or frontend change. The spec deltas have no UI effect.

### Overall: FAIL

### Change Requests
1. **An unpaged run read reports a pagination error when its time limit passes.**
   `RestRequestIssuer.scala:68-69` fixes the text as `Pagination total time budget exceeded`. It is used at lines 85, 111,
   115, 117, 151, 188 and 228 whenever `bodyTimeout()` is `None`. Since this change, `fetchWithRetry`
   (`RestApiConnectorDriver.scala:318`) passes a `bodyTimeout` that becomes `None`; before, it was always 30 s.
   - Reproduced (probe D): an unpaged source whose limit has passed when its body reaches the parse-pool wait returns
     `Left(Pagination total time budget exceeded)`.
   - Reachable in production: a retry that waits for its slot, body reservation or parse reservation until the limit; or a
     first attempt with a small `maxWaitSeconds` and a busy parse pool.
   - Fix: give `issueOutcome` the refusal text as a parameter, defaulting to today's text. Have `fetchWithRetry` pass the
     same `Read time limit exceeded` it already gives `RestRetrier`. Paged and BigQuery messages must not change.
   - Add a test to `RestReadCapacitySpec` that is red first: an unpaged read with the parse pool full and the fake clock
     past the limit. Assert the message, and that slot and body are free.
2. **`RestEphemeralReads.scala:52`**: `val limit =config.maxResponseBytes...` lost a space in the move. Restore
   `val limit = config...`.

### Non-blocking Suggestions
- `DefaultReadStub.beforeAll`: bind the stub first, then pick and close the "closed" port, as `RestReadLaneSpec` does. The
  two can then never be equal. The fixture is shared by the P3 `DefaultRead*Spec`s, so the orchestrator decides whether it
  belongs in this change.
- D5 and the spec delta disagree on the first attempt's parse wait. D5 keeps every wait's 30 s bound; the delta ends the
  read at 60 s plus `maxWaitSeconds`. The code follows the delta, which I accept; one sentence in D5 would settle it.
- The executor's return listed one earlier unexplained failure, but its scratch output `p3-1.txt` shows another: "release
  the slot when the body pool throws" failed. The code now lets that exception propagate (comment at
  `RestRequestIssuer.scala:88`) and the test passes. It should be mentioned in the PR notes.
