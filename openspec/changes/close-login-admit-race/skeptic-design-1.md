## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 8fa37ce768466cb3a49e51a34503a2cbc5633a1a (main, plus the untracked change dir). Spawn-cwd guard: READY.

### What I verified (with evidence)

- **Main's code matches the design's description.** `LoginAttemptRepository.admit` runs `INSERT ... ON CONFLICT DO NOTHING`,
  then `SELECT ... FOR UPDATE` with `.head`, then `decide`, all in one `withSystemContext` (`privilegedDb.run(action.transactionally)`,
  DbContext.scala:63-64). `LoginThrottle.admit` (LoginThrottle.scala:34-41) does not recover a failed future, so a throw
  surfaces as a 500. `AuthService.attemptLogin` has the three direct `isBcryptedBounded` calls (AuthService.scala:183, 190, 192).
  `ApiRoutesCoreWiring.scala:235` constructs `AuthService` positionally through `loginThrottle`, so a defaulted trailing
  parameter leaves it untouched.
- **D1 is sound (probed).** On the lane DB (PostgreSQL 18.6) I used a throwaway table with the same shape and dropped it
  afterwards. Session A ran `SELECT ... FOR UPDATE`, then `pg_sleep(2)`, then `DELETE` and `COMMIT`. Session B ran the D1
  upsert `INSERT ... ON CONFLICT (k) DO UPDATE SET c = t.c RETURNING c, l`. B blocked. When A committed the delete, B
  retried the insert and returned exactly one row (`c = 0`, `l = NULL`), the fresh row. This matches PostgreSQL's
  `ExecOnConflictUpdate`, which returns "retry from the start" on a deleted or updated tuple under READ COMMITTED. B then
  holds that row's lock until commit, so `decide`'s `UPDATE` can't be preceded by a delete.
  - HEL-499 rulings: `decide` is unchanged. So charge before check, refuse while locked, window and lock expiry reset,
    and the separate refund and reset statements are all preserved by construction.
  - The one difference is a no-op tuple version on a refused attempt, with the same values. The binding spec has no "no
    write" clause (spec.md:17 only forbids a password check or MFA challenge). The existing "write nothing on a refusal"
    test checks only `failure_count`, so it still holds.
- **The rejection of a fully single-statement charge is sound.** Before PostgreSQL 18, `RETURNING` sees only the new row.
  At one instant, "refused because already locked" and "this charge reached max and locked" return identical values.
  The existing concurrency test issues 25 admits at one `t0`, so the ambiguity is real. A migration (for example a
  marker column) would be out of scope.
- **D2 is red on main (probed).** Same setup with main's shape: A locks, then deletes after B starts. B's
  `INSERT ... DO NOTHING` returned at once without waiting. B's `SELECT ... FOR UPDATE` blocked, then returned **0 rows**
  once A committed the delete. That is the `.head` `NoSuchElementException` and the 500.
- **D2 wait detection is underspecified (probed).** While B waited, `pg_locks` showed the ungranted lock as
  `locktype = transactionid` with `relation` NULL. The only row naming the table was a **granted** `tuple` lock.
  `pg_stat_activity` showed `wait_event_type = Lock`, `wait_event = transactionid`, and `pg_blocking_pids` = {A's pid}.
  The design's "until a backend is waiting on a lock for `login_attempts`" read against `pg_locks` therefore never
  matches. The design also does not say what happens when the poll times out. See CR1.
- **D3's mutation exercises the lock.** Replacing D1 with `INSERT DO NOTHING` plus a plain `SELECT` removes every row lock
  before the decision. In the main-shape probe, B's `INSERT DO NOTHING` did not wait on a row lock. With 25 concurrent
  admits on a 20-thread executor and a 30-connection pool, many would read the same count, giving more than 5 `Admitted`.
  This is a valid red, though probabilistic.
- **D4's mutations exercise the guarded code.** Deleting the `DummyHash` call in either branch drops that path's count
  from 1 to 0, and an exact-count assertion catches it.
- **Test infrastructure, ground truth.** `LoginAttemptRepositorySpec`, `AuthServiceSupport` and
  `LoginLockoutRoutesSupport` all use `VerifiedEmbeddedPostgres` (zonky 2.0.7). The binaries in the coursier cache are
  **PostgreSQL 14.10**. They do not use the lane DB. CI's `postgres:16` service (ci.yml:660, 812) is not what these specs
  run on.
- **Spec delta vs. the living spec.** `openspec/specs/auth-login-lockout/spec.md:70-73` ("Responses do not reveal whether
  an account exists") already says the unknown-email, wrong-password and Google-only failures "SHALL each perform one
  bcrypt verification". It also already has the scenario "Google-only account fails like an unknown email" (line 83).

### Verdict: REFUTE

The core design (D1 upsert, D2 interleaving, D3 and D4 mutations) is sound, and I confirmed it on a live database. Three
artifact defects would let an implementer build a test that cannot be trusted, or leave the spec contradicting itself.
Each is a small edit.

### Change Requests

1. **design.md D2: specify the wait detection and its failure mode exactly.**
   - Capture the second connection's `pg_backend_pid()`.
   - Poll (bounded, e.g. 10 s) until `SELECT count(*) FROM pg_stat_activity WHERE <conn2 pid> = ANY(pg_blocking_pids(pid))`
     is at least 1, not "a lock for `login_attempts`". The ungranted lock is `transactionid` with a NULL relation, so a
     `pg_locks.relation` filter never matches.
   - If the poll times out, the test must **fail**, never go on to the `DELETE`. Going on would let the delete commit
     before the admit's statements run. Main would then return `Admitted(1)`, a false green that would also invalidate
     the committed red `.txt`.
   - Also assert the admit future is not yet completed just before the `DELETE`.
   - The same detection applies to the cleanupStale-shaped variant.
2. **design.md D4 (and Planner Notes / Context): correct "real repositories on the lane DB, as the existing lockout specs
   do".** The existing specs use `VerifiedEmbeddedPostgres` (embedded zonky, PG 14.10), and CI has no lane DB. State that
   the new bcrypt-count spec and the D2 race test use `VerifiedEmbeddedPostgres` like their siblings, for example by
   extending `AuthServiceSupport`. Correct the Context line: the repository specs run on embedded PG 14.10, not on CI's
   PG 16. The `RETURNING old.*` rationale still holds, and more strongly.
3. **specs/auth-login-lockout/spec.md: do not ADD a second requirement that restates an existing one.**
   - "Every failed password check performs one password verification" duplicates the living requirement "Responses do
     not reveal whether an account exists" (spec.md:70-73) and its "Google-only account fails like an unknown email"
     scenario.
   - Express it as a `## MODIFIED Requirements` delta of that requirement instead. Copy its full text and add the clause
     that the one-verification property SHALL be checked by an automated test that does not depend on timing.
   - Keep the race requirement as ADDED.

### Non-blocking notes

- D3: the named mutation replaces D1 wholesale. Consider also recording a mutation that keeps D1's upsert but releases
  its lock before `decide`: run the upsert and `decide` as separate `withSystemContext` calls. That proves the
  concurrency test guards D1's transaction scope specifically. Expect it to be probabilistic like the first; one recorded
  red is enough.
- D4: have the counting function record its hash argument, and assert that the unknown-email and Google-only calls
  receive `AuthService.DummyHash`. A regression to a cheaper dummy hash would then also go red. With
  `(String, String) => Boolean`, a swapped argument order compiles, and asserting the arguments catches that too.
- D2's cleanupStale-shaped variant uses the same mechanism as the reset variant. Running the literal `cleanupStale`
  predicate on the second connection after its `FOR UPDATE` is enough. It adds coverage of the ticket's wording more
  than of a separate code path.
