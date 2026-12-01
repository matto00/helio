## Why

V150's `helio_dashboard_write_access` (like V129's and V137's lock functions) is revoked from PUBLIC and granted only to
the migrating role. Production's app role is the migrating role, so it can call them; the test harnesses instead run app
queries as a separate non-superuser role, and only some of them grant that role EXECUTE. 28 of 57 harnesses that grant
table privileges to a test role grant no EXECUTE at all, so the next write path that calls such a function fails with
`42501` in some specs and not others (HEL-1898 hit this in `DashboardLayoutRepairRlsSpec`). Separately, the synced
`dashboard-editor-grant-recheck` spec says a fresh form append answered `200`; the route answers `201`.

## What Changes

- New test helper `com.helio.testsupport.RlsTestRoleGrants`: grants a test role EXECUTE on every function in schema
  `public`, checks the grant took, and (for harnesses at V150 or later) calls `helio_dashboard_write_access` as that role.
- Every RLS harness (enumerated in design.md) grants EXECUTE to each of its app-path test roles through the helper; the
  ad-hoc `GRANT EXECUTE ... TO <test role>` lines (all-functions and per-function) are removed. Existing
  `GRANT EXECUTE ... TO helio_privileged` lines stay.
- A source-scan guard spec fails when test code grants table privileges to a test role without the helper, or issues
  `GRANT EXECUTE` to a role other than `helio_privileged` itself.
- The synced spec's "Form submit racing a dashboard delete" scenario says `201` for a fresh append.

## Non-goals

- No migration, no production code change, no change to which tables a harness grants.
- The archived HEL-1898 design.md is left as is.
- `helio_privileged` grants are unchanged.

## Capabilities

### New Capabilities

### Modified Capabilities
- `dashboard-editor-grant-recheck`: the delete-race scenario's "before" answer reads `201` (text correction only).

## Impact

Test code only under `backend/src/test/scala` (about 57 harness files plus the new helper and guard), and one
scenario line in `openspec/specs/dashboard-editor-grant-recheck/spec.md` via the delta.
