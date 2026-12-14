# HEL-2130: CI: run the e2e db-guard selftest on every PR

## Description

HEL-2049 added `npm run check:e2e-db-guard:selftest`. It proves the e2e database helpers refuse when no database URL
is set, refuse a database that is not the backend's, and never echo credentials. Today it only runs locally. CI
exercises the helpers only indirectly, through the e2e specs, so a change that weakens the guard could pass CI.

This run also absorbs HEL-2150 (driver scope note, 2026-12-14), filed after HEL-2129 merged (58394794f):

1. `check:e2e-db-guard:selftest`, including `e2e/support/dbGuardProbe.selftest.mjs`, is not run by CI or any hook,
   so a regression in the probe goes unnoticed until someone runs it by hand.
2. `e2e/support/dbGuardProbe.mjs` defaults `BACKEND_PORT` to `10388`, the port HEL-2049's lane happened to use. A
   manual run with no exported port talks to whatever backend is listening there.

Both tickets ship in ONE PR; HEL-2150 is closed with a comment naming the PR when it merges.

## Acceptance criteria (HEL-2130)

- CI runs `npm run check:e2e-db-guard:selftest` on every PR, in a job that has a Postgres database, so the
  database-backed cases run as well as the ones that need no database.
- A deliberate break of the guard (for example, restoring the `backend/.env` fallback) fails that CI step.
- The job's added runtime is stated in the PR.

## Acceptance criteria (HEL-2150)

- The probe self-test runs in CI, in the job that already runs the e2e support selftests, against throwaway databases
  it creates and drops. Prove the wiring by breaking the probe once and showing CI go red.
- The probe refuses to run without an explicit backend port and says which variable to set. No default port remains.
- `e2e/README.md` matches.

## Driver requirements (claims verified at Planning)

- A CI step that passes because every case SKIPPED proves nothing: the CI step must run the database-backed cases and
  fail if any case skips. The PR shows the CI step's log with the cases executed, not skipped.
- Red proof per ticket ON CI: push a deliberate break on the PR branch (HEL-2130: restore the `backend/.env`
  fallback in `db.cjs`; HEL-2150: remove a probe table drop), link the red run, then revert.
- State the job's added runtime in the PR.
