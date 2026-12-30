## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: `6d65d76c953970936f6f061c8db75a6f64c62273` plus the uncommitted change folder.

The overall shape is sound: `select` fails closed (D5), the verdict expects an exact result per job, R11 closes the chain a
partial run opens on `main`, and the release gate proves the tree. The change requests are gaps in the input to that logic:
which files are seen, and which suite each file maps to. A wrong answer there is green, not red.

### What I verified (with evidence)

- **Required check.** Ruleset 14964282 (read with `gh api`): only `ci-complete` is required,
  `strict_required_status_checks_policy: false`. As the design says.
- **Skips and Concertino.** Read `verdict.mjs`, `decide.mjs`, `facts.mjs`, `workflow.mjs`, all of `ci.yml` and the start of
  `ci-rollup.cjs`. D5's fail-closed argument holds. R1-R8 and R10 are unchanged, and R9/R11 hold if D3 is complete.
- **Cross-reads, jest side.** `git grep` over `frontend/src/**/*.test.*` and `helio-mcp`. Tests read 9 backend main-source
  paths, not five: `FormPanel.scala`, `OutputControlEligibility.scala`, `PipelineStep.scala`, `CastStep.scala`, `model.scala`,
  `UserTierConfig.scala`, `PipelineScheduleProtocol.scala`, `V156__...sql` and the **directory** `domain/steps`. They also
  read 4 files under `backend/src/test/resources`. See CR 1.
- **Cross-reads, Scala side.** `OutputKindDriftSpec`, `NodeCapabilitiesParitySpec`, `CredentialSurfaceEnumerationSpec` (directory
  `helio-mcp/src`), `V119OwnerFkMigrationSpec`, `ConnectorSignInReadSpec`, `TrustedProxyHopsDeployGuardSpec`,
  `ContainerJvmFlagsSpec`. `OutputKindDriftSpec` reads two frontend files, `outputKinds.ts` as well as the fixture.
- **Browser helpers.** Read `playwright.config.ts` and counted the importers of each helper. See CR 2.
- **Group sizing.** `e2e/shard-weights.tsv` sums to 20598 s over 350 files, 1212 s per group at 17. D6's 1200 is right.
- **Open PRs** (`gh pr list`): #1636, #1624, #1616. None adds a spec file and all three names map to "both suites", so none
  breaks today. CR 5 is about lanes that are still running.
- **Concertino naming.** The `branchNaming` rule is in the main checkout's config and this run's own branch follows it.
- **"Later" criteria.** D15 and task 4.5 prepare both.

### Stated selection criterion

"Goals: least work per PR that still tests what the PR changed; every doubt is red, never silently less."

### Verdict: REFUTE

### Change Requests

1. **D3 and task 1.3: directory reads escape the drift selftest, and the fact it rests on is wrong.**
   The selftest looks for a literal "that names an existing **file** of another tree". Real tests also read directories:
   - `frontend/src/features/pipelines/state/stepNarrowing.upsertSource.test.ts:260` and `:280` run `readdirSync` over
     `backend/src/main/scala/com/helio/domain/steps` and parse every `*Step.scala` in it.
   - `CredentialSurfaceEnumerationSpec` walks `helio-mcp/src` (D3 covers this one by hand).

   Consequence: a `task/backend/...` PR that edits a step file (its `Kind` or `authorable`) runs no jest and is green, though
   that jest test can fail. After the merge, R11 reuses the result because the previous tip was green. The night runs no jest,
   so `main` keeps a hidden red until a PR that needs frontend. This breaks D7's claim that "the files a left-out suite reads
   did not change".

   Required:
   - The selftest also treats a literal naming an existing directory of another tree as a read of everything below it.
   - A mutation proves it: drop `domain/steps/**` from the map and the selftest goes red.
   - Context's list is corrected (nine main-source paths, one a directory, and four backend test resources; two frontend
     files read by Scala).

2. **D6: files the Playwright config loads run nothing.**
   D6 maps a changed `e2e/support/` file to "the spec files that import it", and says "files nothing imports ... add nothing".
   These have zero spec importers, because `playwright.config.ts` loads them for every test:
   - `userRegistry.globalSetup.ts`, `userRegistry.globalTeardown.ts`
   - `webFonts.globalSetup.ts`, `webFonts.globalTeardown.ts`
   - `failedTestsReporter.ts`
   - `e2e/fixtures/web-fonts/server.mjs` with its `files/` and `manifest.json` (outside `e2e/support/`, so no rule at all)

   `e2e/prod-build.guard.ts` also has no rule, and it gates the whole `prod-build` project. A PR that breaks one of these is
   green with no browser test, then the whole night and the next `rc/` run fail.

   Required: files the config loads, directly or through others, count like the config itself (all files).
   `e2e/fixtures/web-fonts/**` counts the same, and `prod-build.guard.ts` selects `prod_build`. Any other changed file under
   `e2e/` that is neither imported nor on an explicit "adds nothing" list is red or selects everything, following the design's
   own "every doubt is red". Add selftest cases for each.

3. **D1: how the changed files are read is not specified, and two of its failures are silent.**
   - **Renames.** The PR files API gives only the new name in `filename`. A move of `backend/src/.../X.scala` to `docs/x.md` or
     to `frontend/...` would look like a docs or frontend change: the docs-only check passes and no backend job runs. R7
     (`decide.mjs:70`) already reads `previous_filename` for this reason. The design never mentions renames or deletions.
   - **Truncation.** The files API pages and stops at 3000 files; the compare API stops at 300. A cut list drops suites
     silently.

   Required: name the source (API or a git diff of the merge commit against its first parent). Both names of a rename and every
   deleted path count. A list that may be incomplete (cap reached, or count different from the PR's `changed_files`) is red.
   The recompute on `main` (R9) must follow the same rename rule. Add selftest cases for a rename out of `backend/` on a
   `docs/` and on a `frontend/` branch, and for a truncated list.

4. **D3, D4 and D8 contradict each other on which documents are documentation.**
   - `CONTRIBUTING.md`: Context lists it as a cross-read file and D3 maps "the cross-read files of Context" to both suites, so
     a `docs/` PR that edits it would be red. D4 puts `check:test-rules`, its only reader, in `docs-checks`, which makes sense
     only if it is documentation. This is one of the most common docs edits.
   - `docs/helio-mcp-npm.md`: D3 says both, D8 says frontend.
   - The literal scan also catches files a test only mentions. `SqlTab.test.tsx:41` checks that a hint contains the text
     `docs/sql-source-roles.md`; that file would stop being documentation and a `docs/` PR for it would be red.
   - No decision says which job does the docs-only check (`select` or `docs-checks`), and it is a ticket criterion.

   Required: list the exact documentation exceptions with their suites. State that `CONTRIBUTING.md` is documentation. Give the
   selftest an explicit reviewed list for literals that are mentioned but not read. Name the job that does the docs-only check.

5. **D6, D12 and D14: one missing area row stops every PR and `main`.**
   `select` is red for "a spec file without a row, a row without a file" anywhere in the tree, for every kind. The ruleset is
   not strict, so a PR whose run was green before this change merged can still merge afterwards with a new spec file and no
   row. The same happens later when two PRs each pass and together leave a row without a file. Then `select` is red on `main`
   and on every open PR, `docs/`, `backend/` and an urgent fix included, and no job starts. D14 covers only an open PR that
   pushes again.

   Required: `select` is red only for spec files the PR itself adds, renames or removes, or when the asked part needs the
   missing row. The whole-list check stays in `check:e2e-areas`. On `main`, `select` does not judge areas. State in D14 what
   to do about lanes that were green before the switch.

6. **Missing spec deltas: main specs would contradict the new behaviour.**
   - `ci-production-image-build`: "SHALL build the ... `Dockerfile` ... on every pull request targeting `main`". A `frontend`
     or `docs/` PR no longer does.
   - `ci-frontend-jest-sharding`: "The `frontend` job ... SHALL keep every other step it ran before". D4 moves many of them,
     and `frontend-jest` no longer runs on every PR.
   - `migration-version-guard`: the scenario says "the `frontend` job fails". That check reads backend files, so by D4 it moves
     to `hygiene`.

   Required: add these MODIFIED deltas and list them in the proposal. Check the other specs that name a CI job the same way.

### Non-blocking notes

- D4's rule "`frontend` keeps the steps that read only frontend, helio-mcp, e2e or `scripts/` files" is guarded only by reading
  (task 2.1). At least the docker, migration, cloud-run, node-root-encoding and temp-dir checks name `backend/`, `infra/` or
  the `Dockerfile`. The safe default is: a step goes to `hygiene` unless shown otherwise.
- `scripts/type-check-coverage.test.js` asserts that three steps are in `jobs.frontend.steps`. Keep them there.
- D5 gives the job condition as only `needs.select.outputs.<x> == 'true'`. `reuse` is skipped on a PR, so a job that also needs
  `reuse` is skipped without `!cancelled()`. That fails closed, but write the full condition down.
- D11: `e2e-slow.yml` also runs on PRs that edit it, `e2e-setup` or `e2e-apt-deps.sh`. Such a PR will now start 21 more browser
  jobs beside its own. Say whether that is wanted.
- D2: many recent branches end in lowercase `hel-<n>`. Say whether the ticket part ignores case.
- A `browser:<area>` label on a `docs/` PR: the spec says it adds the area, the D4 table says no. Pick one.
- D9: `cut-release.sh` should read the release notes from the commit it tags, not from the working tree.
- The criterion "names branches by the new rule, shown by one real run" has no task. This run's branch is the evidence; put it
  in the PR body.
