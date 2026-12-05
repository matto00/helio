## Standing Constraints

- [C1] Touch only root and `frontend/` `package.json` (the `overrides` block) and their lockfiles, plus this change
  dir. No `.audit-ci.jsonc`, CI workflow, helio-mcp, or source change. Lockfiles change only through npm commands.
- [C2] No allowlist entry for GHSA-c6wh-w8c3-cv3g; no ts-jest/jest/babel-plugin-istanbul version change.
- [C3] Every new lockfile entry must be outside every moderate+ advisory and at least two weeks old: resolve with
  `--before=2026-11-13` (test-exclude 7.0.2, glob 14.0.6, minimatch 11.0.8, brace-expansion 5.0.13).

### Frontend

- [x] 1.1 On the unmodified base run root and frontend audit-ci; verify both exit 1 citing GHSA-c6wh-w8c3-cv3g; commit `evidence/audit-red-{root,frontend}.txt`
- [x] 1.2 Record the baseline coverage file set (design Decision 4) for the chosen frontend and root test files; commit as `evidence/coverage-files-before-{frontend,root}.txt`
- [x] 1.3 Add the test-exclude override (Decision 1) to `frontend/package.json`; run `npm install --package-lock-only --before=2026-11-13` in `frontend/`
- [x] 1.4 Add the same override to the root `package.json`; run `npm install --package-lock-only --before=2026-11-13` at the root
- [x] 1.5 Diff each lockfile's `packages` entries vs base and list every changed entry; it must equal Decision 2's exact per-lockfile list (incl. the root `license` sync); anything else is a stop
- [x] 1.6 `npm ci` at the root and in `frontend/`; verify `npm ls glob minimatch test-exclude`: test-exclude 7.0.2, no glob 7.x, no minimatch 10.x

### Tests

- [x] 2.1 Record test-exclude 7's glob/minimatch require lines; verify resolution from `babel-plugin-istanbul` gives test-exclude 7.0.2, and from test-exclude glob 14.0.6 and minimatch 11.0.8 (root and frontend)
- [x] 2.2 Re-run the coverage commands; verify the file sets equal the 1.2 baselines and are non-empty; commit `evidence/coverage-files-after-*.txt`
- [x] 2.3 Run all six CI security audit commands; verify exit 0; commit `evidence/audit-green-*.txt`
- [x] 2.4 Root `npx jest` and frontend `npm test`, `npm run lint`, `npm run typecheck`; verify exit 0
- [x] 2.5 Verify `git diff --stat` vs base shows only the four package files and this change dir; write `files-modified.md` with the changed-package list, gate results and the option chosen with its reason (for the PR body / HEL-1910 note)
