## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed commit: `9edf80261f4d01b467cb81cb5644053bf164c9ba`, base `a7b51de65f8130ca24cbd6ad9ef8124a9aba1b3a` (`origin/main`
after a fetch during this review).

No wrong green found, and no correct pull request that stays red. The changes since `2ad1128d8` are sound. No run on GitHub
exists yet, so the workflow files are judged by reading and by simulation.

### What I verified (with evidence)

My scripts and output: `/home/matt/Development/helio/.concertino/scratch/HEL-2334/skeptic3/`.

**1. `CLAUDE.md`.** The table names the same six forms and suites as `CONTRIBUTING.md` and `scripts/ci-select/branch.mjs`. The
reason line, the label name and the pointer are right. Outside the change folders no file states the old branch format any more.

**2. The merge of `main`.** Against `main` this branch changes only `areas.tsv` and `README.md` under `e2e/`, and neither
`concertino.config.json` nor `jest.config.cjs`: the merge took `main`'s versions. The rule in `concertino.config.json` agrees with
this change. The new helper `chartReady.ts` selects the 13 spec files that use it, in one group. Root jest still runs 144
suites.

**3. `e2e-shard.mjs plan` with `E2E_PART_FILES`.**

- It uses the same `partFromEnv` and `plan` as `run`, so both shard the same list. `run` is unchanged.
- Without the variable, `plan 17` lists 350 files in 17 groups.
- A list Playwright does not know exits 1 with a clear message.
- The new selftest case can't start Playwright (empty `PATH`), and it would fail without the change: `plan` would then stop at
  the missing `npx`, with another message.

**4. A chosen part against Playwright's own list, wider than the saved evidence.** I took the 350 files that `plan 17` got from
Playwright, and planned a change to every single file under `e2e/` and every area label (`every.mjs`).

- 585 of them give a part. Every one finds tests to run, splits exactly, and has no empty group.
- 12 files are chosen but not run: five with only `@prod-build` tests, which have their own job, and seven quarantined ones. The
  log names them, and the docs say so.
- No file that Playwright finds lacks an area row. The `sources` section of the saved evidence holds exactly the files of that
  area.

**5. Wrong green.** I ran the simulation of the earlier rounds again on this commit, with the real job conditions and the real
`verdict()`.

- 11 kinds of pull request, each job turned to every other result: 0 wrong greens. A failed `select` is red.
- A push to `main`, reused or not: 0 wrong greens. Reuse without numeric ids is red.
- I read `ci.yml`, `e2e-slow.yml`, the selection, the verdict, the reuse rules and the release check again in full. The only way
  to less work with a green result is a wrong answer from `select` itself, which its selftests and the path drift check guard.

**6. Release.** `require-rc.mjs` on the real tip of `main` refuses with exit 1 and says how to get there.

**7. This pull request's own plan:** `full-test`, all suites, no part, no sweep. The reason line in the draft description is
accepted.

**8. Gates on this commit, run by me.**

- `lint`, `format` through `run-gate.sh`: exit 0. Spot check: `SPOT-CHECK PASS lint`.
- Root jest 1451 passed, `selftest:ci-select` 188, `selftest:ci-main-reuse` 249, `selftest:nightly` 137,
  `check:e2e-shard:selftest` 37.
- Exit 0: `check:e2e-areas`, `check:e2e-types`, `check:e2e-prod-build-projects`, `check:ci-complete-needs` and its selftest,
  `check:precommit-ci-parity`, `check:ci-checkout-stall`, `check:jest-shards`, `check:openspec`, `check:spec-structure`,
  `check:test-rules`, `check:no-credential-leak`, `check:dependabot-auto-merge:selftest`.
- No `frontend/**` or `backend/**` file changed, so those suites do not apply. No UI change, so I started no servers.

`changed-files.md` names exactly the files of the diff, the change folder aside (compared by script).

**9. Acceptance criteria.**

| Criterion | Evidence |
| --- | --- |
| Suites per branch; changes beyond the infix | `plan.mjs` (`FIXED`, `suiteFlags`), `paths.mjs`; point 5 |
| `ci-complete` green and red as asked | `verdict.mjs`; point 5 |
| No browser suite on `main` after a partial run; docs say why that is safe | `FIXED.main`, R9 and R11, `docs/ci-main-reuse.md` |
| The release script refuses, says how, has an override | `require-rc.mjs`, `cut-release.sh`; point 6 |
| `/release` from a ticket, with a checklist | `.claude/commands/release.md`, `docs/releases/README.md` |
| Part of the browser suite; no match fails | `areas.mjs`, `choosePart`; points 3 and 4 |
| `docs/` branches; unknown suite; `full-test` reason | `checkDocs`, `branch.mjs`; the refusals at the end of `sim.txt` |
| Rules in `CONTRIBUTING.md`, short table in `CLAUDE.md`, old statements gone | point 1 |
| Orchestrator names branches by the new rule | this run's branch |
| Two-week shares, after-numbers | prepared: `scripts/ci-pr-cost.mjs`, before-numbers saved |

### Verdict: CONFIRM

### Non-blocking notes

- **Update the draft description before the pull request is opened** (`.concertino/scratch/HEL-2334/pr-body.md`, not part of the
  commit). Item 4 still says that `CLAUDE.md` is not changed and points at `claude-md-proposed.md`, which is deleted. The last
  paragraph still says that the check of a part against Playwright's list was parked; it has been done. The count of reviews is
  old too.
- Still open from round 2, and harmless today: a JavaScript file under `docs/` counts as documentation, but `docs-checks` does
  not lint it. There is no such file.
- Before the merge, look at this pull request's first run: all jobs start (shared YAML blocks), `e2e-part`, `e2e-sweep` and
  `docs-checks` are listed as skipped, and `ci-complete` is green. `e2e-part` and `e2e-sweep` first run on later pull requests.
  After the merge, create the 15 `browser:` labels.
