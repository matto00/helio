## Why

`frontend/package-lock.json` resolves `ws` 8.21.0 (dev-only, via `jsdom@26.1.0`, `ws@^8.18.0`), inside the range of the
new high advisory GHSA-37g9-w4hg-h9qr (ws 8.0.0 to 8.22.2). The frontend `audit-ci` step of the `security` CI job
therefore fails on main and on every open PR (first seen on PR #1322 at 19:59 UTC 2026-12-01).

## What Changes

- Frontend lockfile only: move the single `node_modules/ws` entry from 8.21.0 to 8.23.1 (latest release, within
  jsdom's `^8.18.0`; 8.23.0 is the first patched release). `version`, `resolved` and `integrity` change; nothing else.
- Frontend lockfile only: move `node_modules/terser` from 5.49.0 to 5.51.4 (GHSA-6jpm-p5cq-9q44, 5.0.0-5.51.2, moderate;
  dev-only via `@rollup/plugin-terser` `^5.17.4` and Vite's `^5.16.0` peer). Already red on main alongside ws; without it
  the frontend audit-ci step stays red. Added by owner ruling 2026-12-01.
- No `package.json`, no override, no `.audit-ci.jsonc` allowlist entry.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Dependency patch with no spec-level behavior change (archive with `--skip-specs`).

## Impact

- `frontend/package-lock.json` only (plus this change dir). terser is a dev-only build minifier (Vite/workbox); `npm run build`
  is re-run. ws is a dev dependency used only by jsdom (jest test
  environment); no production bundle impact. Root and helio-mcp lockfiles contain no `ws` and are untouched.
