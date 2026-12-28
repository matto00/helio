## Evaluation Report — EVAL_CYCLES=1 (evaluation-3.md)

Scope: the merge of `main` (`6c2a8d73f`) in `31ad6d8ad`, and what came after evaluation-2, up to
`b5204b81abb8562dd640c05cb27f70263ad0d0f1`. The change itself passed in evaluation-2.

### Phase 1: Spec Review — PASS

Issues: none.

**Delta spec against main's text.** I compared the requirement "The backend leg count agrees across the workflow" word by
word with main's. Main's six legs and the owner decision of 2026-12-27 are there. The only words missing are the two mentions
of the selftest on the last leg, which this change replaces on purpose. No other text on main speaks of the last leg.

**Planning files.** After evaluation-2 the design's D3 table and `timings.md` were corrected as I had suggested. The claim
that `e2e` ends after `backend` now says it was measured on the old leg counts.

### Phase 2: Code Review — PASS

Issues: none.

**The two conflicts.**

- `ci.yml`: main had only changed the selftest's leg number (4 to 5) and its comment. The step is gone from `backend` and
  stands once, in `backend-compile`. Main's 6 and 17 legs and both `max-parallel` values are there.
- Leg guard's selftest: it keeps this change's cases and takes main's way of reading the leg numbers from the workflow.
  Main's cases on the leg condition have nothing left to test. All 17 of the branch's cases are still there and pass.

**What merged without a conflict.**

- The remerge diff touches three files only: the two above and the delta spec. Everything else is git's own merge.
- For every other code and document file, the branch's patch against main is the same as it was against the old base.
  Three files changed on both sides; the third, `MISTAKES.md`, has both edits.
- No test or script names a removed class or helper. Left are the unused rows in the weight tables and one comment in the
  applied migration V98, which may not be edited. All of it compiles.
- Main rewrote how a webhook body is read (HEL-2271) and added a delete trigger on `outputs` (V174). Both sit under tests
  this change moved. I ran 12 specs on the merged code, moved checks included: 106 of 106 pass.

**When the sbt self-test runs.** I ran the decision script on real trees, with this branch and main's four new commits each as
a pull request.

| Run | Answer |
| --- | --- |
| this branch as a PR | runs: it changes `ci.yml` |
| #1596 as a PR (changes `ci.yml`) | runs |
| #1601, #1603, #1604 as PRs (dependency updates only) | skipped, with the reason in the log |
| push to `main`, full or reusing a PR | runs: `backend-compile` has no condition and no `needs`, and a push always answers yes |

**Gates.** Read, not repeated, all green on this code: `Test/compile`, the sbt guard, `ci-complete` needs, hook parity, main
reuse, e2e shard, needed-script, commit scope, openspec. The merge commit went through the full hook (exit 0; 1431 and
14128 jest tests). There was no record for `check:ci-backend-selftest-leg` and its selftest on the merged code, so I ran
both: green. Full jest suites so far: five, all in commit hooks. Full backend suites: none.

### Phase 3: UI Review — N/A

### Overall: PASS

### Still to do outside this review

- The one full backend suite, on the combined code of the batch with HEL-542 and HEL-2288. This PASS does not replace it.
- The final review of that combined code.

### Non-blocking Suggestions

- The delta spec has a broken line ("The leg" / "count is an owner decision"). Rewrap it.
