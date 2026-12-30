## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed tree: `6d65d76c953970936f6f061c8db75a6f64c62273` plus the uncommitted, revised change folder.

### What I verified (with evidence)

- **Prior report.** Read in full through `prior-reports.sh` (count 1). Dispositions below.
- **Verdict cannot go green early.** Read `ci.yml`, `verdict.mjs`, `decide.mjs`, `facts.mjs`, `workflow.mjs`. D5 needs `select`
  to be `success`, every output exactly `true`/`false`, outputs allowed for the kind, and `kind=main` only on a push. A broken
  `select` starts no job and is red.
- **Reuse chain.** R5 (previous tip inside the PR head) with R6 (same tree) means the PR's own diff and the merge diff have the same
  base, so R9's recompute on `main` sees the same files. R7 keeps every `.github/`/`scripts/` merge out of reuse, so the switch
  itself starts a full frontend and backend run. R11 then holds by induction as long as D3 is complete.
- **D3 completeness, re-derived.** `git grep` for cross-tree literals, `..` paths and directory walks in Scala and jest tests, and
  for literals in non-test frontend/helio-mcp code. All reads found are in Context's list or map to "both" (`.github`,
  `schemas`, `shared-test-fixtures`, `infra`). `Dockerfile` copies only `backend/` and `scripts/`. ESLint and root jest ignore `openspec/`.
- **Browser config closure.** `userRegistry.globalSetup` imports `userCleanup`, then `userCleanupCore.cjs`, then `db.cjs`. So a
  `db.cjs` edit counts as config-loaded and runs all files, `e2e-prod-build` included. The guard spec's `db.cjs` scenario holds.
- **Release.** Read `cut-release.sh` and `require-nightly.mjs`. D10 covers version, tree, previous tip, retarget and per-job proof.
- **Night.** `gather.mjs` (`LEG`) and `flaky.mjs` (`BROWSER_JOB`) match job names by pattern; task 3.1 covers both.
- **Open PRs** (`gh pr list`, `gh pr diff`): #1636, #1624, #1616. All names fall to "both suites", none adds a spec file. Of the
  last 120 PR branch names none becomes red under D2.
- **Spec format.** `openspec validate select-ci-suites-by-branch --strict`: valid.
- **Ticket criteria and owner answers.** Each criterion maps to a decision and a task; the four owner answers are D11, D6, D4 and D3.

### Stated selection criterion

"Goals: least work per PR that still tests what the PR changed; every doubt is red, never silently less."

### Prior change requests

- skeptic-design-1.md #1: "D3 and task 1.3: directory reads escape the drift selftest, and the fact it rests on is wrong."
  - "The selftest also treats a literal naming an existing directory of another tree as a read of everything below it." RESOLVED (D3
    "file **or directory**"; task 1.3).
  - "A mutation proves it: drop `domain/steps/**` from the map and the selftest goes red." RESOLVED (task 1.3).
  - "Context's list is corrected" RESOLVED (Context: nine paths, one a directory, four resources, two frontend files).
- skeptic-design-1.md #2: "D6: files the Playwright config loads run nothing."
  - "files the config loads, directly or through others, count like the config itself (all files)." RESOLVED (D6).
  - "`e2e/fixtures/web-fonts/**` counts the same, and `prod-build.guard.ts` selects `prod_build`." RESOLVED (D6).
  - "Any other changed file under `e2e/` that is neither imported nor on an explicit "adds nothing" list is red or selects
    everything" RESOLVED (D6, spec scenario "an unused browser test support file").
  - "Add selftest cases for each." RESOLVED (task 1.5).
- skeptic-design-1.md #3: "D1: how the changed files are read is not specified, and two of its failures are silent."
  - "name the source" RESOLVED (D1: `git diff --no-renames` of the merge commit against its first parent).
  - "Both names of a rename and every deleted path count." RESOLVED (D1, spec requirement 2).
  - "A list that may be incomplete ... is red." RESOLVED (git has no cap; an empty list or failed diff is red).
  - "The recompute on `main` (R9) must follow the same rename rule." RESOLVED (D1; the 300-file cap means no reuse).
  - "Add selftest cases" RESOLVED (tasks 1.6 and 2.4; a truncated list can only occur on `main`, where 2.4 tests it).
- skeptic-design-1.md #4: "D3, D4 and D8 contradict each other on which documents are documentation."
  - "list the exact documentation exceptions with their suites." RESOLVED (first two rows of D3; D8 agrees).
  - "State that `CONTRIBUTING.md` is documentation." RESOLVED (D3 row 3).
  - "Give the selftest an explicit reviewed list for literals that are mentioned but not read." RESOLVED (D3).
  - "Name the job that does the docs-only check." RESOLVED (D4: `select`).
- skeptic-design-1.md #5: "D6, D12 and D14: one missing area row stops every PR and `main`."
  - "`select` is red only for spec files the PR itself adds, renames or removes, or when the asked part needs the missing row."
    RESOLVED (D6, D12).
  - "The whole-list check stays in `check:e2e-areas`. On `main`, `select` does not judge areas." RESOLVED (D12).
  - "State in D14 what to do about lanes that were green before the switch." RESOLVED (D14).
- skeptic-design-1.md #6: "Missing spec deltas: main specs would contradict the new behaviour."
  - "add these MODIFIED deltas and list them in the proposal." RESOLVED (three deltas present and listed).
  - "Check the other specs that name a CI job the same way." RESOLVED (`e2e-seed-database-guard` was added). My own search found one
    leftover sentence, note 1.

### Criterion drift

Unchanged, word for word.

### Verdict: CONFIRM

### Non-blocking notes

1. **Leftover spec text.** In `ci-main-result-reuse`, the requirement "Reuse can be switched off without a merge" still says "every
   push to main runs every test job". It has no delta and now contradicts "SHALL NOT run browser test jobs". The delta's own
   scenario "records unavailable" says "every test job runs" too. Change both to "every frontend and backend test job".
2. **D6, deleted `e2e/` files.** "Any other file under `e2e/` that nothing uses is red" would also hit a helper that a PR deletes
   together with its last user, and the author has no way out. A deleted file nothing uses any more should add nothing; one that is
   still imported should stay red.
3. **D4, copy and not move.** `docs-checks` must repeat hygiene steps, never take them away. If Prettier moved there, no code PR would
   run it, and `check:precommit-ci-parity` would stay green, because it accepts a step in any needed job. Let the
   structure selftest assert that every `docs-checks` step is also in `hygiene`.
4. **Stack branches.** `stack/STACK-<n>/a<k>/<ticket>` loses the `full-test` of a member ticket's own branch. Say in
   `docs/ci-suites.md` that a `full-test` ticket is not put in a stack.
5. **R9 and the matrix parser.** `jobNames` in `workflow.mjs` throws on a matrix that is an expression, which `e2e-part` will have.
   Unhandled, every merge would run both suites on `main`. That is safe, but it undoes the saving.
6. `scripts/ci-e2e-db-guard-selftest.sh` maps to frontend and backend but not to `prod_build`, so a PR that edits it alone does not
   run it before the night. Selecting `prod_build` for it is one line.
