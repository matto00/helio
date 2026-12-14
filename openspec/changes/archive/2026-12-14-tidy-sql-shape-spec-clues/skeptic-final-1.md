## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `5c3bc10494e6f24729eec69ef791ce1c7bbcc154`. The base was resolved live with `resolve-review-base.sh` (exit 0) as `16c120c7d18db3c55b82d76187cd6ad117dff7b4`.

### What I verified (with evidence)

- **Scope.** I ran `git diff 16c120c7d...HEAD --stat`. The only code file in it is `backend/src/test/scala/com/helio/domain/connectors/SqlConnectorConfigShapeSpec.scala` (+26/-14). The other files are openspec artifacts. There is no production change.
- **AC1: a failing case names its host.**
  - At :113-124, `result match { case Left(msg) => ...; case other => fail(...) }` now sits inside `withClue`. `fail` throws a `TestFailedException`, and `withClue` adds its clue to that exception type.
  - I ran my own mutation: `checkConfigEgress` short-circuited to `Right(())` at :126 of `SqlConnectorDriver.scala`. The connect-time checker at :142 was left untouched (an over-broad sed hit it first, and I restored that line before running).
  - Result: `host 'a?b': expected an Invalid-host refusal, got Right(()) (SqlConnectorConfigShapeSpec.scala:122)`. The failure names the host. Met.
- **AC2: each message check fails alone under a mutation of that message.**
  - **Run A (M2+M3):** the `execute` Left and the `testConnection` Left were both mapped to "mutated". 26 passed, 2 failed, each on its own test: `"mutated" did not include substring "Unsupported SQL dialect 'oracle'" (:91)` and `"mutated" did not include substring "postgresql, mysql" (:100)`.
  - **Run B (M3 alone, plus the M1 above):** the `testConnection` test failed with `"mutated2" ... (:100)`. The `execute` test passed. So the testConnection check fails alone.
  - Together with Run A, this shows neither message check hides the other. Met.
- **Clean run after reverting.** `git checkout` restored the production file, and `git status` shows only the evaluator's untracked `evaluation-1.md`. The spec ran 28/28 green, with all 28 tests listed as executed (not an sbt cache no-op).
- **Did any assertion get weaker?** No.
  - **Host loop:** `resolver.asked shouldBe Nil` still runs before the match, inside the clue, unchanged.
  - **execute/testConnection tests:** the original also checked `resolver.asked` after the `Left` extraction, so a non-Left already skipped the resolver check (via a MatchError). The new order is the same.
  - **The split itself strengthens one check:** the `testConnection` resolver check now runs even when the `execute` message is wrong. Before, it was skipped.
  - **Message strings:** the asserted substrings are byte-identical to the originals.
- **Safety.** The spec's hosts are `.invalid` or loopback, and the `RecordingResolver` answers loopback only. My mutations did not touch `connect` or the connect-time egress form, and the mutated `checkConfigEgress` has no dial caller in this spec (its main-code callers are `SourceConfigValidation` and `SqlPooledAccess`, which this spec never exercises).
- **Executor and evaluator claims.** `after.txt` and `mutations.md` quote the same lines and line numbers I reproduced (:91, :100, :122). Their admitted grep-filtering does not affect anything here, because my runs were unfiltered.

### Verdict: CONFIRM

### Non-blocking notes
- `SqlConnectorConfigShapeSpec.scala:39` still uses `val Left(msg) = ...` in the validateConfigShape dialect cases. This is outside the ticket's scope, and harmless: each case is its own test named after the dialect.
- The host loop stops at the first failing host, so a broad regression names only `a?b`. That satisfies the AC. Listing every failing host would need a collect-then-assert, which is an optional polish.
