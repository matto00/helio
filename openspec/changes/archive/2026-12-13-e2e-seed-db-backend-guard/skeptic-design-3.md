## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed cold against the worktree at HEAD fda8dbe48e5c5fb0192e76372fbb832882564539 (branch
task/e2e-refuse-foreign-seed-db/HEL-2049; the change dir is untracked, no implementation edits yet).
No .env file was opened (C1); no servers started.

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/e2e-refuse-foreign-seed-db/HEL-2049`.
- **Current-state claims in design.md Context hold.** `e2e/support/db.cjs`: `ENV_FILE = resolve(__dirname, "../../backend/.env")`
  (:16), `dbConnection()` resolves `process.env.DATABASE_URL ?? file.DATABASE_URL` and the same for DB_USER/DB_PASSWORD,
  `psql(sql, label, connection = dbConnection())` runs `psql -q -At -v ON_ERROR_STOP=1 <url>` with SQL on stdin and
  scrubs secrets; `readBackendEnv()` is exported and used by `userCleanupRun.cjs:45` for the uploads root.
- **Caller inventory is complete.** `git grep -n "db.cjs\|userCleanupRun.cjs"` lists exactly: the six direct specs
  (hel1631, hel1899, hel1907, hel2010, hel2075, hel2096), the three seeds, `userCleanupRun.cjs`, the
  userCleanup selftests (harness.mjs, uploads.mjs, scrub.mjs:18 positional call), `userCleanup.ts`,
  `helio-mcp/scripts/movePanelsSeam.ts` (:22, :28 cast, :216 post-delete count) and `layoutPreconditionSeam.ts`
  (:24, :30), `scripts/landing-captures/run.mjs:121`, `scripts/prune-orphan-conversation-folders.mjs:102`. All are named
  in design Context / proposal Impact / tasks 3.2-3.3.
- **`users` has no RLS.** No `ENABLE/FORCE ROW LEVEL SECURITY` or `POLICY ... ON users` in any migration (grep over
  `backend/src/main/resources/db/migration/`). A plain SELECT guard is correct; task 3.1 now matches D2 (round-2 CR2 fixed).
- **CI env claim.** `ci.yml:717-719` and `:869-871` and `e2e-slow.yml:47-48` set `DATABASE_URL`/`DB_USER` at job level;
  task 4.3 makes the executor confirm no step overrides it.
- **Teardown already fails closed on a foreign DB.** `userCleanupCore.buildUserDeleteSql` (:85-124) raises unless every
  recorded (id, email) matches, before any delete — so declaring the teardown unanchored is sound.
- **Anchor sourcing is feasible.** Seeds already take `userId` (`seedPipelineRuns(pipelineId, userId, ...)`,
  `backdateHistory(outputId, userId, ...)`, `SeedInsightRender.userId`, `setUserTierForTest(userId)`);
  `currentUserId(request)` exists at `e2e/support/auth.ts:71` (GET /api/auth/me). hel2075 already uses it (:51);
  hel1631:150 is the only email lookup, and D2 explicitly forbids using such a lookup as the anchor source.
- **Round-1 CRs** (outside-e2e callers, cast types, post-delete semantics, usage headers, false Risks claim, anchor
  source) are all addressed in D2/Risks/tasks 3.3, 5.1.
- **Round-2 CR1 (red probe touching shared `helio`)** is addressed: D4 and task 1.1 both use a scratch copy of main's
  `db.cjs` at `.concertino/scratch/HEL-2049/redprobe/e2e/support/db.cjs`, whose `../../backend/.env` resolves to the
  self-authored fixture `redprobe/backend/.env` naming only `helio_hel2049_other`; both explicitly forbid running the
  unchanged worktree `db.cjs` with the URL unset. Path arithmetic checked against `db.cjs:16`. D4 and 1.1 now agree
  that red case (1) writes into helio_hel2049_other. Cleanup of the second DB and scratch dir is now task 4.2.
- **No placeholders / contradictions found.** Every AC maps to tasks: AC1 -> 2.1, 3.1-3.3; AC2 -> 1.1, 4.2 (red/green
  probe) + 4.1 (selftest); AC3 -> 5.1. Spec deltas cover each requirement with scenarios. No API/schema contract
  affected (no product code), so no contract delta is owed.

### Verdict: CONFIRM

### Non-blocking notes

- **Mutation runs must not reach the real `backend/.env` either.** Task 4.1's mutation "restore the .env fallback" makes
  the mutated `db.cjs` resolve the worktree's real `backend/.env` (shared `helio`). The unset-URL selftest case must
  intercept psql (the execFileSync spy / seam D4 offers) so the mutated run fails the assertion without spawning psql;
  do not implement that case with a real psql or a PATH-only check that could fall through to a real binary. The same
  applies to the spec scenario "backend/.env present but ignored": prove it with the fixture path or the spy, never
  by letting a run open the worktree's real file.
- D2's list of direct specs lacking a user id omits hel2096: `sharedScheduledPipeline` (:38-56) has only the `owner`
  request context and the grantee's id. Either `currentUserId(owner)` or the backend-sourced `granteeId` (from
  `currentUserId(context.request)`, :32) is a valid anchor; the general rule in D2 already covers it.
- The red probe script lives under `e2e/support/` but must load the scratch `db.cjs` copy for the red run and the
  worktree `db.cjs` for the green run; parameterise the module path rather than hard-coding the worktree one.
