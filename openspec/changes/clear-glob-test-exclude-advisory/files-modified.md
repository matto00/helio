- `package.json` — `overrides."test-exclude"` = `{".": "^7.0.2", "glob": "^14.0.6", "minimatch": "^11.0.8"}`
- `frontend/package.json` — same override
- `package-lock.json` — re-resolved by `npm install --package-lock-only --before=2026-11-13` (root `license` metadata sync ISC -> GPL-3.0-only; removed hoisted fs.realpath, inflight, once, path-is-absolute, wrappy and test-exclude's nested glob 7.2.3; test-exclude 6.0.0 -> 7.0.2; added test-exclude nested minimatch 11.0.8 and brace-expansion 5.0.13)
- `frontend/package-lock.json` — same command (removed hoisted concat-map, fs.realpath, inflight, once, path-is-absolute, wrappy; test-exclude 6.0.0 -> 7.0.2; removed nested glob 7.2.3, minimatch 3.1.5, brace-expansion 1.1.22, balanced-match 1.0.2). Both lockfile diffs equal design Decision 2's list exactly; no other `packages` or top-level change.
- `openspec/changes/clear-glob-test-exclude-advisory/` — tasks checked off, `evidence/` transcripts (red/green audits, coverage file sets), this file

## Option chosen (for the PR body / HEL-1910 note)

Option 1: test-exclude 7.0.2 via an npm override, with glob and minimatch children overridden to the versions each lockfile already holds (glob 14.0.6, minimatch 11.0.8). Reason: test-exclude 6.0.0 uses glob 7's default-export callback API and minimatch's default export (removed in glob >= 9 / minimatch >= 9), so option 2 (glob override on test-exclude 6) cannot work; 7.x uses the named `glob`/`minimatch` exports, and babel-plugin-istanbul 8.0.0's identical `lib/index.js` shows upstream runs this plugin code on test-exclude 7. No allowlist entry (a patched resolution exists). HEL-1910 note: test-exclude's minimatch moves 3.1.5 -> 11.0.8, a version both lockfiles already held (no new version); this new 11.0.8 path (via `^11.0.8`) is covered by HEL-1910's later bump; the minimatch GHSA-3924 item itself is untouched.

## Gate results (all fresh, exit 0)

- Red: base `audit-ci` root and frontend exit 1 on GHSA-c6wh-w8c3-cv3g (`evidence/audit-red-*.txt`, committed first).
- Green after `npm ci`: audit-ci root, frontend, helio-mcp and `npm audit --omit=dev --audit-level=moderate` root, frontend, helio-mcp all `exit=0` (`evidence/audit-green-*.txt`).
- `npm ls`: test-exclude 7.0.2, glob 14.0.6 only, no minimatch 10.x, no glob 7.x (remaining minimatch 3.1.5 root / 5.1.9 frontend are pre-existing).
- Resolution: from babel-plugin-istanbul -> test-exclude 7.0.2; from test-exclude -> glob 14.0.6, minimatch 11.0.8 (root and frontend); test-exclude 7 requires `const { glob } = require('glob')` and `const { minimatch } = require('minimatch')`.
- Coverage file sets before == after, non-empty (frontend 6 keys, root 3 keys).
- Root `npx jest`: 127 suites / 1288 tests pass. Frontend `npm test`: 1096 suites / 11361 tests pass. Frontend lint and typecheck exit 0.
