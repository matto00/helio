# HEL-2129: e2e: make dbGuardProbe drop the tables it creates, and document them

## Description

`e2e/support/dbGuardProbe.mjs` was added by HEL-2049. It leaves two tables behind:

* an `e2e_guard_probe` table in the backend under test's database;
* an empty `users` table in the "other" database, which `e2e/README.md` does not mention.

On a lane database this is harmless. Run against a shared database, it leaves a stray table there.

## Acceptance criteria

- [ ] The probe drops every table it creates, on success and on failure.
- [ ] `e2e/README.md` says what the probe creates in each database, and that it removes those tables afterwards.
- [ ] A run of the probe leaves no new table in either database.

## Origin

origin_kind: followup
origin_ticket: HEL-2049 (bd51630fc; archived change openspec/changes/archive/2026-12-13-e2e-seed-db-backend-guard)
