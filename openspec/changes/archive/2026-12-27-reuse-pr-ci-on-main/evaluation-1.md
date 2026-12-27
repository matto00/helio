## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: 4dc012bebc535a8fb35dc480c3016e4f66899078 (base 8c5e5b1c2). No input was found for which `decide` wrongly
answers reuse, and no current state in which `ci-complete` is green although a required test job did not run. The change
requests are one small workflow defect and missing tests; the decision logic itself needs no change.

### Phase 1: Spec Review — FAIL
Issues:
- Spec scenario "records unavailable" and design D5 ("a failure leaves the output empty", decision job succeeds) do not
  hold for a slow install (CR1).
- Acceptance criterion "Each rule has a test that fails without it" is not met for three rule clauses and for the workflow
  wiring that R1, R2, R5 and the verdict depend on (CR2, CR3).

Everything else matches:
- D1's proof is sound for squash, merge and rebase merges. Its premise was checked live: ruleset "main - no delete" is
  active, has `non_fast_forward`, and has no bypass actors.
- D10 (stacks), judged fresh: GitHub's REST reference documents `stack` on the pull request record. It is absent on PR
  1595, as the fixture assumes. If GitHub ever dropped `stack` after a merge, an upper PR would still be stopped by R3
  (base is not main) or R4's two retarget events, so reuse stays safe. Comparing with the push's `before` is right.
- The timing-data reading (proposal, docs) is stated openly; task 6.2 puts it in the PR description. Not silently changed.
- Tasks 6.1 and 6.2 are delivery steps, correctly open.

### Phase 2: Code Review — FAIL
Gates: `gate-run.sh check` answered REUSE for selftest, mutation, lint, format-check and check-openspec on this code. The
logs were read and match their records; no log of the 21 records holds a failing line. Own runs:
- Spot check: selftest, 103 passed, 0 failed.
- Live `decide` with real push values for 8c5e5b1c2, without a token: `reuse`, PR 1595, run 52128448128, correct outputs.
- New clause mutation on a scratch copy of the scripts (`.concertino/scratch/HEL-2294/eval1/clauses.mjs`): 21 clause
  mutants and 7 ci.yml mutants. The executor's mutation removes whole rules only, so it cannot see these. Survivors that
  matter are in CR2 and CR3. The rest are redundant with the API query or another check.

GitHub expression semantics checked by reading:
- On PRs `reuse` is skipped and its outputs are empty; `!cancelled()` replaces the implicit `success()`, so gated jobs run,
  and `main-caches` (implicit `success()`) is skipped. `vars` unset gives `'on'`. `github.event.forced` becomes `false`.
- "Re-run failed jobs" on main keeps attempt 1's `reuse` output, and the verdict stays consistent with it.
- The composite `inputs.caches-only` defaults to the string `false`; other callers behave as before.
- Only `check:openspec` reads a ref among the scripts the gated jobs run, as D3 says (git grep). Both cache saves of the
  sbt and compile caches are in `backend-compile`, which always runs.
- PR runs differ only by two skipped jobs, the selftest, the probe (at most 2 min) and the verdict step.

Files: largest new source file is 168 lines. Commit trailer present.

### Phase 3: UI Review — N/A
No frontend source changed.

### Overall: FAIL

### Change Requests
1. `.github/workflows/ci.yml`, job `reuse`: the checkout, setup-node and `npm ci` steps have no step timeout. A stalled
   `npm ci` uses up the job's `timeout-minutes: 6`; the job is then `cancelled`, `continue-on-error` does not help, and
   `ci-complete` turns red although every test ran and passed. This repository has already measured a 7-minute `npm ci`
   with a cache hit (run 39711300255, quoted in `.github/actions/e2e-setup/action.yml`). Give each of those steps a
   `timeout-minutes` and set the job timeout above the sum of all step timeouts (for example 1, 1, 2 and 3, job 9). Make
   the structure check require both.
2. `scripts/ci-main-reuse-selftest/rule-cases.mjs`: add cases for rule clauses that can be removed today with all 103 cases
   still green:
   - R8, `r.head_branch === head.ref` in `facts.mjs`: the only thing that stops a run of the same commit opened from
     ANOTHER branch. R4 inspects only this PR's own branch, so such a run could have been against a moved base. Case: a run
     that differs only in `head_branch` gives a full run.
   - R8, conclusion: weakening `=== "success"` to `!== "failure"` survives. Case: a newer run concluded `cancelled`.
   - R7, `.github/` outside `workflows/`: narrowing the pattern to `.github/workflows/` survives. Case: a merge that
     changes `.github/actions/e2e-setup/action.yml`.
   - R8, `total_count !== runs.length` (truncated run list). Case: `total_count` larger than the list.
   - R2, forced unknown: replacing `!== "false"` by `=== "true"` survives. Case: `forced` is an empty string.
3. `scripts/ci-main-reuse-selftest/structure.mjs` and `structure-cases.mjs`: the structure check reads the real ci.yml but
   does not check the wiring the rules rest on. Each of these edits to ci.yml leaves the selftest green. Check them and add
   one mutation each:
   - verdict step in `ci-complete` with `continue-on-error: true`, with an `if:`, or with `|| true`. This step is the only
     thing that makes an unexplained skipped job red. Require `run` to equal `node scripts/ci-main-reuse.mjs verdict`, no
     `if`, no `continue-on-error`, and the expected `env` (`NEEDS_JSON: ${{ toJSON(needs) }}`, event, ref, repository).
   - `reuse` job outputs not equal to `${{ steps.decide.outputs.* }}` (hardwired `'true'` survives).
   - decide step `env`: `HELIO_CI_REUSE` line removed (the off switch is then dead, because unset means on),
     `CI_RUN_ATTEMPT` hardwired to `'1'` ("Re-run all jobs" no longer forces a full run), `CI_BEFORE` set to `github.sha`
     (R5 and R7 then compare the wrong range). Compare the whole `env` mapping and `run` with the expected one.

### Non-blocking Suggestions
- `.github/actions/e2e-setup/action.yml`, header comments and the two `save-*` input descriptions still say that only
  `e2e` leg 1 saves; add `main-caches` under reuse.
- `design.md`: a blank line separates the R10 row from the D2 table, so it does not render as part of it.
- `replay-final.txt` covers 5 merges with the final R4. That is enough: R4 can only have become stricter.
