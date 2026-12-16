## Standing Constraints

- [C1] Source diff is `frontend/package.json` (the vite floor only) and `frontend/package-lock.json`, plus this change dir. Both files change only through npm.
- [C2] No `.audit-ci.jsonc` change, no allowlist entry, no override, no version change outside the table in design.md.

### Frontend

- [x] 1.1 On the unmodified base, after a clean `npm ci`, run `npx audit-ci --config .audit-ci.jsonc` in `frontend/`; verify exit 1 citing GHSA-p4f5-76q4-ffq7; commit the raw output as `evidence/audit-red-frontend.txt` before changing the lockfile
- [x] 1.2 Build the frontend on the base and keep its output in scratch for task 2.4
- [x] 1.3 Run `npm install vite@8.1.7 --save-dev` in `frontend/`; verify `frontend/package.json` changes only `^8.1.6` to `^8.1.7`
- [x] 1.4 Compare every lockfile `packages` entry with the base; verify only the design.md table and the `<root>` mirror differ and all 15 bindings remain; save `evidence/lockfile-compare.txt`
- [x] 1.5 For every moved package compare `resolved` and `integrity` with the registry, and publisher, date, install scripts and provenance with the previous version; save `evidence/registry-check.txt`

### Tests

- [x] 2.1 Clean `npm ci` at the root and in `frontend/`; verify `npm ls vite rolldown` shows 8.1.7 and 1.1.8 only, and `npm audit signatures` in `frontend/` passes
- [x] 2.2 Run all six CI audit commands (three audit-ci, three `npm audit --omit=dev --audit-level=moderate`); verify exit 0; save `evidence/audit-green.txt`
- [x] 2.3 Run `npm run lint`, `npm run format:check`, `npm run typecheck`, `npm --prefix frontend run build` and root `npm test`; verify exit 0
- [x] 2.4 Compare the base and head build output (file list, sizes, `app.html` and the landing pages); explain every difference; save `evidence/build-compare.txt`
- [x] 2.5 Start the app with `start-servers.sh`; verify the dev server is healthy and `/health` and an `/api` route reach the backend through it; save `evidence/dev-server.txt`
- [x] 2.6 Run `npm run e2e:prod-build`; verify it passes; save `evidence/e2e-prod-build.txt`
- [x] 2.7 Verify `git diff --stat` against the base matches C1; write `files-modified.md`
