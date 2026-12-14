## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `0db6d91227ae5d3e425765f1567aa48b4c7e263c`. The review base was resolved live as `1a3c8c17a7e2afb688ab14fd26fc130dacbc959e`. Net diff: `.github/workflows/ci.yml` (+7), `e2e/README.md`, `e2e/support/dbGuard.selftest.mjs`, `e2e/support/dbGuardProbe.mjs`, `e2e/support/dbGuardProbe.selftest.mjs`, new `scripts/ci-e2e-db-guard-selftest.sh`, and the change dir.

The break and revert commits (R1 `4e5a07850`/`04faf7317`, R2 `400f2c9b1`/`1967b5f73`) net to zero. `git diff 9b8e24cf5 1967b5f73` touches only `ci-evidence.md` and `tasks.md`, so the e2e code is identical before R1 and after the R2 revert.

### Phase 1: Spec Review — PASS

HEL-2130 acceptance criteria:
- **CI runs the self-test on every PR in a job with Postgres.** Met. The step "e2e DB guard self-tests (strict)" is in `e2e-prod-build`. That job has no `if:` and runs on `pull_request` to main. It has the Postgres service and a backend on 8080. The database-backed cases ran on CI: I read the raw job log for job 151933193457, lines 1240-1283. They include `ok - a user the database has: the call runs and writes`, `20 passed, 0 failed, 0 skipped` and `13 passed, 0 failed, 0 skipped`.
- **A deliberate guard break fails the step.** Met. R1 restores `readEnvKeys(ENV_FILE, ["DATABASE_URL"]).DATABASE_URL` in `dbConnection`; I checked the commit content. I verified run 49370972185 (job 151944236511, head 4e5a07850) myself: the step concluded `failure` with `FAIL - backend/.env names a database but the helper refuses and spawns nothing: 1 spawn(s): env-file url` and `19 passed, 1 failed, 0 skipped`.
- **Added runtime stated in the PR.** Stated in `ci-evidence.md`, which is in the PR diff. Step times from the GitHub API: 3 s (19:08:07 to 19:08:10) and 5 s (20:57:34 to 20:57:39). The PR body still says "will be recorded"; see the Delivery note below.

HEL-2150 acceptance criteria:
- **Probe self-test runs in CI against throwaway databases, and a probe break goes red.** Met.
  - R2 replaces the teardown `DROP TABLE` with `SELECT 1;`. I verified run 49382614390 (job 151985408656): step `failure` with 4 `FAIL -` table-leak lines and `9 passed, 4 failed, 0 skipped`.
  - The final green run after the revert is 49385328207 (job 151995678543): step success, every case `ok`.
  - The step creates and drops the "other" database (`e2e_probe_other_<run>_<pid>`). The backend database is the job's ephemeral service database.
  - The host-job wording deviation is documented in design D1 and the PR body, and is justified: `frontend` has no Postgres and no backend, and case 3 needs both. Not silent.
- **The probe refuses without an explicit port and names the variable; no default remains.** Met. `dbGuardProbe.mjs:35-41` exits 2 with a message naming `BACKEND_PORT`, and `?? "10388"` is gone. Grep finds no `10388` outside archived and in-flight change docs. An empty value is refused too (`!process.env.BACKEND_PORT`).
- **README matches.** Met. `e2e/README.md:234-252` covers the required port, exit 2, no default, `DB_USER`, case 0, strict mode, the CI step and the script.

Driver requirements:
- **No vacuous pass.** Met. Strict mode turns every skip site into a failure in both self-tests. The script's outer check fails on any `skip` line and requires exactly two `0 failed, 0 skipped` summaries. The CI log shows every case executed.
- **Red proof per ticket on CI, then revert.** Met; both verified above. The runs show overall `cancelled` because the next push superseded them. The `e2e-prod-build` job itself completed in every cited run.
- **Runtime stated.** See the first point.

Other Phase 1 checks:
- Tasks: every item is `[x]` and matches the diff.
- Scope: no scope creep. The `DB_USER ?? USER` change in `dbGuardProbe.mjs:43` is needed: CI's `$USER` is `runner`, which has no database role. It is design-documented and keeps local behaviour unchanged.
- The spec delta (`specs/e2e-seed-database-guard/spec.md`) matches the implementation.
- `workflow-state.md` CONSTRAINTS is `[]`.

### Phase 2: Code Review — PASS

Fresh evidence, my own runs:
- **Strict script on the lane DB:** `BACKEND_PORT=10469 PGUSER=$USER DATABASE_URL=…/helio_hel2130 DB_USER=$USER scripts/ci-e2e-db-guard-selftest.sh` exited 0. Output: `20 passed, 0 failed, 0 skipped`, `13 passed, 0 failed, 0 skipped`, `OK: both self-tests ran every case`. Afterwards no `e2e_probe%` database was left and no `e2e_guard%` table remained in `helio_hel2130`. Raw output: `/home/matt/Development/helio/.concertino/scratch/HEL-2130/eval1/green-eval.txt`.
- **Independent M3-equivalent mutation:** in a scratch copy of `e2e/support`, I removed the D4 refusal and restored a default port (`?? "<an unused ephemeral port>"` instead of 10388, so no 10388 listener was needed). With strict mode, the probe self-test failed with `FAIL - case 0 stderr names BACKEND_PORT` (`12 passed, 1 failed`, exit 1). The throwaway database I created was dropped (count 0). Raw output: `/home/matt/Development/helio/.concertino/scratch/HEL-2130/eval1/m3-eval.txt`.
- **Gates:** `npm run lint` (zero warnings), `npm run format:check`, `npm run check:openspec` and prettier on the touched files all pass. The frontend/backend gates do not apply because no `frontend/**` or `backend/**` files changed.

The `tail`-piped evidence is sufficient:
- **red-before B:** the unchanged code at the base has no strict variable at all, so "strict not honoured" follows from the base source alone.
- **M2, M3, M4b, M5:** each excerpt keeps the decisive `FAIL` line and the summary.
- **M2 and R1:** the two load-bearing breaks are also proven on CI with full logs, which I read.
- **M3:** I reproduced it independently.
- **M1:** it has a hand-written `...` and uses a pre-HEL-2049 `db.cjs` rather than the exact fallback restore. CI R1 supersedes it.

Code quality:
- The script quotes its variables and uses `set -euo pipefail`.
- The trap is installed right after `createdb`. It keeps a failing exit code (`rc`) and checks that the database is gone.
- It never `eval`s; the command override runs via `bash -c`.
- It prints only names, counts and wall time. `$OTHER` is built from a numeric run id and PID, so the SQL interpolation is safe.
- The strict-value validation (unset or `1`, else exit 2) is duplicated in the two `.mjs` files. They are separate scripts with no shared module, so this is acceptable.
- File sizes are within budget: 142, 267, 332 and 81 lines.

### Phase 3: UI Review — N/A

None of the trigger paths changed (`frontend/**`, `ApiRoutes.scala`, `schemas/**`, `openspec/specs/**`). The spec delta is under `openspec/changes/`.

### Overall: PASS

### Change Requests
(none)

### Non-blocking Suggestions
- **Delivery (required by HEL-2130 AC 3, not a code change):** at Delivery, replace "will be recorded in ci-evidence.md" in the PR #1496 body with the measured numbers. The step adds 3-5 s. The `e2e-prod-build` job took 234 s and 245 s on this PR's green runs, against 191-249 s on main. HEL-2150 also needs its closing comment naming the PR.
- **Case 0 ordering is weakly tested.** Case 0's "tables unchanged" verdict cannot tell "refused before touching any database" from "created then dropped". In my mutation the probe created and dropped its tables, and that verdict still passed. As a result, a refusal moved after table creation would still pass case 0 even though the README and spec say "before it creates any table". A cheap strengthening would be to assert that case 0's stdout has no `probe table` line, or that the run made no backend contact.
- **Small leak on one failure path.** `scripts/ci-e2e-db-guard-selftest.sh` creates `$OUT` with `mktemp` before `createdb`. If `createdb` fails, the trap is not yet installed and the temp file is left behind. This is harmless on CI (`RUNNER_TEMP`).
- **Head CI still pending.** The full CI run on HEAD `0db6d9122` (49393027100) was pending at review time, so the merge gate still needs it green. The only change since the green run 49385328207 is evidence docs.
