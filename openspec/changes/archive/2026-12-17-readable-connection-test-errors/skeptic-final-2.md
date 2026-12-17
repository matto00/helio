## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD: `417dd18e50abcf32e3ba076db84e327e98b4e150`. Diff base resolved live with `resolve-review-base.sh`
(exit 0): `4c6120fdb31ef336a3bb71705ad540c90bea5022` (origin/main, HEL-2179). The round-1 CONFIRM (skeptic-final-1.md,
d796a2260) is stale: I re-derived everything below from ground truth.

### What I verified (with evidence)

**Scope of change since round 1.** `git diff d796a2260 HEAD` touches in this PR's own files only
`RestRequestIssuer.scala` (+3/-1: `discardEntityBytes()` becomes `dataBytes.runWith(Sink.cancelled)` in the late branch
of `runTest`) and the new `ConnectionTestLateBodySpec.scala`. Every other frontend/backend path in that diff comes from
the origin/main merge (HEL-2179 patchSets/assistant), which overlaps no file of this PR. `git diff cfa8991dd HEAD --
backend schemas .claude/skills` is empty, so the backend is byte-identical to what evaluation-3 passed.

**1. Is cancel the right release?** Yes.
- `Sink.cancelled` on the entity is the same idiom the codebase already uses to refuse a body
  (`RestResponseReads.countWithinLimit`, over-Content-Length branch).
- On Pekko's host pool, cancelling an unread entity closes that connection. The slot returns to unconnected and is never
  handed out mid-entity. `discardEntityBytes()` instead reads to end of stream. That is unbounded for an endless or
  trickling body, because bytes keep flowing so no idle timeout fires.
- Every other path through `runTest` is bounded:
  - the error-body prefix: 4 KiB and 30 s;
  - the 2xx count: the size limit plus `completionTimeout(30.seconds)`;
  - a response that lands before the deadline: it takes one of those bounded paths.

**2. Does the test genuinely prove the connection is freed?** Yes. Reproduced, plus an independent and stronger probe.
- `ConnectionTestLateBodySpec` observes the server-side stream's termination (`watchTermination`). The stream is an
  endless `Source.repeat` under `withRequestTimeout(Duration.Inf)`, so it can end only if the client stops reading.
- Timing noise can only turn the test red. A slow timer would let the 500 path answer, and the `Left("...200
  milliseconds.")` assertion would then fail.
- I ran it green on HEAD myself.
- The red file `red-4-late-body.txt` is verbatim ScalaTest reporter output (ANSI codes intact).

**3. Could `Sink.cancelled` poison the pooled connection?** No, measured.
- The pool is shared and address-keyed: `PinnedPoolSettingsCache`, MaxConnections = 16.
- I wrote a throwaway probe in a detached scratch worktree of 417dd18e5, never committed:
  - 20 concurrent late-endless tests (more than the 16 slots);
  - then 40 `issueAndParse` GETs of a JSON `/ok` on the same issuer and pool.
  - Leftover bytes on a reused connection would corrupt that parse.
- **HEAD:** all 20 server streams ended, and all 40 reads were `Right({"ok":true})`.
- **Mutation (drain restored):**
  - 0 of 20 streams ended;
  - all 16 pool slots were stuck in `WaitingForEndOfResponseEntity`;
  - every later request to that host timed out (15 s).
- So the pre-fix code let a hostile upstream lock the whole shared per-address pool, fetches included. The fix frees it
  with no residue. The mutation was reverted and main code was confirmed equal to HEAD before further runs. The
  worktree was removed, and no java process was left with its cwd.
  - Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-1025/evidence/.concertino/scratch/HEL-1025/skeptic2-pool-reuse-probe-results.txt`
  - Probe source: `/home/matt/Development/helio/.concertino/runs/HEL-1025/evidence/.concertino/scratch/HEL-1025/skeptic2-pool-reuse-probe.scala.txt`

**4. Is leaving the drains at `RestRequestIssuer.scala:127/133` a correct scope call?** Yes.
- `git show 4c6120fdb:.../RestRequestIssuer.scala | grep -n discardEntityBytes` finds both at 127/133 on the base,
  unchanged by this branch. They sit on the fetch path (`send`: the 2xx case after the budget passed, and the retryable
  429/5xx case), which this PR does not modify.
- The fix-in-the-causing-PR rule covers findings the PR causes: file length, lint, scans. The late-branch drain was
  caused by this PR and is fixed here. These two were not caused by it.
- My probe shows the exposure is real (pool lock-out per host), so it is a follow-up, listed below.

**Acceptance criteria (re-traced, code unchanged since round 1 apart from the cycle-3 line).**
- Readable status, transport and timeout messages are built in `ConnectionTestFailure.forStatus/forException/timeoutMessage`.
- No body reaches the UI:
  - JSON message only, redacted, single-line, no `<`/`>`, capped at 160;
  - the service guard `ConnectionTest.restUserFacing` covers both the connectorId and ephemeral branches in
    `SourceInferTestOps`.
- Bounded, redacted detail goes to the log (`logFailure`, `excerpt`).
- The deadline (15 s) is under Pekko's 20 s request-timeout.
- Frontend inline and toast text: `connectionTestErrorText`, `TestConnectionAffordance`, `ConnectorsPage`.
- Contract: SKILL.md and the openspec `connection-test-endpoint` and `fetch-error-envelope` specs.

**Gates I ran myself on HEAD code.**
- sbt `testOnly` on ConnectionTestLateBodySpec, ConnectionTestFailureSpec, ConnectionTestFailureWireSpec,
  DataSourceRoutesConnectionTestErrorsSpec, RestApiConnectorDriverErrorCapSpec and RestRateLimitRetrySpec: 6 suites,
  79 tests, 0 failed. Lane DB helio_hel1025.
- jest, the PR's 4 frontend test files (after the main merge): 25 of 25 passed.
- I relied on evaluation-3's pasted results for the wider shards (`connectors.*` 1152, `routes.sources.*` 263,
  `assistant.*` 575). The backend is byte-identical to the commit they ran on.

**File length.** `RestRequestIssuer.scala` grew from 214 to 255 lines and `ConnectionTestFailure.scala` is 162 lines.
Both are under ~400.

**Artifacts.** design.md D3a now names `Sink.cancelled`, and mutations.txt records M10. Evaluation-3's two artifact
nits are closed.

**UI.** Not re-screenshotted. Self-authenticating check: `git diff --quiet d796a2260 HEAD -- frontend/src/features/connectors
frontend/src/features/sources` succeeds, and each of the PR's 7 frontend files is blob-identical to round 1. The merge
touched no connectors or sources file. Round 1's light/dark, 1280/390 screenshots therefore still describe this code
(persisted under `.concertino/runs/HEL-1025/evidence/.../skeptic-ui/`). No mtime-based claim is relied on.

### Verdict: CONFIRM

### Non-blocking notes
- `ConnectionTestLateBodySpec` proves the release on one connection. A second assertion in it, that a later request on
  the same pool parses cleanly, would pin the pool-level property my probe measured. This is optional.

### Follow-up candidates (driver triages; not filed)
- **BUG, Medium+:** `RestRequestIssuer.send` calls `response.discardEntityBytes()` at `:127` (2xx after the paging
  budget passed) and `:133` (retryable 429/5xx). An endless or trickling upstream body holds the connection with no
  bound. My probe shows 16 such responses lock the shared per-address pool, so every later fetch to that host stalls.
  This pre-dates HEL-1025. The fix is `dataBytes.runWith(Sink.cancelled)`, plus a pool-reuse spec.
- **MINOR (carried):** raw `HTTP <code>: <body>` text is still stored in a source's `fetchError` and a run's `error_log`
  on the fetch path.
