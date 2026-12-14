## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed cold at HEAD `ac5ad0d1bd5c546188b194da60dcbf9ce9b51b4b`. The planning artifacts are uncommitted in the change dir.
Spawn-cwd guard: `READY`. Design review only, so I did not run sbt.

### What I verified (with evidence)

- **Driver claims.**
  - `SqlConnectorDriver.scala` is 397 lines (`wc -l`).
  - `FakeMysqlTlsServer` is used only by `SqlTlsMysqlSpec` (8 constructions across 7 cases), and `FakeMysqlServer` only by
    `SqlHostSeamMysqlCancelSpec` (grep over `backend/src`). No other file references a `fake-mysql` thread name.
  - `build.sbt:128` sets `Test / testForkedParallel := false`.
  - `SqlHostSeamSpec.scala`, the neighbour named in task 1.1, exists.
- **Context matches the live tree.** Both fakes were read in full:
  - Versions are `8.0.33-fake` and `8.0.0-fake`.
  - Connection ids are per-accept against a fixed 1.
  - `SO_TIMEOUT` is 30 s against 10 s.
  - The TLS fake's classification is `offerSsl && len == 32 && tls.isDefined` (`FakeMysqlTlsServer.scala:45`).
  - The TLS fake ends with no OK, and its `close()` only closes the server socket (`:92`).
  - `SqlHostSeamCancelSpec` starts Postgres in `beforeAll`, and only the first case uses it.
- **D1 and D2 are sound.** All D1 differences are stated choices: shared version, per-accept id, 10 s probe timeout, and
  close with no OK. The rejected full TLS command loop is rejected for the right reason, since it would turn the
  `intercept[Exception]` positive controls into successes. Binding `127.0.0.1` matches `resolveLocal`
  (`SqlTlsMysqlSpec.scala:17`) and the minted SAN (`:21`).
- **D3 is sound.** The tag comes from a companion counter, and the regex is anchored (`Regex.matches`), so the format
  `fake-mysql-<n>` cannot cross-match: `<n>` is followed by `-`. The cross-spec coupling from the round-1 finding is gone.
  The accepted residual (fakes closed by `pair()` retries are not covered) is stated.
- **D4 is sound.** `EmbeddedPostgresStartGuard` checks syntax only and accepts `VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder())`
  wherever it appears, so starting inside the test body is allowed. With `beforeAll` in the baseline, the suite starts
  Postgres even for a `-z`-filtered MySQL-only run, so the 1.2 vs 3.2 comparison measures the right thing.
- **D5 wording is accurate.** It makes no claim to detect a wildcard bind, and the guard/real split of the KILL tuple
  leaves `(byConnection, target)` failable.
- **D6: I checked each prediction against the test code. Will the predicted red actually be observed?**
  - **(a)** Without `CLIENT_SSL`, Verify is refused as `SqlTlsRefusedException`. The `:68-71` case proves that path.
    The positive control therefore goes red at `:60`, and insecure-self-signed goes red at `:85` (`tlsCompleted` false).
    The other `offerSsl = true` cases stay green: they are either refused anyway or expect false flags.
    Prediction: observed.
  - **(b1)** The only `tlsResponse shouldBe true` assertion is `:62`. Prediction: observed.
  - **(b2)** An Off-mode OK plus the command loop is exactly what lets HEL-2101's insecure connect succeed, so
    `intercept[Exception]` at `:77` finds nothing. Prediction: observed.
  - **(c)** Only the recorded target changes. The latch at `FakeMysqlServer.scala:97` still releases connection 1, so only
    the split `(byConnection, target)` line goes red. Prediction: observed.
  - **(d)** With `setQueryTimeout(0)`, `pg_sleep(8)` completes and `.failed.get` throws. Prediction: observed.
  - **(e)** This is the mutation HEL-2101 already recorded red (`evidence-2.6-red-close-leaks-listener.txt`:
    `List("fake-mysql-accept") was not equal to List()`). After the fold, the `<tag>-accept` red is observed. The extra
    "with `rebind` failing too" is NOT observable as the test is written. See note 1.
- **Scope and contracts.** The change is test-only: no production change, `SqlConnectorDriver.scala` is not touched, and
  `skip_specs` is right. Each AC is covered by a task: AC1 by 1.1, 1.2, 3.2 and 5.1; AC2 by 2.4, 3.3 and 4.3. Constraints C1
  and C2 are in `tasks.md`. Nothing in the artifacts is a placeholder or a contradiction.

### Verdict: CONFIRM

### Non-blocking notes

1. **(e): the `rebind` part of the prediction cannot be observed.** `SqlHostSeamMysqlCancelSpec.scala:103-104` asserts
   `liveFakeThreads shouldBe Nil` before `rebind shouldBe Success(())` in the same test. ScalaTest stops at the first
   failing matcher, so the `rebind` line never runs. HEL-2101's evidence shows only the thread-list failure. Under C1,
   either record "rebind: not observed (the earlier assertion short-circuits)", or make it observable for the mutation run
   only, e.g. a temporary `println(outcome.rebind)` in the evidence run, reverted with the mutation. Do not claim it.
2. The same short-circuit applies to (a)'s positive control: `:61` and `:62` do not run once `:60` fails. Record observed
   reds per case and per first failing line.
3. Final report items already agreed in earlier rounds:
   - `SqlEgressSocketFactoriesSpec.scala:90` is out of scope.
   - The `pair()`-retry leak-check gap.
   - Confirm that no `SqlTlsMysqlSpec` case relied on serial accept.
