# HEL-2163: CI security red on every PR: clear semver GHSA-rfgr-cjwv-66j6 in the root and frontend lockfiles

## Description

GHSA-rfgr-cjwv-66j6 (semver, moderate, slow regular expressions when parsing a version range) was published on 2026-12-15 at 21:16 UTC. The CI `security` job now fails, first seen on PR #1506 (HEL-1577), which changes no dependencies. Any Helio PR should fail the same way until this is fixed.

The affected copies are dev-only. The root and `frontend/` lockfiles hold semver 6.3.1, 7.7.4 and 7.8.5. `helio-mcp/` has none.

Fixed versions: 5.7.3, 6.3.2 and 7.8.6, all released on 2026-11-02.

Handled before as HEL-1909 and HEL-1986.

## Acceptance criteria

- No semver copy in the root, `frontend/` or `helio-mcp/` lockfile is in the affected ranges.
- The fix is a lockfile-only bump within the existing version ranges. Use an npm override only if a parent pins an affected version, and record why.
- No allowlist entry is added.
- The audit-ci steps and the production-only audits pass on this PR's CI.
- Lint, the frontend build and the tests still pass. No unrelated package changes version.
