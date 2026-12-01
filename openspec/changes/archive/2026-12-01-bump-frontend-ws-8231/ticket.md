# HEL-1928: Bump ws in the frontend lockfile to clear GHSA-37g9-w4hg-h9qr

## Description

A new high advisory, GHSA-37g9-w4hg-h9qr, affects `ws` 8.0.0 to 8.22.2. `frontend/package-lock.json` resolves `ws` 8.21.0, a dev-only dependency through `jsdom@26.1.0` (`ws@^8.18.0`). The frontend `npm audit` in the `security` CI job now fails on every open PR. HEL-1917's PR #1322 is otherwise green and parked on it.

Origin: follow-up of HEL-1917. Owner-approved urgent hotfix lane (2026-12-01). Same shape as HEL-1909 (lockfile-only bump).

## Acceptance criteria

- `frontend/package-lock.json` resolves `ws` to a fixed version (8.23.x or later within `^8.18.0`). Only the lockfile changes, unless a manifest change is unavoidable; if so, say why.
- `npm audit` in `frontend/` is red on main for this advisory and green after the change; the root and helio-mcp audits stay green.
- The frontend jest suite still passes; jsdom is the only consumer.
- (Scope added by owner ruling 2026-12-01, escalation HEL-1928-1796158259484-58efec) `frontend/package-lock.json` also resolves `terser` to exactly 5.51.4 (GHSA-6jpm-p5cq-9q44, terser 5.0.0-5.51.2, moderate, already present on main), lockfile-only, so the frontend audit-ci step goes green. Red/green audit evidence and a mutation are recorded for terser as for ws; the PR names both advisories.

## Notes

- Name any further advisory in the PR; one that turns a CI audit red escalates.
