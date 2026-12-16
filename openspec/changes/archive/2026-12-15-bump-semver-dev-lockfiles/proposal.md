## Why

GHSA-rfgr-cjwv-66j6 (semver, moderate: slow regular expressions when parsing a version range) was published on
2026-12-15. The root and `frontend/` lockfiles hold affected dev-only copies (6.3.1, 7.7.4, 7.8.5), so the CI
`security` job fails on every PR, whatever it changes. HEL-1577 (PR #1506) is blocked only on this.

## What Changes

- Every semver copy in the root and `frontend/` lockfiles moves to its patched version: 6.3.1 -> 6.3.2, and 7.7.4 and
  7.8.5 -> 7.8.6. All parents declare caret ranges that already admit these, so no `package.json` change or override.
- The lockfiles change only through `npm update semver --package-lock-only`, never by hand. No other package moves.
- No allowlist entry.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Dependency patch with no spec-level behavior change (`skip_specs: true`).

## Impact

- `package-lock.json` and `frontend/package-lock.json` (plus this change dir).
- Dev tooling only (babel, jest, ts-jest, typescript-eslint, eslint-plugin-react, audit-ci, sharp for PWA icon
  generation). Production audits are already green and stay green. `helio-mcp/` holds no semver.

## Non-goals

- The picomatch allowlist entries in both `.audit-ci.jsonc` files (review-by 2026-12-17).
- Deduplicating the nested semver 7.x copies, or any other dependency bump.
