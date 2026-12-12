## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD: d6bfdb8e91be2ce436564b2674b88eb702fb25b5. Base a2eb694eabe5aae34a005e36ad8c80ccac61ef34 (resolved live).
The only new commit since cycle 1 is d6bfdb8e9. Cycle 1's review of 647a26f43 and dbda0ebc4 still stands
(evaluation-1.md); this report covers what d6bfdb8e9 changed.

### Phase 1: Spec Review — PASS

- CR1 is resolved. The scenario "A query-timeout cancel connects only to the validated address" in
  `specs/outbound-egress-guard/spec.md` now carries a "NOTE (proof level)" bullet. It states that PostgreSQL is proven
  by a real query timeout and MySQL only at unit level (`SqlHostSeamCancelSpec`, fresh thread, original `PropertySet`),
  which meets design D5's condition. `openspec validate route-sql-host-resolution --strict` reports the change as valid.
  `check:spec-structure` and `check:openspec` are clean.
- The PR body still needs the same label. That is a delivery step, not something this diff can show; see the
  suggestions below.
- All ticket ACs are still met. No scope creep: d6bfdb8e9 touches only the two CRs and two doc comments.

### Phase 2: Code Review — PASS

- CR2 is resolved. `SqlConnectionPoolSpec.scala:100-116` now admits the mysql read and points it at an
  `AcceptRecordingListener` it owns. Because no real port is involved, it can assert that the listener saw exactly one
  connect, that `server.openCount == 0` and that `reg.poolCount == 0`. I verified the M8 mutation independently in a
  throwaway detached worktree, which I then removed. Replacing `if (source.config.dialect != "postgresql") executeRaw(`
  with `if (false) executeRaw(` in `SqlConnectorDriver.executePooledRaw:289` turns "never pool a mysql-dialect source"
  red at `SqlConnectionPoolSpec.scala:111` (8 passed, 1 failed). That matches the claim in evidence/mutations.txt.
  The test discriminates again.
- The doc comments are now accurate:
  - `SqlConnectorDriver.scala:83-86`: a non-zero `loginTimeout` means no pinned target, so the connect refuses (fail
    closed).
  - `SqlEgressSocketFactories.scala` (PG factory): it pins `validated.head` only, with no failover, the same as pgjdbc's
    earlier behaviour.
- Gates I ran myself (`nice -n 19 sbt -J-Xmx3g`, lane DB `helio_hel2088`):
  - `testOnly com.helio.domain.connectors.Sql*`: 274 succeeded, 0 failed, 2 canceled. The 2 canceled tests are the
    measurement cases gated by `HELIO_SQL_HEAP_EVIDENCE_PATH`, explained in cycle 1.
  - `npm run check:scala-quality`: clean. `SqlConnectorDriver.scala` is 389 lines and `SqlConnectionPoolSpec.scala` is
    136; neither is past ~400.
  - I did not re-run cycle 1's 737-test service/route shard. d6bfdb8e9 changes no production behaviour (comment-only
    edits in main code), and its only test change (`SqlConnectionPoolSpec`) is inside the connectors shard above. That shard's
    cycle-1 result therefore still holds.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` changes.

### Overall: PASS

### Change Requests
(none)

### Non-blocking Suggestions
- The PR body must carry the MySQL unit-level cancel label (D5) and list the two re-expressed
  `SqlConnectorRebindingSpec` rebinding assertions (D7).
- `evaluation-1.md` was committed into the change dir by the executor. That is harmless, but the archive step should
  keep it with the other gate reports.
