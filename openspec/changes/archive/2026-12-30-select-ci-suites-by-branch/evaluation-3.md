## Evaluation Report — EVAL_CYCLES=1 (evaluation-3.md)

Reviewed commit: `5fa54dbd392a65212626fff2552ee6659e551795`, base `3cdbbe15c66bdc281039674f793737d2921179a6`. I read
everything that changed since `da835fd2c`.

**Short answer to the question asked.** Today neither `onlyProdBuild` nor `quarantine` leaves out a spec that the dev
project would run. But both guess from the text, and both can guess wrong without any red: an ordinary way of writing a
test makes `onlyProdBuild` drop a file that holds a dev test. The comment in the code promises the opposite.

### Phase 1: Spec Review — FAIL

Issues: the design's goal is "every doubt is red, never silently less", and the comment on `onlyProdBuild` says "a doubt
can only run a file, never skip one". Neither holds for the new filter (change request 1).

Everything else from `evaluation-2.md` stands. The two change requests of the final review are fixed: the two helpers no
longer give a part that is always red, and `openspec/config.yaml` points at `CONTRIBUTING.md`. The old branch rule is left
only in `CLAUDE.md`, which waits for the owner.

### Phase 2: Code Review — FAIL

Issues: change request 1.

**What the filters leave out today: right.** Of the 364 spec files, 14 are left out of the full set. Nine match `testIgnore`
in `playwright.config.ts`, exactly the files it names. The other five are `hel1683-regex-main-thread-catastrophic-pattern`,
`hel1683-regex-main-thread-long-cells`, `hel1716-password-reset-csp`, `hel1859-security-headers` and
`hel1859-security-headers-app`. I read every test call in those five: all carry `{ tag: "@prod-build" }`.

**What they can leave out by mistake.** I gave `planPart` made-up specs, edited in the pull request itself. Each holds one
`@prod-build` test and one test without the tag, which the dev project runs. All of these were dropped from the part, and
nothing turned red, because the rest of the area still ran:

| How the untagged test is written | Why it is missed |
| --- | --- |
| `test.fail("d", async () => {})` | the search knows `only`, `skip` and `fixme`, not `fail` |
| `test("d", body);` or `test("d", check("a"));` before a tagged test | with no `=>` or `async` of its own, the search reads on into the next test and finds that test's tag |
| `import { test as it }`, or `const phone = test;` | only calls named `test` are counted; `hel1757-web-fonts-local.spec.ts` already imports `test as base` |
| `{ tag: [...(p ? ["@prod-build"] : [])] }` in a loop | a tag set under a condition counts as certain |

`quarantine` has the same weakness in two rarer forms: a `testIgnore` entry under a condition, and a file name in a comment
at the end of a line. Both count as quarantined. Its glob matching is right.

Output: `/home/matt/Development/helio/.concertino/runs/HEL-2334/evidence/.concertino/scratch/HEL-2334/eval/prod.txt`.

How bad it is: such a spec would be edited in a pull request, `e2e-part` would be green, and the dev test would first run at
night or on the `rc/` pull request. The job log would not name it, because the file never reaches the job. The selftest over
the real tree does not see it either: it checks that a part holds *some* dev test, not that no dev test is missing. No file
is affected today, so this is a trap for the next one, not a fault in current results.

**The other changes are sound.**

- `verdict.mjs`: files or groups without a part are red now, with two cases. That closes the way in which `e2e` could shrink.
- `buildGraph` keeps one graph per tree object. A run reads the tree once, so nothing can be stale.
- Docs: the notes on `@nightly`, quarantine, `@prod-build` and `.ts` files are true. So is the corrected passage on
  auto-merge: the workflow checks the author and uses `--match-head-commit`.

**Gates, run by me on this commit, all green:** `lint`, `format`, root jest (1451 passed), `selftest:ci-select` 187/187,
`selftest:ci-main-reuse` 249/249, `selftest:nightly` 137/137, `check:e2e-shard:selftest` 36, `check:e2e-areas`,
`check:ci-complete-needs`, `check:precommit-ci-parity`, `check:openspec`, `check:spec-structure`, `check:test-rules`.

**Both mutation modes, run by me on this commit:** `selftest:ci-main-reuse -- --mutate` 11 of 11, `selftest:nightly --
--mutate` 88 of 88.

I did not run Playwright or any `e2e-shard.mjs` part.

### Phase 3: UI Review — N/A

This change edits no product code.

### Overall: FAIL

### Change Requests

1. **`scripts/ci-select/areas.mjs`: a part must never silently lose a spec that the dev project may run.**
   - Recommended: stop guessing from the text. Remove `onlyProdBuild` and `quarantine`, and leave the choice to Playwright's
     own list, as before (`choosePart` already sets aside what the dev project does not hold, and names it in the log). Fix
     the always-red case the other way the final review offered: when a changed helper's users include a spec that holds a
     `@prod-build` test, add that spec's area, as for an edited spec. The areas concerned (`pipelines`, `accounts`) hold dev
     tests. It costs some extra browser time when one of those two helpers changes.
   - Or keep the filters and make them certain: every form in the table above, and both `quarantine` forms, must stay in the
     part. That is harder to get right, because new forms can always appear.
   - Either way, add the forms from the table as selftest cases, red first, and keep the check over every real file under
     `e2e/`. With the recommended way, bring the comment, design D6 and the sentence in `docs/ci-suites.md` ("A file that
     holds only such tests is left out of the part") in line.

### Non-blocking Suggestions

- None.
