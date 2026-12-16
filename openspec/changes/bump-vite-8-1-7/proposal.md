## Why

GHSA-p4f5-76q4-ffq7 (Vite, critical: a network-exposed dev server permits remote code execution) was published on
2026-12-16. `frontend/package-lock.json` holds Vite 8.1.6, so the CI `security` job fails on every PR.

## What Changes

- Vite moves 8.1.6 -> 8.1.7, the first patched 8.1 release, and its floor in `frontend/package.json` rises from `^8.1.6`
  to `^8.1.7` so a later re-resolve cannot return to an affected version.
- rolldown, its platform bindings and the one package those bindings pin move with it. Nothing else moves.
- No allowlist entry and no override.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Dependency patch with no spec-level behavior change (`skip_specs: true`).

## Impact

- `frontend/package.json` (one line) and `frontend/package-lock.json`, plus this change dir.
- Vite is the dev server and the production bundler, so the shipped bundle may change; the build output is compared.

## Non-goals

- Vite 8.2 or later, Dependabot PR #1448, the picomatch allowlist entries, and HEL-1859's HTML build files.
