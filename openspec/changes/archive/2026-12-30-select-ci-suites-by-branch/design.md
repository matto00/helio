## Context

See proposal.md for why. Facts that shape the design, all read from the tree or from GitHub on 2026-12-30:

- `ci-complete` is the only required check (ruleset 14964282, non-strict). `scripts/ci-main-reuse/verdict.mjs` decides it.
- Concertino's merge check (`scripts/concertino/lib/ci-rollup.cjs`, `judge`) treats SKIPPED as neutral and requires
  `ci-complete` to be SUCCESS, so skipped jobs beside a green `ci-complete` pass.
- GitHub lists a matrix job skipped by its job-level `if` once, under the bare job id (`e2e`, not `e2e (1)`).
- Suites read each other's files. Jest tests read nine backend main-source paths (one, `domain/steps`, is a directory) and four
  backend test resources. Scala tests read `helio-mcp/src` (a directory), two frontend files, `infra/deploy-backend.sh` and
  `docs/user-reference-inventory.md`; a jest test needs `docs/helio-mcp-npm.md`. `check:test-rules` reads `CONTRIBUTING.md`.
- Many browser suites live in `e2e/support/` and are called from thin spec files.
- The job token (`contents: read`) can read pull request records (probe log of run 52764843084: `access: token`).

## Goals / Non-Goals

Goals: least work per PR that still tests what the PR changed; every doubt is red, never silently less. Non-goals: see
proposal.md.

## Decisions

**D1 One `select` job, plain node, no `npm ci`.** `scripts/ci-select.mjs` with modules in `scripts/ci-select/`:
`branch.mjs` (name to kind), `paths.mjs` (path to suites), `areas.mjs` (browser parts), `plan.mjs` (kind + files to
outputs, and the map from output to jobs). It runs on every event. Changed files come from `git diff --no-renames`
between the merge commit and its first parent (`fetch-depth: 2`, two parents required), so a rename counts under both
names, a deletion counts, and nothing is cut. An empty list or a failed diff is red. On `main`, R9 uses the comparison
record: old and new names count, and a list at GitHub's 300-file cap means no reuse, as today. Branch name, PR number
and body arrive through `env` or the API, never in a `run:` line, and are matched against fixed patterns. Labels and
body are read live, so "Re-run all jobs" sees a new label or reason. If the read fails after retries, `select` is red.
Outputs, each `true` or `false`: `hygiene docs frontend backend browser prod_build part sweep`; plus `kind`,
`part_shards`, `part_files`. They are written once, at the end, only on success.

**D2 Names.** `[feature|task|bug]/<suite>/<description>/HEL-N`; without a suite: both suites.
`docs/<description>/HEL-N`. `rc/<x.y.z>/HEL-N`. `HEL` in any case. A `feature|task|bug` name with one part too many, an
unknown suite, a suite but no description or no ticket, or a malformed `docs/` or `rc/` name is red with the list of
valid forms. Every other name (`dependabot/**`, `stack/STACK-<n>/a<k>/<ticket>`, `revert-...`, `task/x`) runs both
suites, which is never less than the default.

**D3 Paths add suites.** First match wins; an unlisted path means both.

| Path | Adds |
| --- | --- |
| `docs/user-reference-inventory.md` | backend |
| `docs/helio-mcp-npm.md` | frontend |
| `.ts`/`.tsx` under `docs/` or `backend/` (the type-check coverage jest test lists every tracked one) | both |
| other `docs/**`, root `*.md` (`CONTRIBUTING.md` included), `openspec/**` | nothing (documentation) |
| the backend and frontend paths the other side's tests read (Context) | both |
| `backend/**`, `Dockerfile`, `.dockerignore` | backend |
| `frontend/**`, `e2e/**`, `playwright*.config.ts` | frontend |
| `helio-mcp/src/**` | both; the rest of `helio-mcp/**`: frontend |
| `.github/**`, `scripts/**`, `schemas/**`, `shared-test-fixtures/**`, `infra/**`, `.claude/**`, root config, unlisted | both |

Two selftests keep this true. Every tracked top-level entry must be named in the map. And every string literal in a jest
or Scala test that names an existing file **or directory** of another tree must map to that test's suite; a directory
stands for everything below it. Literals that are only mentioned (`docs/sql-source-roles.md` in `SqlTab.test.tsx`) are
on a reviewed list with a reason. Known limit: a path put together from pieces is not seen.

**D4 Jobs.** `frontend` is split: `hygiene` gets every step that reads backend, schema, infra, OpenSpec or whole-repo
files; `frontend` keeps the steps that read only frontend, helio-mcp, e2e or `scripts/` files. A step whose inputs are
in doubt goes to `hygiene`. `select` does the docs-only check (D3's documentation rows). `docs-checks` holds the hygiene
steps that read documentation files (Prettier, the OpenSpec checks, `check:no-credential-leak`, `check:test-rules`), so
a docs merge cannot turn `main`'s hygiene red with a fault its own PR did not show. `backend` means `backend-compile`,
`backend` and `docker-image`.

| Branch | hygiene | docs-checks | frontend, frontend-jest | backend-compile, backend, docker-image | e2e-part | e2e, e2e-prod-build | e2e-sweep |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `docs/` | no | yes | no | no | no | no | no |
| `<type>/frontend/` | yes | no | yes | if files need it | if asked | no* | no |
| `<type>/backend/` | yes | no | if files need it | yes | if asked | no* | no |
| no suite, Dependabot, stack, other | yes | no | yes | yes | if asked | no* | no |
| `<type>/full-test/` | yes | no | yes | yes | no | yes | no |
| `rc/` | yes | no | yes | yes | no | yes | yes |
| push to `main` | yes | no | yes, or reused | `backend-compile` yes; others yes, or reused | no | no | no |

The scheduled or manual night run (`e2e-slow.yml`, only when `main` has a commit without a result) runs `e2e`,
`e2e-prod-build` and the nightly copies (`sweep`), and nothing else; `nightly-result` is green only if all of them
succeeded.

`select`, `security` and `ci-complete` run on all. `main-caches` runs on every push to `main`, `reuse` too. `*`:
`e2e-prod-build` runs with a part that holds a `@prod-build` test. "If asked" is D6. For every cell `ci-complete` expects
`success` where the job runs and `skipped` where it does not; nothing else is green.

**D5 Verdict fails closed.** Job conditions are `!cancelled() && needs.select.outputs.<x> == 'true'`, for the reusable
jobs also `needs.reuse.outputs.reuse != 'true'`, so a broken `select` starts nothing. `verdict.mjs` needs `select` to be
`success`, a known `kind`, every output exactly `true` or `false`, and the outputs allowed for that kind by the table
above (a `frontend` kind with `frontend=false` is red; `kind=main` if and only if the event is a push). Then each job
must be exactly `success` or `skipped` as the outputs say. Alternative "run everything when `select` fails" was
rejected: the run is red anyway and would cost 299 minutes.

**D6 Browser parts.** `e2e/areas.tsv` holds `file<TAB>area`, sorted, one row per `e2e/*.spec.ts`, 10 to 15 areas. A part
is the union of: each added or changed spec file plus its area; for a changed file in `e2e/support/` the spec files that
import it, directly or through others, plus their areas when it defines tests itself; all files for
`playwright.config.ts`, whatever it loads directly or through others (setup, teardown, reporter) and
`e2e/fixtures/web-fonts/**`; for another fixture, the files that name it; the area of each `browser:<area>` label.
`prod-build.guard.ts` the `dbGuard*` selftest files and `scripts/ci-e2e-db-guard-selftest.sh` select `prod_build`. A
short list adds nothing (README, tables, device plans, tsconfig, regression harness). A deleted helper adds nothing:
`check:e2e-types` finds a user that is left. Any other file under `e2e/` that nothing uses is red. `select` is also red
for: a spec file this PR adds, renames or removes whose row does not follow, an unknown area label, a label on a `docs/`
branch, and an asked part that is empty or needs a missing row. The planner does not judge which tests of a chosen file
run: Playwright's own list does. Since `--project=dev` runs no `@prod-build` test, a changed helper also brings the area
of each spec using it that mentions `@prod-build`, so its part always holds dev tests. Groups = `ceil(weighted seconds / 1200)`, 1 to 17 (1200
is the full suite's share per group today). Each group intersects with Playwright's own discovery, runs `e2e-shard`'s
exact-once and selection checks, and fails if it has no file. `e2e-part` reuses the `e2e` job's `services`, `env` and
`steps` through YAML anchors, so there is one copy. Adding a label does not start a run (`labeled` would start a second
run on every Dependabot PR and change the run's actor, which auto-merge checks): the label is set when the PR is opened,
or "Re-run all jobs" is used. Until then nothing happens, not even at the end of the running run; the next push also
picks it up. The docs say so.

**D7 Settled: push to `main`.** It runs hygiene, frontend and backend, never browser jobs, and reuses the PR's result
when the rules hold. R9 becomes: the run holds exactly the jobs the selection (recomputed on `main` from the PR's branch
name and the merged file list) asks for, all successful, and the deselected ones skipped; browser jobs may be either.
New R11: when the PR run left out frontend or backend, the CI run of `main`'s previous tip must be green. Why that is
safe: the files a left-out suite reads did not change (D3), the merged tree is identical to the tested one (R6 stays),
and the suite was green on the previous tip, which rests on the tip before it. A red, cancelled, missing or still
running run of the previous tip breaks that chain, and then both suites really run on `main`, which starts a new chain.
The docs say this. `hygiene` always runs on `main`, so docs merges get it too. A browser fault is found the same night
or by the `rc/` PR.

**D8 Settled: helio-mcp.** Its tests, types and packaging run in the frontend jobs. `helio-mcp/src/**` also needs backend,
because a backend test reads those files. `docs/helio-mcp-npm.md` counts as frontend, not as documentation.

**D9 Settled: the `rc/` PR commits `docs/releases/v<x.y.z>.md`** (title and prose for users). `select` is red when an
`rc/<x.y.z>/` PR lacks it. `cut-release.sh` prints it, read from the commit it tags, above the changelog unless
`RELEASE_HEADLINE` is set. Fixes found by the run go into the same PR.

**D10 One release gate.** `require-rc.mjs` replaces `require-nightly.mjs`. It needs: the commit is the merge commit of
one PR into `main` from this repository's `rc/<next version>/HEL-N`; no PR of that branch was retargeted or stacked; the
PR head held `main`'s previous tip; the commit's tree equals the tested tree; the newest PR run is green with every job
of `ci.yml` that `rc` asks for. The `rc/` run includes the nightly copies (`e2e-sweep`, three groups), so it covers all
that the nightly check did, on the same files, and the owner passes one gate. A selftest proves it: every browser test
job behind `nightly-result` has a job in `ci.yml` with the same test steps that `rc` selects. `SKIP_RC_CHECK="<reason>"`
is the only override; a set `SKIP_NIGHTLY_CHECK` is refused with a pointer. When something merged in between, the
message says to open a new `rc/` PR.

**D11 Nightly.** `e2e-slow.yml` gets the jobs `e2e` (17 groups) and `e2e-prod-build` beside `sweep`; `nightly-result`
needs all three. The existing decide, ticket and flaky code then covers them. It also runs on PRs that edit it or the
browser setup action; that is wanted, because only this shows that the night still starts. Names and artifacts equal
`ci.yml`'s, so shard weights can be made from a nightly run.

**D12 Settled: area list complete.** `check:e2e-areas` (in `frontend`) judges the whole list. `select` judges only
what the PR changes or asks for (D6), and nothing on `main`, so one missing row never stops other PRs' `select`.

**D13 `full-test` reason.** A line `Full-test reason: <text>` in the PR body. HTML comments are removed first. Empty,
`<...>`, `none`, `n/a` and "to be safe" are red. The PR template explains the line in a comment.

**D14 Settled: the switch.** A PR run uses the workflow of the merge with `main`, so an open PR gets the new rules at
its next push. Old names and Dependabot keep both suites. Results from before the switch stay valid for their PRs. On
`main` such a run lacks the new jobs, so it is not reused and `main` runs both suites. An open PR that adds a spec file
must add its area row. If one that was green before the switch merges without it, `check:e2e-areas` is red in `frontend`
on `main` and on frontend PRs until the row is added; so the PR body asks for lanes with new spec files to merge `main`
first.

**D15 Numbers.** `scripts/ci-pr-cost.mjs` reads runs since a date and prints, per branch kind, PRs, checks, runner
minutes and the `full-test` reasons. The before-numbers come from it; the PR body gives the command for the
after-numbers.

## Gate-Chain Implications Checklist

The hook gets no new line. `check:e2e-shard:selftest` (invoked by the hook) covers new cases.

- **What does it execute?** Node cases over pure functions and one CLI call of `scripts/e2e-shard.mjs weights` in a temp dir.
- **What environment does it inherit, and from where?** The hook's; it reads `process.env` only for `PATH` in that call.
- **Does it write anything outside its own sandbox?** No: only its own `mkdtemp` directory, removed at the end.
- **Does it behave differently from a linked worktree than from a main checkout?** No: paths come from `import.meta.url`; no git.
- **What happens on its first run?** The same as on every run; it keeps no state.

## Risks / Trade-offs

- A backend or library fault that only a browser sees reaches `main` → nightly run the same night, `rc/` run before a release.
  Dependabot patch and minor updates auto-merge without browser tests under the owner's rule; the same two runs catch them.
- YAML anchors in Actions are new here → the PR's own run proves them before merge.
- A change to `e2e/support/auth.ts` runs all browser files → intended: it changes every browser test.
- `select` needs the GitHub API on PRs → bounded retries, then red with a "re-run" message.

## Planner Notes

This run's own branch is the "one real run" of the naming criterion. Self-approved: the hygiene split; the extra docs
checks (they read documentation and take seconds); `rc` versions are `x.y.z`; replacing the nightly release check (said
openly in the PR).