## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD 8fa37ce768466cb3a49e51a34503a2cbc5633a1a (the change dir is untracked; artifacts read from the worktree).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/login-admit-race-bcrypt-guard/HEL-1989`.
- **Current code matches design Context.** `LoginAttemptRepository.admit` runs `INSERT ... ON CONFLICT DO NOTHING`, then
  `SELECT ... FOR UPDATE` with `.head`, then `decide`, all inside `ctx.withSystemContext` (`privilegedDb.run(action.transactionally)`,
  DbContext.scala:63). `AuthService.attemptLogin` calls `isBcryptedBounded` directly at AuthService.scala:183 (unknown email),
  :190 (no hash) and :192 (real hash). AuthService.scala is 348 lines.
- **The race exists on main as described.** For `DO NOTHING`, the pre-check's dirty snapshot treats a locker-only xmax as
  visible and does not wait, so the INSERT succeeds as a no-op. The following `SELECT ... FOR UPDATE` blocks on the holder's
  transactionid lock. If the holder then deletes and commits, READ COMMITTED row locking skips the deleted tuple, the select
  returns zero rows, and `.head` throws. D2's expected red (`NoSuchElementException`) is correct.
- **D1 is correct.** In `ON CONFLICT DO UPDATE`, if the conflicting tuple is updated or deleted while the statement waits for
  its lock, `ExecOnConflictUpdate` returns false and `ExecInsert` retries the speculative insert from the start. A deleted row
  therefore leads to a fresh insert, the statement always returns one row, and the row lock is held until commit, so
  `decide`'s UPDATE is safe. `decide` is untouched, so every HEL-499 ruling is preserved by construction. The no-op SET
  writes a row version on a refused attempt. V152 has no trigger and no extra column, so nothing observable changes, and
  the design discloses the extra row version.
- **Grants and RLS.** `ON CONFLICT DO UPDATE ... RETURNING` needs INSERT, UPDATE and SELECT. V152 grants
  `SELECT, INSERT, UPDATE, DELETE` to `helio_privileged` (BYPASSRLS, so FORCE RLS does not apply to it). The design's
  "no migration" claim holds.
- **Revision 1 (round 1) is present and sound.** D2 polls `pg_blocking_pids` with the second connection's pid P, stops after
  a bounded time, fails on timeout, and asserts the admit future is not completed before the DELETE. P takes a row lock with
  `FOR UPDATE`, which assigns it an xid. The admit therefore waits on a transactionid lock both on main (the SELECT) and after
  D1 (the upsert's tuple lock), and `pg_blocking_pids` detects that wait in both cases. D2 covers the reset-style and the
  cleanupStale-predicate deletes.
- **Revision 2 is present and correct.** The specs use `VerifiedEmbeddedPostgres` (LoginAttemptRepositorySpec.scala:31) and
  zonky `embedded-postgres` 2.0.7 (build.sbt:294), which bundles PG 14.10. The design now rules out `RETURNING old.*`
  (PG 18) on that basis.
- **Revision 3 is present, and the copy is faithful.** I compared it with `openspec/specs/auth-login-lockout/spec.md`. The
  MODIFIED requirement keeps the same heading, the living body verbatim plus one appended sentence, and all three living
  scenarios verbatim ("Locked emails are refused alike", "Google-only account fails like an unknown email", "Unknown email
  locks"), plus one new scenario. Nothing was dropped. The ADDED requirement ("never errors on a concurrently removed
  counter") restates no existing requirement.
- **D3 mutation is meaningful.** The concurrency test runs 25 concurrent admits on a 30-connection pool
  (`forDataSource(..., Some(30))`, spec line 33). With no row lock, the stale reads allow more than 5 `Admitted`. The
  design honestly says that the second mutation (transaction scope) is probabilistic.
- **D4 seam is feasible without touching forbidden files.** Production builds the service positionally through
  `Some(loginThrottle)` (ApiRoutesCoreWiring.scala:235), and `loginThrottle` is the current last parameter. A defaulted
  parameter after it compiles at every existing call site (AuthServiceSupport, GoogleOAuthRoutesSupport, GoogleSignInRaceSpec,
  AuthServiceSpec, LoginTimingMeasurementSpec). `ApiRoutesServiceWiring.scala` is not involved. Mutations (a) and (b) each
  remove exactly the call the AC names. The DummyHash argument assertion also catches a substituted cheap hash.
- **AC coverage.** AC1 maps to D2 plus task 1.2 (red committed as `.txt`). AC2 maps to task 3.1 (all four named specs plus
  LoginAttemptsGrantsSpec, all present under src/test) and task 3.2. AC3 maps to D4 plus task 3.3. No scope drift, no
  migration, no API/schema change. I found no TODO/TBD placeholders.

### Verdict: CONFIRM

### Non-blocking notes

- proposal.md "Modified Capabilities" mentions only the new admission requirement. It should also list the MODIFIED
  "Responses do not reveal whether an account exists" requirement, so the proposal matches the spec delta.
- The specs run as superuser, which masks grant gaps. V152 already grants everything the upsert needs. If the executor wants
  belt-and-braces evidence, LoginAttemptsGrantsSpec could run the new upsert as `helio_privileged`.
- D2 should use the `cleanupStale` predicate with timestamps that make the seeded row actually stale relative to the
  delete's `now`. Otherwise the delete matches zero rows and the test passes trivially on main. The poll-and-assert design
  will not expose this, because the admit also waits on the lock when nothing is deleted. The test should assert that the
  DELETE's row count is 1.
