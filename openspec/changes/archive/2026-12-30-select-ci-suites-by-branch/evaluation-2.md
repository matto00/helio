## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed commit: `da835fd2c93173c35f49b987d358e0f32ca86dbb` (fixes in `444c953f4`, then `main` merged), base
`3cdbbe15c66bdc281039674f793737d2921179a6`. I read the fix commit in full and the merge for its effect on this change. The
six answers in `evaluation-1.md` still hold, except where noted below.

### Phase 1: Spec Review — PASS

Issues: none that block. Still open as agreed: the `CLAUDE.md` edit, the real Playwright check of a chosen part, the
two-week numbers, and everything that needs a run on GitHub.

### Phase 2: Code Review — PASS

Issues: none that block.

**The four change requests: all fixed.**

1. `mutations.mjs` has 385 lines and `mutations-2.mjs` 198. No rule was lost in the move: 88 of 88 are shown red (86 before,
   plus two new ones).
2. A new R9 case has a `frontend` branch whose run left out the backend, and one file moved out of `backend/`. With
   `previous_filename` taken out it goes red ("answered reuse"). The old case has a true title now.
3. `docs/dependency-management.md` says that patch and minor updates merge without a browser test, and where a fault is
   found later.
4. `docs/ci-suites.md` says that the labels must exist and gives the command, also for a new area.

**Whole-job `continue-on-error`:** now refused for every job in `ci.yml` and in `e2e-slow.yml`. I set it on `frontend`,
which has no case of its own, and the selftest went red.

**`docs-checks`:** a removed check is found now, through a fixed list of its commands.

**`.ts` and `.tsx` under `docs/` or `backend/`:** they select both suites. The rule stands before the documentation rule, so
such a file also makes a `docs/` branch red, as any other code file does. `openspec/` stays documentation, which matches
what the jest test leaves out. No such file is tracked today, so no existing pull request changes. Without the rule its
two cases go red.

**The merge of `main` (HEL-2321).** It touches no CI file, no `scripts/` file and nothing under `e2e/`. The path map still
matches what the merged tests read (drift selftest green), and the area list is still complete.

**Gates, run by me on this commit, all green:** `lint`, `format`, root jest (1451 passed), `selftest:ci-select` 178/178,
`selftest:ci-main-reuse` 248/248 and its mutation mode 11/11, `selftest:nightly` 137/137 and its mutation mode 88/88,
`check:e2e-shard:selftest` 36, `check:ci-complete-needs` and its selftest, `check:ci-sbt-guard:selftest`,
`check:precommit-ci-parity`, `check:e2e-areas` (364 files), `check:ci-checkout-stall`, `check:openspec`,
`check:spec-structure`, `check:test-rules`. This change edits no `frontend/**` or `backend/**` file, so I ran neither suite.
The logs in `evidence/final/` are from before the fixes and the merge.

My three breaks were applied as one patch and undone; the tree was clean afterwards. No call was refused in this round.

### Phase 3: UI Review — N/A

This change edits no product code.

### Overall: PASS

### Non-blocking Suggestions

1. The new `.ts` rule is in the map only. `docs/ci-suites.md` still says that `docs/` adds nothing and names just two
   exceptions, and design D3 has no row for it. One sentence in each would do. `select` names the refused file, so nobody
   gets stuck.
2. Three re-wrapped paragraphs now hold a very short line (`CONTRIBUTING.md` "judges only what a change adds or",
   `docs/backend-image.md`, `docs/ci-main-reuse.md`). Cosmetic.

For the pull request text: create the 15 `browser:<area>` labels after the merge.
