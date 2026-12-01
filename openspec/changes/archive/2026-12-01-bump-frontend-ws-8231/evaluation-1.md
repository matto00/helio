## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 6f3f4b42d4ccee787b3be97431962bab39f9cd84
Review base (live-resolved): b781a193998cf12d126e1e9150fa253191a1c8f9

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (ws fixed, lockfile-only): `frontend/package-lock.json` `node_modules/ws` 8.21.0 -> 8.23.1 (version/resolved/integrity only). No manifest change.
- AC2 (frontend audit red on base, green after; root/helio-mcp stay green): red commit 3d71e443b adds evidence only (no lockfile change), and `audit-red-frontend-auditci.txt` ends `# exit code: 1` citing GHSA-37g9-w4hg-h9qr and GHSA-6jpm-p5cq-9q44. All six `audit-green-*.txt` end `# exit code: 0`. I re-ran all six myself (below): all green.
- AC3 (jest passes): re-run myself, green.
- AC4 (terser exactly 5.51.4, lock-only, red/green and mutation evidence): `node_modules/terser` 5.49.0 -> 5.51.4 (version/resolved/integrity only). `npm ls terser` shows 5.51.4 everywhere (vite direct and deduped under @rollup/plugin-terser).
- Mutations: `mutation-ws-frontend-auditci.txt` cites GHSA-37g9-w4hg-h9qr only (plus the allowlisted picomatch GHSA-fc5q-39xc-vjpf), exit 1. `mutation-terser-frontend-auditci.txt` cites GHSA-6jpm-p5cq-9q44 only (plus the allowlisted picomatch), exit 1. Each cites its own advisory.
- Scope: `git diff --stat base...HEAD` touches only `frontend/package-lock.json` (12 lines: the two entries) and `openspec/changes/bump-frontend-ws-8231/`. No package.json, override, `.audit-ci.jsonc`, workflow or other lockfile change.
- CONSTRAINTS C1-C4 (workflow-state.md): all honored. No allowlist entry for either advisory, versions are exact, and no further advisory turned a CI audit red.
- tasks.md: every item is checked and matches the diff and evidence.

### Phase 2: Code Review — PASS
Gates I re-ran myself in WORKTREE_PATH at HEAD 6f3f4b42d (outputs in .concertino/scratch/HEL-1928/eval-*.txt):
- `frontend: nice -n 19 npm ci`: exit 0
- `frontend: npx audit-ci --config .audit-ci.jsonc`: exit 0, "Passed npm security audit". The only advisory reported is the allowlisted GHSA-fc5q-39xc-vjpf.
- `frontend: npm audit --omit=dev --audit-level=moderate`: exit 0
- `root: npx audit-ci --config .audit-ci.jsonc`: exit 0. `root: npm audit --omit=dev`: exit 0
- `npx audit-ci --config helio-mcp/.audit-ci.jsonc --directory helio-mcp`: exit 0. `helio-mcp: npm audit --omit=dev`: exit 0
- `frontend: npm ls ws terser`: jsdom@26.1.0 > ws@8.23.1. terser@5.51.4 (vite) and terser@5.51.4 deduped (@rollup/plugin-terser). Exit 0.
- `frontend: nice -n 19 npx jest --maxWorkers=3`: 958/958 suites, 11205/11205 tests, exit 0
- `npm --prefix frontend run build`: exit 0
- `npm run lint`: exit 0. `npm run format:check`: exit 0
- `git status --porcelain` after the gates: clean

The change is lockfile-only, so the CONTRIBUTING.md and DESIGN.md code rules have nothing to apply to. Integrity hashes are registry-format sha512 for the stated tarballs.

### Phase 3: UI Review — N/A
No UI-affecting files changed (the only `frontend/**` change is the dev-dependency lockfile). The orchestrator directed that no servers be started.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- The PR body should name both advisories (GHSA-37g9-w4hg-h9qr, GHSA-6jpm-p5cq-9q44), as AC4 requires. It should also note that the picomatch GHSA-fc5q-39xc-vjpf allowlist entry is unchanged.
