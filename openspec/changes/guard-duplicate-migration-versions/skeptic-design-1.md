## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed worktree HEAD `2d8b6844bcb2fdda0af50d27427071d083bc1ed4`. The change dir is untracked, and its artifacts were read from disk.

### What I verified (with evidence)

- **Spawn cwd:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=task/migration-version-merge-guard/hel-1996`.
- **Owner ruling exists and came from a human:** `.concertino/runs/HEL-1996/events.jsonl` line 5 is `escalation.answered` with `answer: "tree-check-only"` and `answer_source: "human"`. Because of this ruling, AC2 being unclosed is not judged as a defect.
- **Ruleset facts (read-only `gh api`):**
  - `branches/main/protection` returns 404 "Branch not protected".
  - Ruleset 14964282 "main - no delete" targets `~DEFAULT_BRANCH`. Its rules are `deletion`, `non_fast_forward`, and `required_status_checks: [{context: ci-complete}]` with `strict_required_status_checks_policy: false`.
  - `rules/branches/main` returns the same three rules.
  - **All of the design's claims here are TRUE.**
- **User-owned repo, so no merge queue:** `owner.type: "User"`, `visibility: "public"`. TRUE.
- **ci.yml wiring:**
  - The triggers are `push: [main]` and `pull_request: [main]`, with no path filters.
  - `ci-complete.needs: [frontend, backend, security, e2e, e2e-prod-build, docker-image]` (ci.yml:935).
  - The `frontend` job has no job-level `if:`, so it is never skipped. That matters because `ci-complete` treats a skipped job as a pass.
  - CI-only selftests already sit in `frontend` (ci.yml:166-177). That comment also confirms "check:precommit-ci-parity only requires hook checks to appear here, not the reverse".
  - **TRUE.**
- **Merge-ref timing (D4):** a `pull_request` run checks out `refs/pull/N/merge` as it stood when the run was triggered. GitHub does not re-run it when the base moves. With strict=false, an earlier green result still lets the PR merge. D4 describes the gap accurately: it says AC2 is NOT closed for human merges, and that `push: main` gives detection, not prevention. It cites CON-287 without re-raising it.
- **Flyway equality (D2):** I read `org/flywaydb/core/api/MigrationVersion.java` from `flyway-core-10.20.1-sources.jar`, the version pinned in `backend/build.sbt:288`.
  - `_` is replaced by `.` (line 103).
  - Parts are parsed with `new BigInteger(part)` (line 316), so leading zeros are equal.
  - `compareTo` pads with `getOrZero` (lines 280-289), so trailing zeros are equal.
  - `equals` is `compareTo == 0` (line 167).
  - So `V153`, `V0153` and `V153_0` are equal. **TRUE.**
- **Flyway location:** `Database.scala:26` `.locations("classpath:db/migration")`. TRUE.
- **Reproduction ref:** `git ls-tree --name-only 3a4d75ab3 -- backend/src/main/resources/db/migration/` lists both `V153__cap_api_token_expiry.sql` and `V153__oauth_states_binding_and_pkce.sql`. So task 2.3's real-commit red run is feasible. `V152__login_attempts.sql` exists, which matches the spec scenario.
- **Unknown ref:** `git ls-tree` on a missing ref exits 128 with "fatal: Not a valid object name". D3's fail-closed design has a real signal to key on.
- **Precedents:** `scripts/check-cloud-run-cpu.selftest.mjs` exists. Existing `check:*` / `check:*:selftest` script naming in `package.json` matches D5.
- **AC coverage:**
  - AC1: D1's single tree-level rule on the merge ref covers both halves.
  - AC2: stated as an owner-ruled gap with an accurate mechanism.
  - AC3: D6 includes the V153 reproduction, and task 2.2 is the mutation.
  - AC4: the spec's "Message content" scenario and D6 assert that the file names and `V154` appear.
- **Scope:** no drift past the ACs. No contract, schema or API delta is needed.

### Verdict: CONFIRM

### Non-blocking notes (the executor should apply 2 to 4; they are cheap and close fail-open paths)

1. **Factual slip in design.md Context:** it says "152 files". The directory actually holds **150** files (`ls | wc -l`), with gaps at V138-139 and V142-143, and the highest is V154. D6's "the real list as of HEL-1991, V1..V152 plus the two V153 files" has the same problem: the real list is not contiguous V1..V152. Either build the reproduction from `git ls-tree 3a4d75ab3` (the actual list) or call it synthetic. Task 2.3's `--ref 3a4d75ab3` run is the strongest evidence and should stay.
2. **`--ref` returns full paths:** `git ls-tree --name-only <ref> -- backend/.../migration/` prints `backend/src/main/resources/db/migration/V100__....sql`, not bare names (verified). D2's regex is anchored at `^V`, so applying it to those strings matches nothing and the check passes **vacuously** (fail-open). The script must take the basename first. D6's "`--ref` on a commit with a duplicate is red" case would catch this. Keep that case as a subprocess run of the real CLI, not a pure-function call.
3. **Empty listing should fail closed:** a `--ref` whose tree lacks the directory, or a working-tree scan run from the wrong root, returns zero files with exit 0 and would pass. For the CON-287 caller, zero versioned migrations means a misuse. Fail when no versioned migration is found, and add a selftest case for it.
4. **Recursion:** Flyway scans `classpath:db/migration` recursively. A non-recursive `readdirSync`, or `ls-tree` without `-r`, would miss a future subdirectory migration, which contradicts D2's "never misses a real one". Use a recursive listing (`ls-tree -r`, recursive readdir) and compare on basenames. No subdirectory exists today, so this is not blocking.
5. **Weak red in task 1.3:** the red produced by a not-yet-written module is a module-not-found failure. It proves nothing about the assertions. Task 2.2's mutation run is the meaningful red, so make sure it targets the path the subprocess and `--ref` cases execute, not only in-process calls.
