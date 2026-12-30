## Evaluation Report — EVAL_CYCLES=2 (evaluation-5.md)

Reviewed commit: `cb1345a035482051e191d0948680da07c1c1222c`, base `a7b51de65f8130ca24cbd6ad9ef8124a9aba1b3a` (the current
`main`, which the branch contains). I read everything that changed since my pass on `7db53442e`.

### Phase 1: Spec Review — PASS

Issues: none.

- **`CLAUDE.md` agrees with `CONTRIBUTING.md` and the code.** Both tables name the same six forms and suites. I gave the
  code one branch of each form, and it answers with the suites the table names. The `full-test` line, the label name and
  the pointer to the full rule are right. The branch rule now in `concertino.config.json` (from `main`) says the same.
- The old rule is gone from every file that agents read as a rule. It is left only as a quotation in the ticket and in a
  review report.
- `changed-files.md` names exactly the paths of the diff, the change folder aside (compared by script).
- Task 4.1 is ticked, and it is true. Still open: the two-week numbers, and everything that needs a run on GitHub.

### Phase 2: Code Review — PASS

Issues: none.

**The merge of `main` breaks nothing here.**

- It adds the helper `e2e/support/chartReady.ts` and no spec file, so `e2e/areas.tsv` is still complete (364 files). The
  planner sees the new helper: a change to it selects the 13 spec files that use it.
- `jest.config.cjs` now anchors three ignored folders at the repository root. Root jest still runs 144 suites, and
  `check:jest-shards` finds every suite in exactly one shard. The file selects frontend and backend, like all root
  configuration.
- The path map still matches what the tests read (drift selftest green).

**`e2e-shard.mjs plan` reads `E2E_PART_FILES`.** It uses the same function as `run`, so both shard the same list and refuse
the same bad ones. Without the variable `plan` works as before. The new case was red first, and it cannot start Playwright.
The docs describe the command correctly.

**The evidence shows what it claims.** `evidence/part-against-playwright.txt` covers four areas, the two helpers that once
gave a red pull request, and one refusal. I ran the same comparison myself with `plan`, which starts no server and no test,
for **all 15 areas**, both helpers, the new `chartReady.ts` and one edited spec:

- Every run ended with exit 0, with as many groups as `select` had planned, and none of them empty.
- Every chosen file was either in exactly one group or named as not run.
- The files not run are 12 in all: seven quarantined ones and the five that hold only `@prod-build` tests. No other file
  was lost.
- The helpers bring 19 files (`accounts`) and 23 files (`pipelines`) that Playwright runs.

So the planner and Playwright agree on this tree. What is still unproven is the `e2e-part` job itself on GitHub. Output:
`/home/matt/Development/helio/.concertino/runs/HEL-2334/evidence/.concertino/scratch/HEL-2334/eval/areas-real.txt`.

**Gates, run by me on this commit, all green:** `lint`, `format`, root jest (1451 passed), `selftest:ci-select` 188/188,
`selftest:ci-main-reuse` 249/249, `selftest:nightly` 137/137, `check:e2e-shard:selftest` 37, `check:e2e-areas`,
`check:e2e-types`, `check:ci-complete-needs` and its selftest, `check:ci-sbt-guard:selftest`,
`check:precommit-ci-parity`, `check:jest-shards` and its selftest, `check:openspec`, `check:spec-structure`,
`check:test-rules`. I did not repeat the two mutation modes: none of the scripts or workflows they cover has changed since
I ran them on `7db53442e` (11 of 11, 88 of 88). This change edits no `frontend/**` or `backend/**` file, so I ran neither
suite.

### Phase 3: UI Review — N/A

This change edits no product code.

### Overall: PASS

### Non-blocking Suggestions

- None. For the pull request text, after the merge: create the 15 `browser:<area>` labels, and watch the first pull request
  that runs `e2e-part`.
