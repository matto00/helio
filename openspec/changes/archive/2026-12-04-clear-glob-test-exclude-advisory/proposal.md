## Why

GHSA-c6wh-w8c3-cv3g (glob <= 14.0.5, moderate) reached GitHub's global advisory database on 2026-12-04. The root and
`frontend/` lockfiles both hold `node_modules/test-exclude/node_modules/glob` 7.2.3 (jest coverage path:
`@jest/transform` > `babel-plugin-istanbul` 7.0.1 > `test-exclude` 6.0.0 > `glob` ^7.1.4), so the CI `security` job's
root and frontend `audit-ci` steps fail on main and every PR. HEL-1961 (PR #1370) is blocked only on this.

## What Changes

- Root and `frontend/` `package.json` `overrides`: one entry,
  `"test-exclude": {".": "^7.0.2", "glob": "^14.0.6", "minimatch": "^11.0.8"}`. test-exclude 7.0.2 is the newest 7.x
  (named-export glob/minimatch API; babel-plugin-istanbul 8.x, unchanged code, already requires it upstream). Its own
  ranges are not enough: glob ^10.4.1 is inside GHSA-c6wh, and minimatch ^10.2.2 resolves 10.2.6, inside the moderate
  GHSA-c859-jr93-m5j4 and GHSA-g3hv-75wg-m249 (no 10.x is patched). glob 14.0.6 and minimatch 11.0.8 are the versions
  already in both lockfiles.
- Root and `frontend/` lockfiles re-resolved by npm with `--before=2026-11-13` (HEL-1910's two-week age rule), never
  hand-edited. Expected movement: test-exclude 6.0.0 -> 7.0.2, its nested glob 7.2.3 (and glob-7-only dependencies)
  removed, test-exclude's minimatch 3.1.5 -> 11.0.8; root only, a nested brace-expansion 5.0.13 for that minimatch.
- No allowlist entry. npm's suggested fix (a semver-major ts-jest downgrade) is rejected.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Dependency patch with no spec-level behavior change (`skip_specs: true`).

## Impact

- `package.json`, `package-lock.json`, `frontend/package.json`, `frontend/package-lock.json` (plus this change dir).
- Dev-only: jest coverage instrumentation (`babel-plugin-istanbul`'s `shouldInstrument` check). Production audits are
  already green and stay green. `helio-mcp/` is not affected.

## Non-goals

- HEL-1910's minimatch 11.x item (GHSA-3924; no bump before 2026-12-14). This change bumps no minimatch version: it
  reuses 11.0.8 for one more path, under a caret so HEL-1910's later lockfile-only bump to 11.0.10 covers it too.
- Any ts-jest/jest/babel-plugin-istanbul version change; test-exclude 8.x; glob 14.0.7/15.x.
- Any `.audit-ci.jsonc` change.
