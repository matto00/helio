## Standing Constraints

- [C1] Touch only `package-lock.json` (root), `frontend/package-lock.json` and `helio-mcp/package-lock.json` (plus this
  change dir); never any `package.json`, `frontend/src`, any `.audit-ci.jsonc`, or CI workflows.
- [C2] No allowlist entry for GHSA-qxr8-q827-836c or GHSA-ghv9-86vm-4v8m. Exact targets: glob 14.0.6, cross-spawn 7.1.2, minimatch 11.x 11.0.8, brace-expansion 5.0.13/2.1.8/1.1.22, path-scurry 3.0.2 (root + frontend); no override added or edited.
- [C3] Further advisory found only on a package repo (global DB 404): name it in the PR and report; never escalate or widen. An advisory that turns a CI audit step red: stop and escalate.

### Frontend

- [x] 1.1 On the unmodified base run root and frontend audit-ci; verify both exit 1 citing GHSA-qxr8-q827-836c; commit `evidence/audit-red-{root,frontend}.txt`
- [x] 1.2 Resolve glob to exactly 14.0.6 lock-only in `frontend/`; verify `node_modules/glob` is 14.0.6
- [x] 1.3 Resolve glob to exactly 14.0.6 lock-only at the root; verify every former 14.0.4 path resolves 14.0.6 (hoisting accepted)
- [x] 1.4 On base 3c2bff186 lockfiles record all six security audit steps; verify root/frontend/helio-mcp audit-ci and helio-mcp prod-only exit 1, root/frontend prod-only exit 0; commit as `evidence/audit-red2-*.txt` before the cross-spawn change
- [x] 1.5 Resolve cross-spawn to exactly 7.1.2 lock-only in root, `frontend/` and `helio-mcp/` (design Decision 5)
- [x] 1.5b Resolve every minimatch 11.x copy in root and `frontend/` to exactly 11.0.8 lock-only (Decision 6); verify the 3.1.5/5.1.9 copies are unchanged
- [x] 1.5c Resolve brace-expansion (root 5.0.13 + 2.1.8; frontend 5.0.13 + 2.1.8 + 1.1.22) and path-scurry 3.0.2 (both) lock-only (Decision 7); verify no override edited
- [x] 1.6 Diff each lockfile's `packages` entries vs base; record every changed entry (incl. root minimatch 11.0.5->11.0.8, path-scurry/lru-cache hoists)
- [x] 1.7 Re-run all six audit steps; verify exit 0; commit as `evidence/audit-green-*.txt` (replace the stale ones)

### Tests

- [x] 2.1 `npm ci` in root, `frontend/`, `helio-mcp/`; `npm ls glob cross-spawn` in each; verify glob 14.0.6 (+ test-exclude 7.2.3) cross-spawn 7.1.2 and minimatch 11.x = 11.0.8, brace-expansion 5.0.13/2.1.8/1.1.22, path-scurry 3.0.2 (`npm ls` each, root and frontend)
- [x] 2.2 `npm run build` (incl. PWA/workbox-build), `npm run lint`, `npm run typecheck`, `npm test` in `frontend/`; verify all exit 0
- [x] 2.3 helio-mcp `npm run typecheck` and `npm run build`; root `npx jest` (includes helio-mcp tests); verify exit 0
- [x] 2.4 Verify `git diff --stat` against base shows only the three lockfiles and this change dir; restore any build output
- [x] 2.5 Rewrite `files-modified.md` with the full changed-package list, gate results, the open GHSA-3924 / GHSA-c6wh (test-exclude glob 7.2.3) notes, the minimatch 11.x-only interpretation, the repo-only advisories fixed (GHSA-6jwq brace-expansion, GHSA-86h8 path-scurry, minimatch cf2h/c859/hqmv, cross-spawn w3gc) with before/after versions, and any repo-only advisory found, for the PR
