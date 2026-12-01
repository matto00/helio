## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD b781a193998cf12d126e1e9150fa253191a1c8f9 (base, change dir untracked).

### What I verified (with evidence)
- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/bump-ws-frontend-lockfile/hel-1928`.
- Claim "ws appears once in frontend lockfile at 8.21.0, dev": `frontend/package-lock.json:14274-14278` is `node_modules/ws` 8.21.0, `"dev": true`. Only other `"ws"` string is jsdom's requirement `"ws": "^8.18.0"` at line 9209 (`node_modules/jsdom` 26.1.0 at line 9184). Confirmed.
- Claim "root and helio-mcp lockfiles have no ws": grep for `/ws"` and `"ws"` in `package-lock.json` and `helio-mcp/package-lock.json` returned nothing. Confirmed.
- Claim "six audit steps": `.github/workflows/ci.yml:541-579` has audit-ci for root (543), frontend (545-548, `working-directory: frontend`), helio-mcp via `--directory` (554), and three `npm audit --omit=dev --audit-level=moderate` steps (567/573/579). Matches design Context.
- Target version: `npm view ws versions` ends 8.22.2, 8.23.0, 8.23.1, so 8.23.1 is latest; advisory range (to 8.22.2 per ticket) makes 8.23.0 first fixed. 8.23.1 is within `^8.18.0`, so no manifest change or override is needed. `npm view ws@8.23.1 engines peerDependencies peerDependenciesMeta` are identical to the 8.21.0 lock entry (node >=10.0.0, optional bufferutil/utf-8-validate), so the diff should be limited to version/resolved/integrity as the proposal claims.
- `frontend/.audit-ci.jsonc` allowlist contains no ws entry; plan forbids adding one (C2). `*.log` is gitignored (`.gitignore:27`), so committing evidence as `.txt` is correct.
- AC coverage: AC1 (lockfile resolves fixed ws, lockfile only) -> tasks 2.1, 2.2, 3.2; AC2 (red on main, green after, root/helio-mcp stay green) -> 1.2, 2.3, 2.4; AC3 (jest passes) -> 3.1; "name further advisory / escalate" note -> C3 + design Decision 4 + 3.3. No uncovered AC, no scope drift.
- No placeholders/TBDs; no contract/schema impact (dependency-only, `--skip-specs` justified). Gate-chain checklist N/A is correct (no husky/hook file touched).

### Verdict: CONFIRM

### Non-blocking notes
- Decision 1 names two mechanisms ("`npm update ws`" or a `--package-lock-only` install equivalent). `npm install ws@8.23.1` (even with `--no-save`) risks adding ws as a direct dep in some npm versions; prefer `npm update ws` (or `npm update ws --package-lock-only`) and rely on task 2.2's diff guard. The guard makes either path safe.
- Task 1.1 runs `npm ci` in `helio-mcp/` although CI audits helio-mcp from its lockfile only; harmless, just unnecessary.
- The frontend production-only audit cannot see ws (dev-only), so the red/green signal for this advisory is the frontend audit-ci step specifically; evidence should make that explicit.
