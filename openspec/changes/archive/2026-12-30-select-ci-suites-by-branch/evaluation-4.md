## Evaluation Report — EVAL_CYCLES=2 (evaluation-4.md)

Reviewed commit: `7db53442ee2eefef009071afdad10d9299aa4f22`, base `3cdbbe15c66bdc281039674f793737d2921179a6`. I read
everything that changed since `5fa54dbd3`. What `evaluation-1.md` to `evaluation-3.md` found sound has not changed.

### Phase 1: Spec Review — PASS

Issues: none that block. Design D6 and `docs/ci-suites.md` describe the planner as it is now. Still open as agreed: the
`CLAUDE.md` edit, the real Playwright check of a chosen part, the two-week numbers, and everything that needs a run on
GitHub.

### Phase 2: Code Review — PASS

Issues: none.

**The change request: fixed, in the recommended way.**

- `onlyProdBuild` and `quarantine` are gone from `scripts/ci-select/areas.mjs`. A chosen spec is never left out any more;
  Playwright's own list decides which of its tests run.
- My made-up specs from the last round are all kept now: `test.fail`, a named callback, a callback from a factory, `test`
  imported as `it`, an alias, and a conditional tag, each also with a conditional `testIgnore` entry.
- I planned a change to every file under `e2e/` and to the config, one at a time (599 files). No changed spec is missing
  from its own part.
- The case that was always red is fixed. `cspViolations.ts` now brings `accounts` (22 files, 1 group) and
  `hel1683-regex-main-thread.ts` brings `pipelines` (28 files, 2 groups), each with `prod_build`.
- A new wrong red is not in sight: for each of those 599 changes and for each of the 15 area labels, the part holds at
  least as many files with a sure dev test as it has groups. So no group should come up empty. This is worked out from
  the files; the check against real Playwright stays parked.
- The new selftest cases were red first (8 failures in `evidence/red-selftest-eval3-part-forms.txt`). The case that plans
  every file under `e2e/` is kept, and a new one holds that every area has a spec with a sure dev test. The quarantine list
  written in the selftest is compared with the config, so it cannot go stale.

**The selftests in a nested worktree: sound.** Packages are now looked up from the repository's `package.json` with Node's
own rules, so a worktree without packages takes those of the checkout around it. In this worktree they still come from its
own `node_modules`. Playwright starts through its command file with the same arguments. What the cases check is unchanged,
and both mutation modes still catch every rule. I cite the executor's run in a nested worktree
(`evidence/selftests-from-nested-worktree.txt`) and did not repeat it. It was made on `fadd2088d`; the only later commit
adds that file.

**Both mutation modes, run by me on this commit:** `selftest:ci-main-reuse -- --mutate` 11 of 11,
`selftest:nightly -- --mutate` 88 of 88.

**Gates, run by me on this commit, all green:** `lint`, `format`, root jest (1451 passed), `selftest:ci-select` 188/188,
`selftest:ci-main-reuse` 249/249, `selftest:nightly` 137/137, `check:e2e-shard:selftest` 36, `check:e2e-areas`,
`check:ci-complete-needs`, `check:precommit-ci-parity`, `check:openspec`, `check:spec-structure`, `check:test-rules`. This
change edits no `frontend/**` or `backend/**` file, so I ran neither suite. I ran no `e2e-shard.mjs` part.

### Phase 3: UI Review — N/A

This change edits no product code.

### Overall: PASS

### Non-blocking Suggestions

- None. For the pull request text, two steps after the merge: create the 15 `browser:<area>` labels, and watch the first
  pull request that runs `e2e-part`, because this one does not run that job.
