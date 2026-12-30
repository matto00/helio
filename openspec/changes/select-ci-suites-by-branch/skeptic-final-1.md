## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit: `ba892d2d021e6b27a77afcec41e3f99b9b269fd5`, base `3cdbbe15c66bdc281039674f793737d2921179a6` (live `origin/main`).

I found **no wrong green**: not for any branch kind, a push to `main`, the night run or a release. The REFUTE is for one
wrong red that a correct pull request cannot get out of by any documented step, and one leftover statement of the old
branch rule that agents read. Both are small.

### What I verified (with evidence)

My scripts and output are in `/home/matt/Development/helio/.concertino/scratch/HEL-2334/skeptic/`.

**1. Wrong green, pull requests and `main`.** `verdict-sim.mjs` reads the real `ci.yml`, evaluates each job's `if` from the
results of its `needs`, and feeds the outcome to the real `verdict()`.

- 11 pull requests: `frontend`, `backend`, a `frontend` branch with a backend file, a file moved out of `backend/`,
  Dependabot, stack, `full-test`, `rc/`, `docs/`, a label, and a changed `playwright.config.ts`. Each is green when all goes
  well and runs the jobs of the D4 table.
- For each I set every single job in turn to failure, cancelled, skipped or success: **0 wrong greens**.
- I also changed each output of `select`. A missing or odd flag is red. The only ways to be green with less work need
  `select` itself to compute a wrong `true` or `false`; that is the job of `plan.mjs`, which has its own cases.
- A failed `select` is red. On `main`, reuse without a numeric PR and run id is red.
- Refused as they should be: a misspelt or capitalised suite, a missing part, `docs/` with `.claude/skills/`,
  `docs/helio-mcp-npm.md` or code, an `rc/` branch without its notes, `full-test` without a reason, an unknown label and an
  empty file list. `docs`, `Docs/x/HEL-1`, `/frontend/...` and a fork's `main` run both suites.

**2. How GitHub will read the workflow** (read, not run; no run exists yet).

- `e2e-part`: the job `if` is decided before the matrix, so `fromJSON('')` is not evaluated on a skipped job. If I am wrong,
  the result is a red run, not a green one.
- `!cancelled()` with a failed `select`: the outputs are empty, so every gated job is skipped and `ci-complete` is red.
- Anchors are only whole values (`services`, `env`, `steps`), with no merge keys, which GitHub does not support.
- Token: the repository is public, and the log of run 52764843084 shows `Contents: read`. `select` needs only `GET pulls/N`;
  the client asks again without the token on a 403, and red follows if that fails too.
- `fetch-depth: 2` on the merge commit gives both parents, and anything else throws.
- `ci-complete` is still the only required check (ruleset read live), not strict, as before.

**3. The path map (D3), checked by running the tests, not by reading them.** I recorded the name of every file that the root
jest suite (1451 tests) and the 189 frontend jest files that touch the file system open. No file outside `openspec/` lacks
the frontend suite in the map. (Four old scripts in `openspec/changes/archive` were opened; I take that to be jest's own
crawl of the tree.) For Scala I searched the test sources for paths that leave `backend/`: `.github/`, `infra/`,
`helio-mcp/src`, `schemas/`, `shared-test-fixtures/`, two frontend files and `docs/user-reference-inventory.md`. All are in
the map.

**4. A `docs/` merge cannot turn `main` red with a fault its own run did not show.** I ran 31 of the `hygiene` steps with
the same recorder. Among those, only the credential check opens documentation, and `docs-checks` runs it.

**5. Reuse on `main` (R9, R11): sound.** The selection is worked out again from GitHub's records with both names of a rename;
R5 and R6 tie it to the tested tree; a previous tip that is not green makes both suites run.

**6. Night run: sound.** `nightly-result` needs `sweep`, `e2e` and `e2e-prod-build` each to be `success`. A failed `decide`
runs the tests.

**7. Release: sound.** I ran `require-rc.mjs` for real on the tip of `main`: refused, exit 1, with the way to get there. It
needs a squash of exactly one `rc/<version>/` PR, the same tree, the previous tip inside the head, and every job of the
commit's own `ci.yml` that `rc` asks for, the browser jobs included.

**8. The planner and the finder cannot open an env file or leave their folders: confirmed.** `fence.mjs` built a throwaway
tree with fake settings files inside and outside `e2e/`, links to them, a linked folder, and helpers that name them. 15 of
15 direct reads were refused, `..` and links included. In all planning runs, no name with `.env` and nothing outside the
tree was ever passed to an open call. `drift.mjs` opens only tracked jest or Scala test files, never through a link or by a
settings name. I did not run the first planner version, nor any `e2e-shard.mjs` part.

**9. Gates.** On this commit: `lint` and `format` through `run-gate.sh`, spot check PASS, root jest 1451 passed,
`selftest:ci-main-reuse` 248, `selftest:ci-select` 178, `selftest:nightly` 137, `check:e2e-shard:selftest` 36. No
`frontend/**` or `backend/**` file changed, so those gates do not apply. No UI change, no servers.

**10. Acceptance criteria.**

| Criterion | Result |
| --- | --- |
| Suites per branch; beyond the infix; `ci-complete`; `docs/`; unknown suite; reason for `full-test` | met (1; selftests `branch`, `plan`, `verdict`) |
| No browser suite on `main` after a partial run, and the docs say why that is safe | met (`FIXED.main`, `docs/ci-main-reuse.md`) |
| The release script refuses, says how, has an override | met (7) |
| `/release` from a ticket, with a checklist | met (`docs/releases/README.md`) |
| Part of the browser suite; no match fails | met, but see change request 1 |
| Rules in `CONTRIBUTING.md` and `CLAUDE.md`, old statements gone | `CLAUDE.md` waits for the owner; see change request 2 |
| Orchestrator names branches by the new rule | this run's own branch |
| Two-week shares, after-numbers | prepared (`scripts/ci-pr-cost.mjs`, before-numbers saved) |

**11. Docs.** A newcomer can choose a name, read a red `select` and try a plan locally from `CONTRIBUTING.md` and
`docs/ci-suites.md`. Plain English.

### Verdict: REFUTE

### Change Requests

1. **Editing either of two browser-test helpers gives a pull request that is always red.** The files are
   `e2e/support/cspViolations.ts` and `e2e/support/hel1683-regex-main-thread.ts`.
   - Cause: every spec that uses them holds only `@prod-build` tests (`hel1716-password-reset-csp`, `hel1859-security-headers`,
     `hel1859-security-headers-app`; and both `hel1683-regex-main-thread-*`). `planPart` (`scripts/ci-select/areas.mjs`) still
     puts them in the part. The `e2e-part` job lists with `--project=dev`, which leaves `@prod-build` tests out, so
     `choosePart` throws "no file of the part is a test Playwright discovers". `ci-complete` is red. A re-run changes nothing,
     and the docs name no way out; `e2e-prod-build`, the job that does test the change, runs and can be green.
   - Shown with the pure functions `select` and `choosePart` (`prod-only.mjs`, output `prod-only.txt`): `part=true`, one
     group, then the throw. I tried every file under `e2e/` alone (`undisc.mjs`, quarantined specs counted as not
     discovered): exactly these two fail.
   - Fix: a part that would hold only such specs must not start `e2e-part`, only `prod_build`; or add the area of a spec that
     holds a `@prod-build` test when its helper changes, as is done for an edited spec file. Keep the rule that an asked part
     without a test is red.
   - Add a selftest case that is red first: a helper whose only users are `@prod-build` specs. Best also hold it for every
     tracked file under `e2e/`, so a new helper of this kind is found by the selftest and not by a stuck pull request.
2. **`openspec/config.yaml` line 24 still states the old branch rule**:
   ``Branch format: `[feature|task|bug]/[3-5-word-description]/[ticket-id]` ``. OpenSpec hands this text to every agent that
   writes a proposal or design, so agents would read two rules, and the old form never picks a narrow suite. The ticket asks
   for the old statements to be gone. Replace the line with a pointer to `CONTRIBUTING.md`, "Branch names and test suites".

### Non-blocking notes

- `docs/ci-suites.md`, "Running part of the browser suite": an edited `@nightly` test runs only its usual cells there; the wide
  ones run at night or on `rc/`. A quarantined file (`testIgnore`) is not run at all, only named in the log. One sentence
  each would stop someone from taking the green for proof.
- The same page says that `docs/` adds nothing, but a `.ts` or `.tsx` file there selects both suites (evaluation 2, note 1).
- `ci-complete`'s verdict does not look at `part_files` on a `full-test` or `rc/` run. A non-empty value would shrink `e2e`
  without a red. The code cannot produce one today (`outputs()` leaves it empty). One line in `selectionProblems` would close
  it for good.
- For the pull request text: the first run on GitHub is the first proof of the anchors, the run-time matrix and the skipped
  `e2e-part`. This branch is `full-test`, so it does **not** run `e2e-part` itself. The first real part run comes with a
  later pull request; watch it.
