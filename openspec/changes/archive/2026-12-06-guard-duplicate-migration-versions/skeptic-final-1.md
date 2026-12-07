## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `ba1ac262687964a7b4bfb3362254631f09232de3` against the live base `2d8b6844bcb2fdda0af50d27427071d083bc1ed4`
(`resolve-review-base.sh ... main origin`, exit 0). Scripts/CI-only change, so no servers and no DB were started.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/migration-version-merge-guard/hel-1996`.
- **Diff scope:** `git diff --stat BASE...HEAD` shows 16 files. The code is `scripts/check-migration-versions.mjs` (140 lines), its
  selftest (260 lines), 2 `package.json` scripts and 6 lines in `ci.yml` (`frontend` job). There are no `.husky/**` changes (C4).
- **Required wiring:** the `frontend` job has no job-level `if:` and does a full working-tree checkout (`actions/checkout@v7`).
  The new steps (ci.yml:166-171) have no step `if:`. `frontend` is in `ci-complete.needs` (ci.yml:941), and `ci-complete`
  fails on any `failure` result. `check:ci-complete-needs` printed OK and `check:precommit-ci-parity` printed OK.
- **AC1 (tree-level rule):** `npm run check:migration-versions` on the real tree printed `OK ...` (exit 0). I also ran a
  merge-ref simulation: in a depth-1 clone of the branch I copied `V154__cap_api_token_expiry.sql` to
  `V154__simulated_sibling.sql`. The check exited 1 and named both files and `V155`. Then I removed the copy.
- **AC3/AC4 on the real V153 commit:** `node scripts/check-migration-versions.mjs --ref 3a4d75ab3` exited 1. Its output was
  `version 153 is used by 2 files: V153__cap_api_token_expiry.sql, V153__oauth_states_binding_and_pkce.sql ... next free
  version: V154.` `--ref origin/main` exited 0. A bare `--ref` with no value exited 2.
- **Selftest green:** run locally with TMPDIR set per C13: 20/20 PASS, exit 0.
- **CI depth-1 behaviour (SKIP audit):** I ran the selftest in a `git clone --depth 1` of the branch (rev-list count 1).
  It exited 0, and the only non-PASS line was `SKIP cli --ref 3a4d75ab3`. That SKIP hides only a redundant case. The
  V153 repro still runs through the pure functions with the embedded listing. The CLI subprocess cases still run in
  default mode and in `--ref` mode against throwaway repos: duplicate, clean, unknown ref and zero-migrations. So no
  CLI path is dead in CI.
- **Mutations I ran myself, not the executor's.** Each ran on a scratch copy of the script, with no edit to the tree.
  Every mutation was caught by a case that also runs in the depth-1 CI checkout:
  - M1 `run()` ignores clashes (`if (false)`): this mutation is CLI-only, and the pure functions stay intact. Red on
    `cli: duplicate inside a subdirectory` and `cli --ref: a commit with a duplicate`.
  - M2 drops `.map(basename)` from the `--ref` listing: red on both `cli --ref` dup/clean cases.
  - M3 removes the zero-migrations fail-closed guard: red on `cli: an empty listing` and `cli --ref: no migrations`.
  - M4 makes a git error return code 0: red on `cli --ref: an unknown ref`.
  - M5 makes the process always exit 0: 6 CLI cases red.
  - The `cli --ref 3a4d75ab3` line also failed under every mutation. That was an artifact of my scratch copies: `--root`
    is not a repo root there, and the check correctly failed closed. I did not count that line as evidence.
- **Red-first (C3):** commit 7e8b748ec holds the selftest and `evidence/red-selftest.txt`, and does not hold the script.
- **Lint/format:** prettier `--check` on the 4 touched code files reported all formatted, and eslint `--max-warnings=0`
  exited 0.
- **AC2 gap statement (owner ruling `tree-check-only`):** design.md D4 and ci.yml:166-169 say three things correctly.
  Because strict policy is off, a sibling merged after a PR's run is not seen for human merges. The push-to-main run
  detects it. Lane merges are CON-287. I did not REFUTE on AC2, and I found the gap stated correctly.
- **Tree left clean:** `git status --short` shows only the evaluator's untracked `evaluation-1.md`.

### Fail-open found in `--ref` mode, reproduced twice

`listNames` runs `git ls-tree -r --name-only` without `-z`. Under git's default `core.quotePath`, any path that has a
non-ASCII byte, `"`, `\` or a control character comes back C-quoted. Example:
`"backend/src/main/resources/db/migration/V1__caf\303\251.sql"`. Its basename then ends in `"` and fails the
`\.sql$` regex, so the file is silently dropped from the clash scan.

Probe: a throwaway repo (`.concertino/scratch/HEL-1996/skeptic-final/q`) holds `V1__cafe.sql` and `V1__café.sql`.
- `--ref HEAD` printed `OK: no duplicate migration versions in ref HEAD` with exit 0, on both runs.
- Default mode on the same tree printed `Duplicate ... version 1 is used by 2 files` with exit 1.
- `git ls-tree -r -z --name-only HEAD` lists both names unquoted.

Default mode is what CI runs, so `ci-complete` is unaffected. `--ref` is the C2 entry point that CON-287's
auditor-side guard will call, and C5 requires no fail-open path. Today all 150 migration names are ASCII, so this is
latent. It is still a silent pass on a real Flyway duplicate, and the fix is one line.

### Verdict: REFUTE

### Change Requests

1. `scripts/check-migration-versions.mjs:85-98`: add `-z` to the `ls-tree` args and split the output on `"\0"` instead
   of `"\n"`. This keeps `--ref` from dropping C-quoted paths (non-ASCII, `"`, `\`, control characters).
2. `scripts/check-migration-versions.selftest.mjs`, the throwaway-repo `--ref` block (around lines 202-238): add a case
   that commits two same-version migrations where one name is non-ASCII, for example `V3__a.sql` and `V3__café.sql`.
   Assert that `--ref` is red and names both files. Show it red against the current script, without `-z`, before
   applying CR1.

### Non-blocking notes

- The `cli --ref 3a4d75ab3` case only runs with full history. That is fine, since CI covers the same assertions through
  the pure functions and the throwaway repos.
- If `--root` points at a subdirectory of some other repo, `ls-tree` pathspecs resolve relative to the cwd, and the
  check fails closed with "no versioned migrations". That is safe, but the message could mention `--root` must be a
  repo root.
- `V<n>__.sql` (empty description) is ignored by the regex (`.+`). Flyway's handling of an empty description is
  irrelevant in practice here.
