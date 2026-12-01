## Standing Constraints

- [C1] Touch only `frontend/package-lock.json` (plus this change dir); never any `package.json`, override, `.audit-ci.jsonc`, CI workflow, or other lockfile.
- [C2] No allowlist entry for GHSA-37g9-w4hg-h9qr. Target ws exactly 8.23.1.
- [C4] terser exactly 5.51.4 lock-only in `frontend/`; no allowlist entry for GHSA-6jpm-p5cq-9q44 (owner ruling 2026-12-01).
- [C3] Further advisory found only in repo data: name it in the PR; an advisory that turns a CI audit step red: stop and escalate.

### Red

- [x] 1.1 `nice -n 19 npm ci` in root, `frontend/`, `helio-mcp/` on the unmodified base (b781a1939)
- [x] 1.2 Run all six `security` audit steps on the base; verify frontend audit-ci exits non-zero citing GHSA-37g9-w4hg-h9qr; commit outputs as `evidence/audit-red-{root,frontend,helio-mcp}-{auditci,prod}.txt` with exit codes, before any lockfile edit

### Fix

- [x] 2.1 Resolve ws to exactly 8.23.1 lock-only in `frontend/`; verify `node_modules/ws` is 8.23.1
- [x] 2.2 Verify `git diff` of `frontend/package-lock.json` changes only the `node_modules/ws` entry (version/resolved/integrity)
- [x] 2.3 Mutation check: temporarily restore 8.21.0 lockfile entry, confirm frontend audit-ci is red again, then restore 8.23.1
- [x] 2.4 Re-run all six audit steps; verify exit 0; commit as `evidence/audit-green-*.txt`; `npm ls ws` in frontend as `evidence/npm-ls-frontend.txt`

### Fix (terser, owner ruling 2026-12-01)

- [x] 2.5 Resolve terser to exactly 5.51.4 lock-only in `frontend/` (`npm update terser`); verify `npm ls terser` shows 5.51.4 everywhere; diff only touches `node_modules/terser` (list any dependency-block change)
- [x] 2.6 Mutation: restore terser 5.49.0 entry, confirm frontend audit-ci red citing GHSA-6jpm-p5cq-9q44, restore 5.51.4 (`evidence/mutation-terser-frontend-auditci.txt`)
- [x] 2.7 Re-run all six audit steps after both bumps; verify every one exits 0; overwrite `evidence/audit-green-*.txt`; `npm ls terser` as `evidence/npm-ls-terser-frontend.txt`

### Tests

- [x] 3.1 `nice -n 19 npm ci` in `frontend/`, then `npm test` (jest, 3 workers) in `frontend/`; verify exit 0
- [x] 3.1b `npm run build` in `frontend/` (terser minifies the bundle); verify exit 0; restore any build output
- [x] 3.2 Verify `git diff --stat` against base shows only `frontend/package-lock.json` and this change dir
- [x] 3.3 Write `files-modified.md` with the changed entry, gate results, and any repo-only advisory noted, for the PR
