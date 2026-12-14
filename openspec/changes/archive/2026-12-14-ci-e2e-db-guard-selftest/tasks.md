## Standing Constraints

(none yet)

## 1. Red first

- [x] 1.1 Create the lane DBs (`helio_hel2130` for the backend, throwaway `helio_hel2130_other`), start servers on the lane DB, and run the UNCHANGED self-tests with the strict variable and probe variables set (showing strict mode is not honoured today), plus once with `BACKEND_PORT` unset (case 3 skips, exit 0); also run the unchanged probe with `BACKEND_PORT` unset (it targets 10388) ONLY behind the executor's own 503 listener bound to 127.0.0.1:10388 (design D2 "Port-10388 hazard"; park if 10388 is in use; stop the listener by exact PID). The same guard applies to M3 in 5.2. Record which anchor the matching-user case used (`SELECT id FROM users LIMIT 1` on the lane DB). Save raw stdout/stderr verbatim as `red-before.txt` in the change dir and commit it before any implementation.

## 2. Probe: explicit port (HEL-2150)

- [x] 2.1 `e2e/support/dbGuardProbe.mjs`: refuse without `BACKEND_PORT` before any database or backend access (D4); remove the `10388` default; update the header comment.
- [x] 2.2 `e2e/support/dbGuardProbe.selftest.mjs`: add case 0 (no port -> non-zero, stderr names `BACKEND_PORT`, tables unchanged) (D4).

## 3. Strict mode and summaries (HEL-2130)

- [x] 3.1 Both self-tests: `E2E_DB_GUARD_SELFTEST_STRICT` (D2): `1` turns every skip into a failure with its reason; any other value, including set-but-empty, is exit 2 naming the variable.
- [x] 3.2 `e2e/support/dbGuard.selftest.mjs`: summary becomes `N passed, M failed, K skipped` (D2). `e2e/support/dbGuardProbe.mjs`: `DB_USER` for its `db.cjs` writes is `process.env.DB_USER ?? process.env.USER` (D2). No register fallback (D3). Keep each file under ~400 lines.

## 4. CI wiring

- [x] 4.1 `scripts/ci-e2e-db-guard-selftest.sh` (D5), executable, quoted, prints only names/counts and the wall time.
- [x] 4.2 `.github/workflows/ci.yml`: one step in `e2e-prod-build` after `e2e-setup` (D6). Check first that no other lane touches `.github/workflows` (lanes HEL-2040, HEL-2125).
- [x] 4.3 `e2e/README.md`: explicit `BACKEND_PORT` (no default), strict mode, the CI step and script.

## 5. Local proof

- [x] 5.1 Green: full strict run of `scripts/ci-e2e-db-guard-selftest.sh` against the lane backend/DB (with `PGUSER=$USER`, lane `DATABASE_URL`), raw output saved as `green-local.txt`; every case executed, 0 skipped, throwaway DB gone.
- [x] 5.2 Mutations M1-M7 (D7), each a separate run, raw output in `mutations.txt`; every mutation red, then restored (`git diff` clean apart from the change).
- [x] 5.3 `npm run check:e2e-user-cleanup`, `npm run check:openspec`, lint/format/prettier on touched files; pre-commit hook passes.

## 6. CI proof (draft PR)

- [x] 6.0 This draft PR IS the delivery PR for both HEL-2130 and HEL-2150 (marked ready at Delivery after the squash); its body states the host-job deviation (D1).
- [x] 6.1 Push the branch, open a DRAFT PR (`gh pr create --draft`, title `HEL-2130 ...`, no session link). Wait for `e2e-prod-build`; record the green step log excerpt (every case line, 0 skipped) and the step's runtime in `ci-evidence.md`.
- [x] 6.2 R1: commit+push "restore backend/.env fallback in db.cjs" break; wait for `e2e-prod-build` to finish red at the new step; record run URL and log excerpt; revert commit+push.
- [x] 6.3 R2: commit+push "remove a probe table drop" break; wait red; record; revert commit+push; wait for the green run on the revert and record it.
