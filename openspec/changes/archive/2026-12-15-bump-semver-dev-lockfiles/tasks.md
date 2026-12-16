## Standing Constraints

- [C1] Source diff is `package-lock.json` and `frontend/package-lock.json` only, plus this change dir. Lockfiles change only through npm commands.
- [C2] No `.audit-ci.jsonc` change, no allowlist entry, no override, no version change to any package other than semver.

### Frontend

- [x] 1.1 On the unmodified base run the root and frontend `npx audit-ci --config .audit-ci.jsonc`; verify both exit 1 citing GHSA-rfgr-cjwv-66j6; commit the raw output as `evidence/audit-red-{root,frontend}.txt` before changing a lockfile
- [x] 1.2 Run `npm update semver --package-lock-only --ignore-scripts` at the root and in `frontend/`
- [x] 1.3 Compare name+version of every `packages` entry in both lockfiles with the base commit; the only differences are the 14 semver entries in design.md; commit the output as `evidence/lockfile-compare.txt`
- [x] 1.4 Compare `resolved` and `integrity` of every semver entry with `npm view semver@<v> dist`; commit as `evidence/registry-check.txt`

### Tests

- [x] 2.1 `npm ci` at the root and in `frontend/`; verify `npm ls semver` shows only 6.3.2 and 7.8.6
- [x] 2.2 Run all six CI audit commands (three audit-ci, three `npm audit --omit=dev --audit-level=moderate`); verify exit 0; commit `evidence/audit-green.txt`
- [x] 2.3 Run `npm run lint`, `npm run typecheck`, `npm --prefix frontend run build`, `npm run format:check` and root `npm test` (root and frontend jest); verify exit 0
- [x] 2.4 Verify `git diff --stat` against the base shows only the two lockfiles and this change dir; write `files-modified.md`
