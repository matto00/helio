## Evaluation Report — EVAL_CYCLES=1 (evaluation-6.md)

Tickets HEL-2281 and HEL-2305, PR #1608. Scope: d69c542d7..b50dc7167 only.
Reviewed HEAD: b50dc71677d8eca39cd75b255dfef5c92c2c8358.

**The merge is git's own.** `git merge-tree` of c06952e7d's two parents gives db4e431e5b03692289d4bee0326dc2db0407c474,
the tree of c06952e7d. `origin/main` is still 7b1a74a06.

### Phase 1: Spec Review — PASS
Issues: none.

- `CONTRIBUTING.md`, the spec (main copy and the change's copy, same text) and design.md D4 now state the three ways to
  pair that the code has: 85% of both versions' lines shared; half shared and 85% of the old lines kept; half shared and
  80% of the title words. All three say a body of three lines or fewer pairs only by the title way.
- No owner number or rule changed. The six rules, `test-rules.json`, `ci.yml`, the hook and root `package.json` are untouched.
  The 0.85, 0.5 and 0.8 limits keep their values.

### Phase 2: Code Review — PASS
Issues: none blocking.

**Checks run here, all exit 0:** `check:test-rules`, its self-test (130 pass), `check:precommit-ci-parity` and its
self-test, `lint`, `format:check`, `check:openspec`, `check:spec-structure`, `check:no-credential-leak`,
`check:repo-integrity`. Not run, by instruction: `sbt compile`. Jest and the browser suite were not run either.

**My probes of `editedFrom`** (different titles in every case):

| Case | Result |
| --- | --- |
| 24 lines kept, 15 added (hel2288) | pairs, 76% alike |
| 4 lines inside a test of 12 (exactly three times) | pairs, 50% alike |
| 4 lines inside a test of 13 | no pair |
| 5 lines inside a test of 60 (the abuse case) | no pair |
| 3-line test kept, 2 lines added | no pair |
| 7 lines, 6 kept, 6 added | pairs, 86% kept, 63% alike |
| 6 lines, 5 kept, 4 added | no pair |
| 20 lines cut to 10 | no pair |
| 4 equal lines, 1 left | no pair |

The sixth case is a dropped line in an extended test. `CONTRIBUTING.md` already lists that limit ("one assertion changed
or dropped"), and the pair is printed.

**The new self-test cases fail for the right reason.** In a scratch copy, removing the `lines >= 0.5` limit fails only
the "over three times its size" case. Removing the new condition fails only the "extended and retitled" case.

**No removal was silently excused.** I replayed the same 62 commits with the check at HEAD. The 142 findings and the 27
"paired as one test" notes match `replay-extended-after.txt`, so the added limit changed nothing there. Against the old
check, two pairs are new, and both are printed:

- **0ad269da6, hel2288:** correct, an extension. The finding that stays, the removed bottom-clearance jest test, is right.
- **c150c80cd, FirstRunStoredRootReadsSpec, "with room" to "without room":** my judgement is that the pair is correct.
  - The old test asserted two things: the answer is 201, and the stored list was read projected at least once. The new
    test keeps both, and every other line, and runs them with the pool held almost full.
  - That is the harder condition. HEL-2239 made this read take no claim, so the code no longer depends on room in the
    pool. I see no fault the old test caught that the new one would miss.
  - "Under its claim" in the old title was never asserted.
  - The other removed test in that file, the busy refusal, is still reported. That was the removal that needed an answer.
  - The note prints both titles, and "with room" against "without room" is easy to see there.

### Phase 3: UI Review — N/A
No servers, by instruction. The range changes no UI source; it only brings main's react-redux bump, which CI tests.

### Overall: PASS

### Non-blocking Suggestions

1. **MINOR, `scripts/check-test-rules-selftest/edited.cases.mjs:53`:** the comment says "under half of the two bodies are
   shared once enough is added". The case below it shares 71%, and under half would not pair. It should say "under 85%".
