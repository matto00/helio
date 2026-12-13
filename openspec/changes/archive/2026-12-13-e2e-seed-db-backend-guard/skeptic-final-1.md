## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `f2874e2975d635e677d2537ed878bbe451f5a4d6`. Base resolved live with `resolve-review-base.sh`: `9795cc61ac7b5cf06ccfe0396edde32ef9783aa0`.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned READY on the right branch.
- **Diff read in full** for the code: `e2e/support/db.cjs`, every caller (6 specs, `homeSeed`/`historySeed`/`insightSeed`, `userCleanupRun.cjs`, the scrub selftest, 2 helio-mcp seam scripts, the prune script and the landing-captures note), plus the README.
  - A grep of `psql(` and `db.cjs` across `e2e/`, `helio-mcp/scripts` and `scripts` finds no caller left on the old `(sql, label)` shape. An old-shape call would throw "exactly one of", so it would fail loudly anyway.
  - No `readBackendEnv` reference remains.
- **AC1 (refuse before writing):**
  - `dbConnection` (`db.cjs:68-79`) reads only `E2E_DATABASE_URL || DATABASE_URL` from the process environment and throws `NO_URL_MESSAGE` before any spawn. `backend/.env` is read only for `HELIO_UPLOADS_ROOT`/`HELIO_UPLOADS_DIR` (`UPLOADS_KEYS`).
  - A test-scoped call prepends a `DO` guard to the caller's SQL. The guard raises unless the backend-registered user exists, and with `ON_ERROR_STOP=1` that happens in the same psql input before the caller's SQL runs.
  - Every anchor I traced comes from the backend (`currentUserId` → `GET /api/auth/me`, or the register response). The tier, history, home and insight seed callers pass ids from those sources.
  - Teardown is unanchored, but `buildUserDeleteSql` raises "% of N recorded users match ...; nothing deleted" on a foreign database, so it is loud too.
- **AC2 (red/green), reproduced independently** against my own throwaway database `helio_hel2049_skother`, with the backend started by me via `start-servers.sh` on `helio_hel2049`:
  - **RED:** main's `db.cjs` (9795cc61a), as a scratch copy beside a fixture `backend/.env` I wrote that names only the throwaway database. The real `backend/.env` was never reachable.
    - URL unset: WROTE into `skother`.
    - URL pointing at the other database: WROTE into `skother`.
    - URL matching the backend's database: WROTE into `helio_hel2049`.
    - Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2049/evidence/.concertino/scratch/HEL-2049/skeptic-final/red.txt`
  - **GREEN:** the branch `db.cjs`, run the same way.
    - URL unset: REFUSED with the no-URL message.
    - URL pointing at the other database: REFUSED with the foreign-database message, and 0 rows were written to either database.
    - URL matching: WROTE into `helio_hel2049` only.
    - Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2049/evidence/.concertino/scratch/HEL-2049/skeptic-final/green.txt`
  - These match the executor's committed `red-probe-output.txt` and `green-probe-output.txt`.
- **Selftest:** `node e2e/support/dbGuard.selftest.mjs`.
  - Nothing exported: 16 passed, 0 failed.
  - Lane database exported: 20 passed, 0 failed, including "the refused call's SQL never ran (row count unchanged)".
  - Its "`backend/.env` present but ignored" case writes its own sentinel `.env` into a `mkdtemp` directory, not the worktree's.
- **Live e2e on the lane database (2 workers, `nice -n 19`):** `hel2075-audit-table-stable-widths` (anchored direct insert), `hel1578-home-page` (homeSeed) and `hel1899-rest-form-pagination` (anchored read).
  - Result: 6 passed.
  - Teardown deleted 6 throwaway users, with 0 folder failures. There was no 429.
- **AC3:** `e2e/README.md` adds the section "How the e2e helpers pick their database (HEL-2049)". It covers the env-only source, the precedence, no `backend/.env` database value, the anchor guard, the `unanchored` calls, the lane export and the selftest/probe. The HEL-1301 cleanup text was updated to match.
- **`-n` bypass on fc1b9107d:** the evaluator's hook re-run was asserted, not pasted, so I re-ran every hook step relevant to the changed files on HEAD, using the lane TMPDIR. All exited 0:
  - `lint`, `check:e2e-types`, `check:helio-mcp-types`, `format:check`, `check:openspec`
  - `check:e2e-user-cleanup`, its two selftests and `check:prune-orphan-conversations:selftest`
  - `check:no-credential-leak`, `check:e2e-evidence-paths`, `check:test-temp-dir-hygiene`, `check:eslint-ts-rules`
  - I did not re-run full jest. No jest test references any changed file (grep found none), so that hook step cannot be affected by this diff.
- **UI:** none. No `frontend/**` change, so the visual review is N/A.
- **Cleanup:**
  - Dropped `helio_hel2049_skother`.
  - Removed the scratch `db.cjs` copy and the fixture `.env`.
  - Stopped the servers via `stop-servers.sh`.
  - I never touched `helio`, never read a `.env`, and never ran a fallback variant with the real `backend/.env` reachable.

### Verdict: CONFIRM

### Non-blocking notes

- `e2e/support/dbGuardProbe.mjs` creates `e2e_guard_probe` in both databases and never drops it. That includes the backend database: it is still present in `helio_hel2049` after my run and the earlier ones. On a lane database this is harmless. Run against a shared database it would leave a stray table. A `DROP TABLE` at the end of the probe would fix this.
- The probe also creates an empty `users` table in the "other" database. That is fine for a throwaway database, but the README does not mention it.
- `evaluation-2.md` is untracked in the worktree. The delivery step should commit it with the other artifacts.
