## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 16c120c7d18db3c55b82d76187cd6ad117dff7b4 (planning artifacts untracked in the change dir). No sbt run, no mutation applied; the analysis below comes from reading the source.

### What I verified (with evidence)

- **Spec line citations.** `SqlConnectorConfigShapeSpec.scala` has 122 lines. The host loop is at :102-114, with `val Left(msg) = result` inside `withClue` at :108. The combined execute/testConnection test is at :86-96, with `val Left(msg1)` at :89 and `val Left(msg2)` at :93. The dialect `val Left(msg)` is at :39. design.md's Context is accurate.
- **"withClue does not decorate a MatchError": TRUE.** I read the ScalaTest 3.2.19 source (`scalatest-core_2.13-3.2.19-sources.jar`, `Assertions.scala:1052-1081`; the build pins `scalatest 3.2.19` and `scalaVersion 2.13.15`). `withClue` rewrites only `ModifiableMessage` exceptions (in the catch clause and on `Failed`/`Canceled` outcomes). Every other exception is rethrown unchanged, so a `scala.MatchError` reaches the report without the host clue. A `fail(...)` raises `TestFailedException`, which is `ModifiableMessage`, so D1's explicit match inside `withClue` does carry the clue. The clue ends in a space (`"host '...': "`), so it is prepended with no extra space.
- **M1 (checkConfigEgress returns `Right(())`).** `checkConfigEgress` (`SqlConnectorDriver.scala:120-132`) is called only by the host-loop test. `connect` uses the separate `resolveConfigEgress` (:137, :172), so M1 cannot change the execute, testConnection or connect tests. M1 never calls the resolver, so `resolver.asked shouldBe Nil` passes and the loop reaches the match:
  - On the original spec, the first host `a?b` hits a `MatchError` with no host in the report.
  - On the new spec, the failure is `fail` with the host clue.
  - Nothing dials, because `checkConfigEgress` never connects.
- **M2, M3 and M4 (message mutations).** `execute` builds its `Left` at :204 through `failureMessage`, and `testConnection` builds its `Left` from `SqlConnectionProbe.test` (:353). Each can be remapped on its own. For the `oracle` config, `execute` first passes `SqlQueryGate.refusal` (`ReadOnlySqlGuard.check` on `SELECT 1`). It then reaches `connect`, where `validateConfigShape` (:171) throws `SqlConfigRefusedException` before `resolveConfigEgress`. `testConnection` follows the same path through `openConnection`. Remapping only the message keeps both paths short of any resolve or dial.
  - Under M4 on the original spec, :90 throws `TestFailedException` and ends the test before :93-95 run, so the testConnection defect stays hidden. This is the claimed "one wrong message hides the other" proof. M3 on its own shows that the hidden defect is real.
- **M5 (`execute` returns `Right(Seq.empty)` for oracle).** It short-circuits, so nothing resolves or dials.
  - On the original spec, :89 throws a `MatchError`.
  - On the new spec, only the execute test fails, and it names the value. The testConnection test does not use `execute`.
- **HEL-2102 C1 carries over.** Every mutation stays on the refusal side of `validateConfigShape`/`checkConfigEgress`. The spec's `RecordingResolver` answers loopback only, and the default host is `.invalid`. Task 3.2 repeats HEL-2102's zero-hit grep for `93.184|getByName`.
- **AC coverage.**
  - AC1 (a failing case names its host) is covered by D1, task 2.1 and M1.
  - AC2 (each message check fails alone) is covered by D2, task 2.2 and M2, M3 and M4.
  - The ticket's red-first and before/after `.txt` driver notes are covered by tasks 1.1-1.2 and 3.1.
- **Scope.** The change is test-only and production code is not edited (tasks 1.2 and 3.2 verify this). No contract or schema is affected, and `skip_specs` is correct. The non-goals are reasonable: the `:39` per-dialect test already names its case.
- **Placeholders and contradictions.** I found no TODO or TBD and no deferred decision. The proposal, design and tasks are consistent with each other.

### Verdict: CONFIRM

### Non-blocking notes

- tasks.md 1.1 says the red-before evidence should show "M1/M5 MatchError with no host/value". The "value" part is wrong: a `MatchError` prints the unmatched value (`Right(())`, `Right(List())`), as design.md's own Context says. What is missing is the HOST, not the value. The executor should record the actual output and not try to show "no value".
- For M4, red-before.txt should quote the original combined test's single failure line, so that the absence of a testConnection failure is visible in the evidence itself and not only claimed.
