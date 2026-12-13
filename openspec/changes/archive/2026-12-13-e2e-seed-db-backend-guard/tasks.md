## Standing Constraints

- [C1] Never read, cat, grep, source or print any .env file (backend/.env, frontend/.env, scripts/concertino/.concertino.env, infra/.env.deploy); never run env-dumping commands (env, printenv, set, export -p, /proc/*/environ); never print a DATABASE_URL — log database names only (SELECT current_database()). Editing JS that loads backend/.env is fine; opening the file is not.
- [C2] Quoted heredocs only (<<'EOF').
- [C3] No pkill/pgrep/killall; exact PIDs only; servers via start-servers.sh / stop-servers.sh; test residue deleted by exact id with buildUserDeleteSql.
- [C4] jest 3 workers, Playwright 2 workers total (never two batches at once), nice -n 19.
- [C5] Bash timeout 600000; nothing backgrounded past the tool timeout.
- [C12] Red first: commit the red run as .txt evidence before implementation code.
- [C13] Scratch only in /home/matt/Development/helio/.concertino/scratch/HEL-2049/ (TMPDIR for git hooks: /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-2049).
- [C14] Lane DB helio_hel2049: DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel2049 with DB_USER=$USER, exported in the SAME command as start-servers.sh, every Playwright run, every e2e cleanup and every DB-touching jest/hook run. Never touch the shared dev DB `helio`. A second throwaway DB may be created and must be dropped.
- [C15] Executor edits files with separate Write/Edit calls; no python/perl/sed in-place edits; no pipes or redirects on test runs.
- [C16] Fix-in-PR: a file this PR creates or grows past ~400 lines is split in this PR.
- [C17] No db.cjs variant that has a backend/.env fallback (the red copy, or a mutation restoring the fallback) may ever resolve the worktree's real backend/.env: red runs use the scratch copy beside a fixture .env naming only helio_hel2049_other; mutation runs catch psql with a spy/seam (no real psql spawn) or point at the fixture path. The red/green probe takes the db.cjs path as a parameter.

## 1. Red evidence

- [x] 1.1 Write the red probe (node .mjs script under e2e/support/, plus a second throwaway DB `helio_hel2049_other` with a `users` table) and run it against a SCRATCH copy of main's db.cjs per design D4 (`.concertino/scratch/HEL-2049/redprobe/e2e/support/db.cjs` beside a self-authored fixture `redprobe/backend/.env` naming only helio_hel2049_other) with the backend on helio_hel2049: URL unset -> the old helper silently connects to and writes into helio_hel2049_other (show only `SELECT current_database()` and row counts), URL=other -> writes there too. Never run the unchanged worktree db.cjs with the URL unset (it would reach the shared `helio`). Commit the output as .txt evidence under the change dir before any implementation edit; verify with `git log`.

## 2. Connection from the environment only (D1)

- [x] 2.1 Change `dbConnection()` to read `E2E_DATABASE_URL ?? DATABASE_URL`, `DB_USER`, `DB_PASSWORD` from process.env only, and throw a fixed value-free message before spawning psql when no URL is set; verify with the selftest in 4.1.
- [x] 2.2 Keep `HELIO_UPLOADS_ROOT` resolution in userCleanupRun.cjs working without letting any DB key come from backend/.env (narrow the reader to the uploads keys); verify the existing userCleanup selftest passes.

## 3. Anchor guard (D2)

- [x] 3.1 Add the anchored call form to `psql` (UUID-validated anchor user id, guard prepended in the same session as a statement that prints nothing under -q -At and raises a fixed value-free message when the users row is missing; `users` has no RLS, so a plain SELECT is the check); unanchored calls must be declared explicitly; verify with 4.1.
- [x] 3.2 Update homeSeed.ts, historySeed.ts, insightSeed.ts and the six direct-psql specs to pass the registered user's id, sourced from the backend (`currentUserId(request)` / registration response) for hel1631, hel1899, hel1907, hel2010 — never looked up by email over the helper's connection; update userCleanupRun.cjs, the userCleanup selftests (incl. scrub.mjs:18) and scripts/prune-orphan-conversation-folders.mjs to the explicit unanchored/explicit-connection form; verify `npm run typecheck`/lint for e2e files.
- [x] 3.3 Update the callers outside e2e/: helio-mcp/scripts/movePanelsSeam.ts and layoutPreconditionSeam.ts (cast types, prove-then-declared-unanchored post-delete check per D2, usage headers name DATABASE_URL/DB_USER) and scripts/landing-captures/run.mjs (usage line :3); verify with a repo-wide `git grep -n "db.cjs\|userCleanupRun.cjs"` listing every caller and each call's form, saved as evidence, and helio-mcp typecheck.

## 4. Proof

- [x] 4.1 Add a node selftest (npm script) covering: unset URL refuses with no psql spawn, backend/.env ignored, E2E_DATABASE_URL wins, anchor refusal leaves the other DB unchanged, no user/password/host in any refusal text; run it green and with at least two mutations (restore the .env fallback; drop the anchor guard) showing it fails.
- [x] 4.2 Re-run the 1.1 probe after the change: unset -> refuses, other DB -> refuses with row counts unchanged, matching -> writes. Commit the output as .txt evidence. Then `dropdb helio_hel2049_other` and remove the scratch redprobe directory by exact path; verify with `psql -lqt` showing no helio_hel2049_other (database names only).
- [x] 4.3 Run the e2e spec files that use the helpers on the lane DB (DATABASE_URL exported, Playwright 2 workers) and record pass/fail; verify CI env (ci.yml e2e job, e2e-slow.yml) reaches every Playwright step with no workflow change, or make and name the minimal one.

## 5. Docs

- [x] 5.1 Add "How the e2e helpers pick their database" to e2e/README.md and fix the HEL-1301 cleanup paragraph and stale fallback comments (e.g. hel2075 spec, db.cjs header); verify `grep -rn "backend/.env" e2e` shows only accurate references.
