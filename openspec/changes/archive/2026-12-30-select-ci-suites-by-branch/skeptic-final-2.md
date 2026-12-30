## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed commit: `2ad1128d840306e37866e666b51df7c1936f07e7`, base `3cdbbe15c66bdc281039674f793737d2921179a6` (still `origin/main`
after a fetch during this review).

No wrong green found, and both change requests of round 1 are fixed. No run on GitHub exists yet, so the workflow files are
judged by reading and by simulation.

### What I verified (with evidence)

My scripts and output: `/home/matt/Development/helio/.concertino/scratch/HEL-2334/skeptic2/`.

**1. Nothing was lost in the job split.** `steps.cjs` compares every step of the old and new `ci.yml` as parsed YAML.

- Every step of the old `frontend` job is in `hygiene` or `frontend`, unchanged.
- `security`, `backend`, `backend-compile`, `docker-image`, `frontend-jest` and `e2e-prod-build` keep all their steps.
- The only `e2e` changes are the cache inputs, which moved to `main-caches`, and the `E2E_PART_FILES` variable.
- `ci-complete` needs all 14 other jobs. The night's browser jobs have the same steps, services, environment and matrix as
  `ci.yml`'s, except for that variable.

**2. Wrong green.** I ran round 1's simulation again on this commit. It uses the real job conditions and the real
`verdict()`.

- 11 kinds of pull request, each job turned to every other result: 0 wrong greens. A failed `select` is red.
- A push to `main`, with and without reuse, takes no wrong result either. Reuse without numeric ids is red.
- Files or groups given without a part are now red too (round 1's third note).

**3. What GitHub really does.**

- Jobs of the last six `main` runs, read live: a matrix job skipped by its `if` is listed once under its bare id, as
  `skipped`. That is what R9 and the release check expect.
- `ci-complete` is the only required check (rules read live).
- `e2e-part`'s matrix is made from an empty text when no part is chosen. The job's `if` is decided first, so it is not read.
  If that were wrong, the run would be red, and this pull request's own first run would show it.
- Branch name and description reach the scripts through `env` or the API, never inside a `run:` line.

**4. Round 1, change request 1: fixed.** I planned a change to each of the 599 files under `e2e/` plus the config, one at a
time: no throw. The 25 or so files that start nothing are documents, tables, device plans, regression harnesses and node
selftests. All 15 area labels give a part of 1 or 2 groups. The two helpers that were stuck now bring their areas.

**5. Round 1, change request 2: fixed.** `openspec/config.yaml` points at `CONTRIBUTING.md`. The old rule is left only in
`CLAUDE.md`, which waits for the owner.

**6. Reuse on `main`.** R9 works out the selection again from the branch name and both names of a renamed file. R11 needs
the previous tip to be green when a suite was left out. `selftest:ci-main-reuse -- --mutate`: 11 of 11 rules proven.

**7. Release.** `require-rc.mjs`, run on the real tip of `main`, refuses with exit 1 and says how to get there.

**8. This pull request's own plan:** `full-test`, all suites, no part and no sweep. It is red without the reason line in the
description.

**9. Checks on this commit.** I ran the selftests with a runner's settings (`CI`, `GITHUB_ACTIONS`, no git user).

- `selftest:ci-select` 188, `selftest:ci-main-reuse` 249, `selftest:nightly` 137, `check:e2e-shard:selftest` 36: all pass.
- Root jest: 1451 passed.
- `check:e2e-areas`, `ci-complete-needs`, `precommit-ci-parity`, `ci-checkout-stall`, `ci-sbt-guard`, the compile cache
  selftest, `openspec`, `spec-structure`, `test-rules`, `no-credential-leak`, `dependabot`: all exit 0.
- `lint` and `format` through `run-gate.sh`: exit 0. Spot check: `SPOT-CHECK PASS format`.
- No `frontend/**` or `backend/**` file changed, so those suites do not apply. No UI change, so I started no servers.
- I did not run the parked check of a part against real Playwright, in any form.

**10. Acceptance criteria.**

| Criterion | Evidence |
| --- | --- |
| Suites per branch; changes beyond the infix | `plan.mjs` (`suiteFlags`), `paths.mjs`; selftests `plan`, `paths`, `drift`; point 2 |
| `ci-complete` green and red as asked | `verdict.mjs`, `verdict-cases.mjs`; point 2 |
| No browser suite on `main` after a partial run; docs say why that is safe | `FIXED.main`, R9 and R11, `docs/ci-main-reuse.md` |
| The release script refuses, says how, has an override | `require-rc.mjs`, `cut-release.sh`; point 7 |
| `/release` from a ticket, with a checklist | `.claude/commands/release.md`, `docs/releases/README.md` |
| Part of the browser suite; no match fails | `areas.mjs`, `choosePart`, `partFromEnv`; point 4. Not yet run for real |
| `docs/` branches; unknown suite; `full-test` reason | `branch.mjs`, `checkDocs`, `fullTestReason` and their selftests |
| Rules in `CONTRIBUTING.md` and `CLAUDE.md` | First done; `CLAUDE.md` waits for the owner |
| Orchestrator names branches by the new rule | this run's branch |
| Two-week shares, after-numbers | prepared: `scripts/ci-pr-cost.mjs`, before-numbers saved |

The owner's four answers are followed: a full night run when `main` changed, added or edited files plus their area, both
formatting checks on `docs/`, and `.claude/` files get the normal checks.

### Verdict: CONFIRM

### Non-blocking notes

- A JavaScript file under `docs/` counts as documentation, but `docs-checks` does not run the linter. A lint fault in such a
  file would first show in `hygiene` on `main`. There is no such file today (`docs/` holds one `.sh` file and no JavaScript).
  Adding `js`, `mjs` and `cjs` to the `.ts` rule in `paths.mjs` would close it.
- Before the merge, look at this pull request's first run: all jobs start (anchors), `e2e-part`, `e2e-sweep` and
  `docs-checks` are listed as skipped, and `ci-complete` is green.
- That run does not start `e2e-part` or `e2e-sweep`. The first pull request with a part and the first `rc/` pull request are
  their first real runs. After the merge, create the 15 `browser:` labels.
