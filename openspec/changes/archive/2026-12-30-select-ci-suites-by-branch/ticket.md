# HEL-2334: CI: pick a PR's test suites by branch infix; run all tests before a release

## Description

Priority: Medium

Every PR runs every suite, whatever it changes: about 40 checks and 295 runner minutes (median since 2026-12-28 evening). Browser tests are 17 of those checks and about 215 of those minutes. Owner idea, 2026-12-29: let the branch name pick the suites, and run the browser tests before a release instead of on every PR. Helio releases often enough that few failures should pile up in between.

### What changes

**1. The branch name picks the suites.** The form becomes `[feature|task|bug]/<suite>/<description>/HEL-N`, for example `task/frontend/some-description/HEL-123`.

| Infix | Runs |
| -- | -- |
| `frontend` | frontend checks and jest |
| `backend` | backend compile and test groups |
| `full-test` | everything, browser tests included |
| none | frontend and backend, no browser tests; for changes that touch both, and for Dependabot |

Security and hygiene checks run on all of these. A suite name that isn't in the table (a typo, for example) fails with a message that lists the valid ones.

**Docs branches** have their own prefix and no infix: `docs/<description>/HEL-N`, for example `docs/update-some-doc/HEL-123`. They run only the security scans and a check that every changed file is a documentation file. Any other file fails the PR and is named in the message.

**2. Browser tests run before a release, not on every PR.** A `rc/<version>/<ticket>` branch runs every test and must merge to `main` before that version is cut. "Integration tests" is read here as the `e2e` and `e2e-prod-build` jobs.

**3. Cutting a release becomes a ticket.** Every release has its own Linear ticket, and that is the `<ticket>` in the `rc/` branch name. The ticket holds the whole ceremony: open the `rc/` PR, get every test green (fixing what fails), merge it, get the owner's go-ahead, cut the version and check production. The `/release` skill and its docs follow this flow.

**4. A PR can ask for part of the browser suite.** For example, it runs the spec files it adds or edits, plus an area chosen by a PR label, in as few groups as that needs. `scripts/e2e-shard.mjs` already splits by spec file and `@tag`s exist, so look there first.

**5. Agents see the rules and pick the narrowest suite that fits.** The full rule lives in `CONTRIBUTING.md`, with a short table in `CLAUDE.md`, which every session loads. The rule says:

* Choose from the files the ticket is expected to change. If in doubt between two, take the narrower one: CI adds a suite by itself when the changed files need it, so a narrow choice is safe.
* `full-test` is the exception, not the careful default. It needs one line in the PR saying which risk only the browser tests can catch. Good reasons: changes to the CI or test setup, to sign-in or routing, or to what the server ships with (removed or replaced libraries). "To be safe" is not a reason.
* To check one area in the browser, ask for that part (part 4) instead of `full-test`.
* Reviewers may ask for more coverage only by naming the fault they expect the narrower run to miss.

### Settle in planning

* **Wrong infix.** A `frontend` branch can still change backend files. Proposed: changed paths may add a suite, never remove one (this uses the path detection from <issue id="206a25f5-664f-4fe6-ab92-8f5bb7ef56b0" label="HEL-2059" href="https://linear.app/helioapp/issue/HEL-2059/ci-path-filters-so-backend-only-frontend-only-and-docs-only-prs-skip" />). `.github/**`, `scripts/**`, `schemas/**` and root config count as both.
* **Reuse on** `main` **(<issue id="00700a21-b160-43c7-9684-ee8b3728cb75" label="HEL-2294" href="https://linear.app/helioapp/issue/HEL-2294/ci-skip-the-full-run-on-main-when-the-merged-code-is-identical-to-what" />) would undo the saving.** Rule R9 in `docs/ci-main-reuse.md` accepts a PR run only if every job and group ran. With partial PR runs, every merge would trigger a full run on `main`. Decide what a push to `main` runs, and change the rule and its docs with it.
* `ci-complete` **is the only required check, and it treats skipped jobs as red** except under reuse. It must accept exactly the jobs the selection left out, and nothing else.
* **What the** `rc/` **PR commits.** GitHub won't open a PR with no changes. The release notes are a natural fit.
* **What the release script checks.** `scripts/release/cut-release.sh` should confirm that the commit it tags has the files the `rc/` PR tested. If something else merged in between, it refuses. `require-nightly.mjs` is a pattern to copy.
* **Later detection.** Browser tests do catch backend faults: on PR 1622 (Spark removal) they found a missing runtime library that shut the server down, which the backend tests hid. Consider running the normal browser suite nightly too, so a fault is found within a day and not at release time.
* **The orchestrator has the old branch format written into it.** Step 3 of `core/roles/orchestrator.md` in the Concertino repo says `[feature|task|bug]/[3-5-word-description]/[ticket-id]`, so lanes would keep using it whatever helio's docs say. It needs a Concertino change (best: read the rule from the repo it works in) and a `concertino sync` before this is switched on. Also check the Concertino scripts that read branch names.
* **What counts as a documentation file.** Use a list of paths, not the `.md` ending: Markdown files also live under `backend/src` and `frontend/src`. Proposed: root `*.md`, `docs/**` and `openspec/**` (a delivery run archives its own change there). Decide whether `.claude/skills/**` and `.claude/commands/**` count.
* **Formatting on docs branches.** Prettier and the OpenSpec hygiene check read these files too, but wouldn't run in CI on a docs branch. The pre-commit hook still runs them. If a commit skips the hook, the next PR with a full check goes red instead. Accept that, or add those two quick checks.

## Acceptance criteria

- [ ] A `frontend` PR with only frontend changes runs no backend or browser test jobs, a `backend` PR with only backend changes runs no frontend or browser test jobs, and a `full-test` PR runs everything
- [ ] A PR whose changes go beyond its infix also runs the suite for the files it changed, shown by a selftest
- [ ] `ci-complete` is green when only deselected jobs were skipped, and red when a selected job was skipped, failed or cancelled, shown by a selftest
- [ ] A merge after a partial PR run does not start the full browser suite on `main`, and the reuse rules and docs say why that is safe
- [ ] The release script refuses a commit that has not passed every test through a merged `rc/` PR, says how to get there, and keeps an override with a reason for urgent fixes
- [ ] The `/release` skill starts from a release ticket, and a ticket template or checklist lists the steps of the ceremony
- [ ] A PR can run a chosen part of the browser suite without running all 17 groups, and a selection that matches no test fails instead of passing
- [ ] A `docs/` PR runs only the security scans and the docs-only check, and fails when it changes any other file, shown by a selftest
- [ ] An unknown suite name fails with the list of valid ones, shown by a selftest
- [ ] `CONTRIBUTING.md` holds the full rule (names, how to choose, when `full-test` is justified) and `CLAUDE.md` the short table; the two old statements of the branch format are gone
- [ ] The Concertino orchestrator names branches by the new rule, shown by one real run
- [ ] CI fails a `full-test` PR that gives no reason
- [ ] Two weeks after it is switched on, the share of PRs per branch type is recorded here, with the reasons given for `full-test`
- [ ] Checks and runner minutes per PR, before and after, are recorded here

### Related tickets

* <issue id="cc250fee-d6e6-4f44-99d0-48768801ebc4" label="HEL-2058" href="https://linear.app/helioapp/issue/HEL-2058/ci-run-the-e2e-shards-at-merge-time-instead-of-on-every-pr-push" /> (browser tests at merge time) was canceled in favour of part 2.
* <issue id="206a25f5-664f-4fe6-ab92-8f5bb7ef56b0" label="HEL-2059" href="https://linear.app/helioapp/issue/HEL-2059/ci-path-filters-so-backend-only-frontend-only-and-docs-only-prs-skip" /> (skip jobs by changed path) was canceled in favour of part 1. Still to decide from it: which checks `helio-mcp/**` changes need, and a selftest that fails when a top-level directory belongs to no suite.
* <issue id="beb0981e-65cb-45cf-9d36-8329f1c8bfd8" label="HEL-2307" href="https://linear.app/helioapp/issue/HEL-2307/ci-enforce-45-seconds-of-new-browser-tests-per-ticket-and-350-minutes" /> (45 seconds per ticket, 350 minutes per run) measures browser tests on PRs, so its limits need another look after this.

## Owner answers (binding, they win over the description)

Posted by the driver agent. **Owner's answers to the planning points (forms, Dec 29 2026):**

1. **Full browser suite every night?** "Yes, on nights with changes (Recommended)". It runs at night if main has changed since the last run. A red night opens a ticket, as the wide browser checks already do. This comes on top of the run before a release.
2. **What runs when a PR adds or edits browser tests?** "Those files plus their area". CI runs the added or edited test files and the other browser tests of the same area by itself. This needs a list of which files belong to which area. The owner was told that it takes several shards for the bigger areas, and that shards are split by running time, not by topic.
3. **Formatting checks on docs branches?** "Yes, add both (Recommended)": Prettier and the OpenSpec check.
4. **Do** `.claude/skills` **and** `.claude/commands` **count as documentation?** "No, normal checks (Recommended)". They get the frontend and backend checks.

The ticket stays whole (the owner's choice) and starts after <issue id="2cb6063e-bcdb-47db-a661-cbbd1b645e38" label="CON-364" href="https://linear.app/helioapp/issue/CON-364/let-a-repo-set-its-own-branch-naming-rule-for-the-orchestrator-to" /> has landed and helio has synced. <issue id="2e4a1821-f6c7-45be-aa2e-baa4b2b9b88f" label="HEL-2319" href="https://linear.app/helioapp/issue/HEL-2319/ci-a-hung-git-checkout-uses-up-the-whole-job-stop-it-early-and-try" /> also changes `ci.yml` and lands before it.

**Left to planning:** what a push to `main` runs after a partial PR run, which checks `helio-mcp/**` needs, what the `rc/` PR commits, and how the area list stays complete. A new test file that belongs to no area should fail a check.
