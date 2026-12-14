## Why

`e2e/support/dbGuardProbe.mjs` (HEL-2049) creates `e2e_guard_probe` in both databases it is given and a `users` table
in the "other" database, then never drops any of them. Pointed at anything but a throwaway database it leaves stray
tables behind, and `e2e/README.md` does not say what it creates.

## What Changes

- The probe records which of its tables already exist before it starts, creates only the missing ones, and drops
  exactly the ones it created in a `finally`, so success and failure (a failed register, a thrown case, a failed
  create) both end with each database holding the same tables it started with. A table that existed before the run
  (for example a real `users` table) is never dropped.
- The probe user it registers is deleted by exact id in the same `finally` when registration succeeded.
- A database-backed self-test lists the public tables of both databases before and after a probe run, including a
  forced mid-probe failure, and fails if any table was added or removed; it runs from the existing
  `check:e2e-db-guard:selftest` npm script and is skipped when its databases are not configured.
- `e2e/README.md` states what the probe creates in each database and that it removes them afterwards.

## Non-goals

- No change to `e2e/support/db.cjs`, the guard it implements, or any spec/seed caller.
- No cleanup of `e2e_guard_probe`/`users` tables left in a database by a run of the old probe.
- No CI wiring: the probe and its database-backed self-test stay manual/lane tools, as today.
- HEL-2130's e2e support work is out of scope.

## Capabilities

### New Capabilities

### Modified Capabilities
- `e2e-seed-database-guard`: adds a requirement that the live guard probe leaves both databases' table sets unchanged.

## Impact

`e2e/support/dbGuardProbe.mjs`, a new `e2e/support/dbGuardProbe.selftest.mjs`, the `check:e2e-db-guard:selftest`
script in `package.json`, `e2e/README.md`. Test tooling only; no product code, schema or migration.
