## Context

See proposal.md - Why. Current code (main 8fa37ce76):

- `LoginAttemptRepository.admit` (backend/src/main/scala/com/helio/infrastructure/persistence/auth/LoginAttemptRepository.scala)
  runs, inside one `ctx.withSystemContext` transaction (READ COMMITTED, `.transactionally`):
  1. `INSERT ... VALUES (key, 0, now) ON CONFLICT (email_key) DO NOTHING`
  2. `SELECT failure_count, window_started_at, locked_until ... FOR UPDATE` with `.head`
  3. `decide(...)`: refuse with no write while `locked_until > now`, else one `UPDATE` charging the attempt.
- `INSERT ... DO NOTHING` does not wait for or take the row lock on a conflict. If another transaction holds the row lock
  and then deletes the row (`reset` after an established session, or `cleanupStale` on the scheduler tick), step 2 wakes
  to a deleted row, returns zero rows, and `.head` throws `NoSuchElementException`; the route answers `500`.
- `AuthService.attemptLogin` (backend/src/main/scala/com/helio/services/auth/AuthService.scala, 348 lines) calls
  `req.password.isBcryptedBounded(...)` directly in three branches: unknown email (DummyHash), no password hash
  (Google-only, DummyHash) and the real hash. Nothing counts the calls, so no CI test sees a removed dummy call.
- The repository and auth specs (`LoginAttemptRepositorySpec`, `AuthServiceSupport`, `LoginLockoutRoutesSupport`) run on
  `VerifiedEmbeddedPostgres` (embedded zonky, PostgreSQL 14.10 binaries), not on CI's `postgres:16` service or any lane
  DB; prod is Cloud SQL. `RETURNING old.*` (PostgreSQL 18 only) is therefore not available to the code under test.

## Goals / Non-Goals

**Goals:**
- Admission can never see "no row": creating-or-locking the row is ONE statement.
- A deterministic test reproduces the 500 interleaving on main and passes after the fix.
- A deterministic test fails when the Google-only dummy bcrypt is removed.

**Non-Goals:**
- Any change to HEL-499's observable behaviour (thresholds, window/lock arithmetic, `429`/`Retry-After`, reset and
  refund rules, audit). `decide` is not modified.
- A migration. None is needed (no new column, function or grant).
- Touching `api/ApiRoutesServiceWiring.scala` (another lane owns it).

## Decisions

### D1. Acquire the row with a locking upsert that always returns it

Replace steps 1-2 with one statement:

```sql
INSERT INTO login_attempts (email_key, failure_count, window_started_at)
VALUES ($key, 0, $now)
ON CONFLICT (email_key) DO UPDATE SET failure_count = login_attempts.failure_count
RETURNING failure_count, window_started_at, locked_until
```

`ON CONFLICT DO UPDATE` waits for and takes the conflicting row's lock, re-checks against the latest committed version,
and if that row was deleted while it waited it retries the insert. It therefore always returns exactly one row, and
this transaction holds that row's lock from that moment until commit, so no `reset`/`cleanupStale` delete can land
before `decide`'s `UPDATE`. Step 3 (`decide`) is unchanged, so every HEL-499 rule is unchanged by construction. Read
the single row with `.head` (it is guaranteed); do not add a silent fallback.

Alternative rejected: fold the whole charge into one `INSERT ... ON CONFLICT DO UPDATE SET <CASE ...> RETURNING`.
Without `RETURNING old.*` (PG 18 only; CI is 16) the caller cannot tell "refused because already locked" from "this
charge reached the maximum and locked" when both happen at the same instant (both return `count = max`,
`locked_until = now + lockout`); the existing concurrency test admits 25 attempts at one instant `t0`, so this ambiguity
is exercised, not theoretical. A `DO UPDATE ... WHERE` that returns zero rows when locked needs a follow-up read, which
reintroduces a second statement. D1 keeps the decision logic in reviewed Scala.

Alternative rejected: keep two statements and retry on an empty select. It hides the gap instead of closing it.

### D2. Deterministic red for the race (second connection)

New test in `LoginAttemptRepositorySpec` (or a sibling spec if that file would pass ~400 lines), on the same
`VerifiedEmbeddedPostgres` instance its siblings use: seed a row for key K; on a separate JDBC connection (autocommit
off) capture `SELECT pg_backend_pid()` as P, then `SELECT ... WHERE email_key = K FOR UPDATE`; start `repo.admit(K)`
without awaiting; poll, bounded (e.g. 10 s), until
`SELECT count(*) FROM pg_stat_activity WHERE P = ANY(pg_blocking_pids(pid))` is at least 1. (The admit waits on a
`transactionid` lock whose `relation` is NULL, so a `pg_locks.relation` filter would never match.) If the poll times
out the test FAILS and never proceeds to the delete: proceeding would let the delete commit before the admit's
statements run, a false green on main. Just before the delete, assert the admit future is not completed. Then
`DELETE` K on the second connection, `COMMIT`, and await the admit.
- On main: the admit future fails (`NoSuchElementException`), which is the 500. Recorded and committed as `.txt` first.
- After D1: `Admitted(1)` and the table holds K with `failure_count = 1`.
Run the variant once for the `reset`-style delete (unconditional `DELETE`) and once with the literal `cleanupStale`
predicate on a stale unlocked row, using the same wait detection, so both callers named in the ticket are covered.

### D3. Concurrency test mutation stays meaningful

`never admit more than max attempts under concurrency` must still go red when the lock is removed. Named mutation:
replace D1's upsert with `INSERT ... ON CONFLICT DO NOTHING` followed by a plain `SELECT` WITHOUT `FOR UPDATE` (no row
lock anywhere). Expected: more than 5 `Admitted`. Run it, record the red output, revert. Second mutation, aimed at
D1's transaction scope: keep the upsert but run it and `decide` as two separate `withSystemContext` calls (the lock is
released before the decision). Both are probabilistic; one recorded red each is enough, and if either does not go red
in a few runs, say so rather than claiming it.

### D4. Bcrypt-call seam on `AuthService`

Add a defaulted last constructor parameter to `AuthService`, e.g.
`verifyPassword: (String, String) => Boolean = AuthService.bcryptVerify` where `bcryptVerify(password, hash)` is
`password.isBcryptedBounded(hash)`. All three branches call `verifyPassword` (unknown email and no-hash with
`DummyHash`). The production wiring (`ApiRoutesCoreWiring`, positional through `loginThrottle`) keeps the default and
is not edited. A new spec drives `AuthService.login` on `VerifiedEmbeddedPostgres` like its siblings (for example by
extending `AuthServiceSupport`), with a recording function that delegates to the real `bcryptVerify` and records each
call's hash argument. It asserts exactly one call for: Google-only account (user with `googleId`, no password hash),
unknown email, wrong password (and, as a control, a correct password); and that the Google-only and unknown-email
calls received `AuthService.DummyHash` (catches a cheaper dummy hash or swapped arguments).
Named mutations: (a) delete the dummy call in the no-hash branch -> Google-only count 0, red; (b) delete it in the
unknown-email branch -> unknown-email count 0, red.

## Risks / Trade-offs

- D1 writes a no-op row version on a refused (locked) attempt where main wrote nothing. Not observable (same values,
  same lock duration); it adds one dead tuple per refused attempt, bounded by the request rate and reclaimed by vacuum.
- The lock-wait poll in D2 depends on `pg_stat_activity`/`pg_blocking_pids`, available to the embedded instance's
  superuser in every environment the spec runs in.
- `AuthService` grows by a few lines (348 -> ~360), under the ~400 limit.

## Planner Notes

- Self-approved: no migration (D1 needs none); the race is shown at repository level because a failed `admit` future is
  what the route maps to `500`; the executor may add a route-level assertion if `LoginLockoutRoutesSupport` makes it
  cheap.
- Self-approved: the seam is a constructor function, not a global counter, so tests in parallel cannot interfere.
- Design-gate round 1 (REFUTE) revisions applied: D2 wait detection via `pg_blocking_pids` with fail-on-timeout; specs
  run on `VerifiedEmbeddedPostgres`, not a lane DB; the bcrypt clause is a MODIFIED delta of the existing
  "Responses do not reveal whether an account exists" requirement. Also adopted: D3 transaction-scope mutation, D4
  hash-argument assertion. The lane DB `helio_hel1989` is only for anything that starts servers, not for these specs.
