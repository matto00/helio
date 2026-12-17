## Evaluation Report — Cycle 3 (evaluation-3.md)

This report reviews HEAD `cfa8991ddc5d8763c0a7de6a7faa5d49ef75a622`. The live-resolved base is
`4255c89957454ba98fa1f6d4c6bc9efebef93c28` (origin/main, HEL-2176), and it is an ancestor of HEAD.

Cycle-3 commits:
- 9af3b11c5: red spec and `red-4-late-body.txt`.
- 1b17f3b24: the fix and `green-4-late-body.txt`.
- cfa8991dd: mutation M10.

### Phase 1: Spec Review — PASS

**Squash/archive parity.** Every backend, frontend and `.claude/skills` file in the PR diff has the same blob at the
archived commit 8863c62ee as at 2b6a87aff, the commit cycle 2 passed. The squash and archive changed no code.

**The security finding is real, and the fix is in scope.** At the deadline, `runTest` answered the caller. A response
that arrived later then had `discardEntityBytes()` called on it. That drains the body to its end, so an endless or
trickling body holds a pool connection with no bound. This branch introduced that code, so the fix belongs in this PR.

**The red is genuine.**
- `red-4-late-body.txt` is ScalaTest's own `-f` file-reporter output, copied with `cp`, as the red commit message says.
  It still has the ANSI codes and is not retyped.
- I reproduced it independently. I ran a `git worktree add --detach` of 9af3b11c5, whose main code still has
  `response.discardEntityBytes()` at `RestRequestIssuer.scala:228`.
- In that checkout, `testOnly com.helio.domain.connectors.ConnectionTestLateBodySpec` FAILS with `false was not equal to
  true (ConnectionTestLateBodySpec.scala:67)`.
- At shutdown the pool log shows the slot still in `WaitingForEndOfResponseEntity` ("Ongoing request [GET /late-endless]
  was dropped because pool is shutting down"). So the connection really was held by the drain.
- Persisted:
  `/home/matt/Development/helio/.concertino/runs/HEL-1025/evidence/.concertino/scratch/HEL-1025/eval3-red4-repro.txt`.
- The worktree was removed afterwards.

**The test proves release, not a timing artefact.**
- The test watches the server-side body stream with `watchTermination`. That stream is endless (`Source.repeat`,
  throttled to 50 chunks/s) under `withRequestTimeout(Duration.Inf)`. It can therefore end only when the client stops
  reading and the connection closes.
- A drain keeps reading forever. The client's idle timeout never fires because bytes keep flowing, so under a drain
  the stream cannot end inside the 4 s window.
- The deadline is 200 ms and the headers arrive at about 600 ms. A late timer under load would not make the test pass
  falsely. The response would then reach the non-expired 500 path, and the `result shouldBe Left("...200
  milliseconds.")` assertion would fail. Timing noise can only turn this test red, never green.
- M10 confirms it from the other side: reverting the fix to `discardEntityBytes()` turns the spec red.

**Fix-in-PR scope for the existing `discardEntityBytes()` calls.** They are at `RestRequestIssuer.scala:129` (the 2xx
budget-passed case of `issuePage`) and `:135` (the retryable 429/5xx case).
- These calls are not in scope. `git blame` on the base puts them in 2887d3a79 and f0c965dd2 (2026-12-01 to 12-02),
  before this branch, and they are on the fetch path, which this PR does not touch.
- The fix-in-the-causing-PR rule covers file length and lint or scan findings that the PR causes. This PR did not cause
  these, so they belong in a follow-up, not a change request.
- The same unbounded-drain risk plausibly applies there (an endless body on a 429/503, or after the body budget
  passed). It is listed under follow-up candidates below.

**CONSTRAINTS:** `[]`.

### Phase 2: Code Review — PASS

**The fix.** `response.entity.dataBytes.runWith(Sink.cancelled)` is the idiomatic Pekko way to refuse an entity. It
cancels the stream, and the pool then closes that connection rather than reusing it mid-entity. The `Sink` import is at
the top of the file, and the comment states why. The code is otherwise unchanged.

**Gates.** All are fresh runs on HEAD, one sbt call per run: `nice -n 19 sbt -J-Xmx3g`, lane DB `helio_hel1025`.
- `testOnly com.helio.domain.connectors.*`: 1152 succeeded, 0 failed. This includes the new spec, which is green.
- `testOnly com.helio.api.routes.sources.*`: 263 succeeded, 0 failed.
- `testOnly com.helio.services.assistant.*`: 575 succeeded, 0 failed.
- Hook checks: repo-integrity, format:check, spec-structure, openspec, scala-quality, test-temp-dir-hygiene and
  no-credential-leak all exit 0.
- No frontend file changed this cycle.

**Skipped hooks (CON-185).** The red commit and the fix commit both state "Hook skipped (-n) for CON-313". This is
disclosed, and the content is covered by the runs above.

**New spec.** `ConnectionTestLateBodySpec.scala` is 70 lines. It binds a real local server in `beforeAll` and unbinds
it in `afterAll`.

### Phase 3: UI Review — N/A this cycle

No UI-affecting file changed in cycle 3. The message on the wire is unchanged. The cycle-1 UI check still stands.

### Overall: PASS

### Non-blocking Suggestions
- Two archived artifacts now understate the fix. A small artifact-only touch-up would fix both.
  - `mutations.txt` still says "Not mutation-observable: the `expired` discard branch". M10 now shows that it is
    observable.
  - `design.md` D3a still says the late entity is "discarded (`discardBytes`)".
- Carried from cycle 2:
  - Assert the narrow toast's 10 s `duration`.
  - Skip the second warn line when a hung test later fails at the idle timeout.

### Follow-up candidates (for the driver to triage; the lane does not file)
- **BUG, Medium:** `RestRequestIssuer.issuePage` calls `response.discardEntityBytes()` at `:129` (2xx after the body
  budget passed) and `:135` (retryable 429/5xx). Both drain the body to its end. An endless or trickling body from an
  upstream can hold a pool connection with no bound on the fetch path, the same shape as the cycle-3 finding. It
  pre-dates HEL-1025.
- **MINOR (from cycle 1):** the raw `HTTP <code>: <body>` text is still stored in source `fetchError` and run
  `error_log`.
