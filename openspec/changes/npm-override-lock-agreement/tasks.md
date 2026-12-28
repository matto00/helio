## 1. Check, red first

- [x] 1.1 Write `scripts/check-npm-lock.mjs` and `scripts/check-npm-lock.selftest.mjs` (design decisions 2 and 4); add `check:npm-lock` and `check:npm-lock:selftest` to `package.json`.
- [x] 1.2 Run `check:npm-lock` with the override still in place and save the failing output verbatim as `evidence/red-main.txt`.

## 2. Fix

- [x] 2.1 Remove the `minimatch@3.1.5` override from the root `package.json`. Confirm that no lock file changes.
- [x] 2.2 Save `check:npm-lock` passing as `evidence/green.txt`.
- [x] 2.3 In scratch: `npm ci --ignore-scripts` for #1615's three trees fails in the root with its own files and passes with this override removed. Save the output as `evidence/bundle-install.txt`.
- [x] 2.4 `audit-ci` for the three trees passes, and `npm ls brace-expansion` shows 1.1.22 under `minimatch`. Save as `evidence/audit.txt`.

## 3. Wire and document

- [x] 3.1 Run both scripts in the `frontend` job of `ci.yml`, next to `check:dependabot`.
- [x] 3.2 `docs/dependency-management.md`, manual triage runbook: an override does not change an existing lock entry, and neither does `npm install`; delete the entries it covers from the lock file, run `npm install`, then `npm run check:npm-lock`. When a patched release is inside the range the parent asks for, `npm update <package>` is enough and no override is needed. In "When a bundle is red": what the "does not satisfy" install error means. Name the check in "CI CVE gate" or beside it.
- [x] 3.3 Commit with the hooks on.
