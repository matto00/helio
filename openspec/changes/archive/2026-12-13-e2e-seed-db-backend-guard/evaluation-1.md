## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `d7f4cc2a79de7a3f06f8c2f06fe541d856e597f5` (red probe 8962fdc77, implementation d7f4cc2a7) against base
`fda8dbe48e5c5fb0192e76372fbb832882564539`, which `resolve-review-base.sh` resolved live.

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (fail loudly before writing on a database other than the backend's): met in two layers.
  `db.cjs:68-79`: the connection comes from `E2E_DATABASE_URL || DATABASE_URL` and `DB_USER`/`DB_PASSWORD` in the
  process environment only. A missing URL throws `NO_URL_MESSAGE` before `exec` is reached. `db.cjs:89-97,131`: an
  anchored call runs a `DO` guard in the same psql stdin under `ON_ERROR_STOP=1`. When the backend-registered user is
  missing, the guard raises and psql stops before the caller's SQL runs. Calls that are not test-scoped must declare
  `unanchored: "<reason>"`. A call that passes neither or both throws before spawn (`db.cjs:123-129`).
- AC2 (red/green): `red-probe-output.txt` (committed in 8962fdc77, before the implementation) shows the old helper
  writing into `helio_hel2049_other` with the URL unset and with a foreign URL. `green-probe-output.txt` shows both
  cases refusing with row counts unchanged, and the matching URL writing. I re-proved the refusal paths independently
  through the selftest's database-backed cases on the lane DB.
- AC3: `e2e/README.md` has a new section, "How the e2e helpers pick their database (HEL-2049)", and the HEL-1301
  paragraph is corrected.
- Tasks 1.1–5.1 are all checked, and each matches the diff. Spec deltas match the behaviour. There is no scope creep:
  every touched file is a helper caller or evidence.
- Constraints: C17 is honoured. The red run used a scratch copy beside a fixture. The selftest's `backend/.env` case
  copies the module into a `mkdtemp` root beside a sentinel fixture. The mutations go through the `exec` spy. No file
  in the diff can resolve the real `backend/.env` for a database key: `readUploadsEnv` filters to `UPLOADS_KEYS`
  (`db.cjs:27,42`). C16 is honoured: `dbGuard.selftest.mjs` is 295 lines and `db.cjs` is 167, both under the
  ~400-line binding limit.

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates I ran myself in WORKTREE_PATH. No `frontend/**` or `backend/**` file changed, so the configured gates do not
strictly apply. I ran the relevant ones anyway:

- `npm run lint`: exit 0. `npm run format:check`: exit 0. `npm run typecheck` (frontend): exit 0.
- `tsc --noEmit -p e2e/tsconfig.json`: exit 0. This config has `allowJs`, so the JSDoc options type in `db.cjs` is
  enforced on the TS callers.
- `helio-mcp` `npm run typecheck`: exit 0. This covers the seam scripts' cast `psql` type, which is now the options
  shape.
- `check:e2e-db-guard:selftest`: 15/15 with no URL exported (the database-backed cases are skipped), and 19/19 with
  the lane DB exported.
- `check:e2e-user-cleanup-core:selftest` 62/62, `check:e2e-user-cleanup:selftest` 11/11, `check:e2e-user-cleanup`
  clean (441 files), `check:prune-orphan-conversations:selftest` 18/18.

I ran four mutations myself to check the selftest can fail. Each was a scratch copy under
`.concertino/scratch/HEL-2049/evalmut`, which I removed afterwards. Mutation A sat beside a fixture `.env` that names
only an `.invalid` host, and every case that could reach the fallback uses the spy.

| Mutation | Result |
|---|---|
| A. Restore the `backend/.env` URL fallback | 5 FAIL (spawn on the env-file URL) |
| B. Drop the guard (`input = sql`) | 4 FAIL (the foreign write lands; the guard is not before the SQL) |
| C. Drop `urlParts` from the scrub list | 1 FAIL (host, user and password leak) |
| D. Guard placed after the caller's SQL | 3 FAIL (row count changes) |

Other checks:

- **Caller inventory.** A repo-wide `git grep "db.cjs\|userCleanupRun.cjs\|readBackendEnv"` plus every `psql(` call
  finds no positional caller left. The only exception is `dbGuardProbe.mjs`'s deliberate `old` branch for the red run.
  `readBackendEnv` has no remaining references.
- **Anchor ids.** Every anchor id comes from the backend:
  - the seeds' `userId` argument;
  - `currentUserId(request)` (`GET /api/auth/me`) in hel1631, hel1899, hel1907 and hel2010;
  - the existing `currentUserId` in hel2075 and hel2096;
  - the register response in both seams.

  No anchor is read over the helper's own connection. hel1631's email subquery runs only after the guard.
- **Guard prints nothing on success.** I checked this live: an anchored `SELECT 'only-line'` returned exactly
  `["only-line"]`.
- **Refusal text.** Both messages are fixed strings. The URL user, password and host are added to the scrub list
  (`db.cjs:58-65,76`).
- **CI.** `ci.yml` `e2e` (:718-719), `e2e-prod-build` (:870-871) and `e2e-slow.yml` (:47-48) set
  `DATABASE_URL`/`DB_USER` at job level, so no workflow change is needed.
- **Live e2e.** I ran this on the lane DB with servers started by me via `start-servers.sh` with the C14 env and
  Playwright at 2 workers. The run covered the six direct-psql specs plus `hel1578-home-page` (homeSeed) and
  `hel1275-metric-delta-sparkline` (historySeed). Result: **21 passed**, 0 skipped, 0 flaky, `0 x 429`. Teardown
  deleted 24 throwaway users. The insightSeed specs were not run: they need a keyless backend, and the change there is
  a one-line call-shape edit identical to homeSeed's and is type-checked. After the run I stopped the servers with
  `stop-servers.sh`.
- **Residue.** `helio_hel2049_other` is absent, the `e2e_guard_selftest` table is absent from the lane DB, and the
  scratch red-probe directory has been removed.

### Phase 3: UI Review — N/A
No file matches the triggers (`frontend/**`, `ApiRoutes.scala`, `schemas/**`, `openspec/specs/**`). The change is
test-harness only.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- `e2e/support/db.cjs:141-143`: the foreign-database match runs on the scrubbed stderr. If `DB_USER`, or the URL's
  user or host, is a substring of `FOREIGN_DB_MESSAGE` (e.g. a user named `db` or `user`), scrubbing mangles the
  message. The call then falls through to the generic "psql failed" path. That path is still loud and still scrubbed,
  but the fixed message is lost. Matching on the raw `e.stderr` is safe, since the message is a constant.
- `e2e/support/dbGuardProbe.mjs:24-25` hardcodes `helio_hel2049` / `helio_hel2049_other`. `e2e/README.md:220`
  presents it as a general probe ("a backend on one database and a second database present"). Either take the two
  database names as arguments, or have the README say it is this lane's recorded probe.
- `e2e/support/dbGuard.selftest.mjs:278` takes the matching-user anchor from the database itself (`SELECT id FROM
  users LIMIT 1`). That is acceptable for a selftest, but the end-to-end matching evidence is the probe; a one-line
  comment saying so would stop it from being copied as a pattern.
- The seam proof call (`movePanelsSeam.ts:61`, `layoutPreconditionSeam.ts:62`) sits before `try`. If it refuses, the
  backend-registered throwaway user is left behind. On a foreign database the cleanup could not have reached it
  anyway, so this only affects the failure message.
- `e2e/support/userCleanupRun.cjs:29` has a comment line of about 180 characters (Prettier does not wrap comments).
