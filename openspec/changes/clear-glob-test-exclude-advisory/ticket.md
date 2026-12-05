# HEL-1986: CI security red on main: clear glob GHSA-c6wh-w8c3-cv3g (test-exclude glob 7.2.3, now moderate)

## Description

GHSA-c6wh-w8c3-cv3g (glob) is now in GitHub's global advisory database at **moderate**. The CI `security` job fails on
every PR, and main's last green run predates it. HEL-1910 anticipated this case.

The only flagged copy is glob 7.2.3, which jest's coverage path pulls in: `ts-jest`/`@jest/transform` >
`babel-plugin-istanbul` > `test-exclude@6.0.0` > `glob@7.2.3`. It is a dev-only dependency: the production-only
`npm audit --omit=dev` still passes. The root and `frontend/` lockfiles are flagged; `helio-mcp/` is not.

This ticket covers the glob item only. HEL-1910's minimatch item stays with HEL-1910 (that bump is not allowed before
2026-12-14).

## Acceptance criteria

- The root and `frontend/` audit-ci steps and the production-only audits pass on this PR's CI.
- The fix is a newer `test-exclude`/`babel-plugin-istanbul`, an npm override, or, only if neither works, a time-boxed
  allowlist entry with a written justification (the existing `.audit-ci.jsonc` convention). It must not be a permanent
  allowlist entry.
- Coverage (`npm test -- --coverage` or whatever path uses `test-exclude`) still works after the change.
- The choice and its reason are recorded on HEL-1910.

## Driver brief (owner ruling 2026-12-04, relayed by the driver; claims to verify)

- Fix on main in its own small PR so HEL-1961 (PR #1370) can merge main and pass CI. Keep scope tight.
- Preferred order: (1) test-exclude 7.x with patched glob via lockfile update or override, if babel-plugin-istanbul
  accepts it; (2) glob override for test-exclude only; (3) only if neither works, a time-boxed allowlist entry.
- Close only HEL-1986 by keyword. Record the choice and reason for HEL-1910 in the PR body (the driver posts it).
- Lockfile changes via npm commands, never hand-edited; the lockfile diff touches only this dependency chain.
