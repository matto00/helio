- `frontend/package-lock.json` — only the `node_modules/ws` entry (8.21.0 -> 8.23.1, GHSA-37g9-w4hg-h9qr) and the `node_modules/terser` entry (5.49.0 -> 5.51.4, GHSA-6jpm-p5cq-9q44; owner ruling 2026-12-01). Each changed in version/resolved/integrity only (6 lines total); no other hunk, no package.json, allowlist, override or workflow change.

## Gate results (fresh, all exit 0 unless noted)
- Base (red): frontend `audit-ci` exit 1 citing GHSA-37g9-w4hg-h9qr (and GHSA-6jpm-p5cq-9q44); the other five steps exit 0 (`evidence/audit-red-*.txt`, committed before the lockfile edit).
- Mutation: ws entry alone restored to 8.21.0 -> frontend audit-ci exit 1, cites only GHSA-37g9-w4hg-h9qr (`evidence/mutation-ws-frontend-auditci.txt`); terser entry alone restored to 5.49.0 -> exit 1, cites only GHSA-6jpm-p5cq-9q44 (`evidence/mutation-terser-frontend-auditci.txt`).
- Green: all six audit steps (root/frontend/helio-mcp audit-ci and `npm audit --omit=dev --audit-level=moderate`) exit 0 (`evidence/audit-green-*.txt`).
- `npm ls ws` -> jsdom@26.1.0 > ws@8.23.1; `npm ls terser` -> 5.51.4 everywhere (`evidence/npm-ls-frontend.txt`, `evidence/npm-ls-terser-frontend.txt`).
- `npm ci` + jest `--maxWorkers=3` in frontend/: 958 suites, 11205 tests passed, exit 0. `npm run build`: exit 0, no tracked build output changed.

## Notes
- ws and terser are both dev-only here, so the `--omit=dev` audits cannot see them; the red-to-green proof is the frontend `audit-ci` step alone.
- The picomatch advisory GHSA-fc5q-39xc-vjpf remains allowlisted (existing HEL-1751 entry, unchanged). No other advisory appears only in repo data.
