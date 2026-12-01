## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `612457576ac8b1004c559e296b51de25ec6963ca` against the live-resolved base `528cba85f601c4dae83d412a9be462d382d6e7bc` (`resolve-review-base.sh`, exit 0).

### What I verified (with evidence)

- **No production file changed.** `git diff --stat BASE...HEAD` touches only `backend/src/test/**` (2 tightened specs, 5 new split specs, 1 base trait, 1 deleted spec) and `openspec/changes/tighten-insight-ask-prompt-asserts/**`. No `src/main`, schema or frontend path.
- **AC1: both checks assert on parsed structure, not on the whole prompt.**
  - `InsightRendererSpec.scala:40-54,91-95`: the retry prompt is split into the note (the text after the first prompt's own prefix and before `<insight_data>`) and the data block (between the tags). The note is pinned exactly to the `InsightRenderer.noteFor` output (`InsightRenderer.scala:94`). The data block must equal the first prompt's block. The old `include("rejected")` / `include("'999'")` checks are gone.
  - `AskDataServiceSpec.scala:249-264`: `correctionReasons` requires the exact header line `Your answer was rejected for these reasons:` (`AskPrompts.scala:23`) and returns the `- ` bullets. The test pins the bullets to exactly one reason. The old `include("99")` check is gone.
- **AC1 mutation: I reproduced it with my own mutants, which differ from the executor's.**
  - Mutant R: the retry prompt carries `"{}"` in place of `built.pack.serialized` (`InsightRenderer.withinBudget`). Mutant A: `AskPrompts.correction` uses `* ` bullets in place of `- `.
  - With the NEW specs, `testOnly InsightRendererSpec AskDataServiceSpec` gave 32 tests run, 30 passed, **2 FAILED**: "should be accepted on the retry after one rejection..." (`"{[]}" was not equal to "{["citations":...`) and "should retry once with the reasons..." (`Vector() was not equal to Vector("numeral '99' ...")`, `AskDataServiceSpec.scala:263`). The log shows "compiling 2 Scala sources" (a real compile, not a cache hit).
  - With the OLD (base `528cba85f`) versions of the same two specs and the same mutants: 32 run, **32 passed**. So the old includes stay green on both mutants and the new checks catch them.
  - Every mutation was reverted with `git checkout --`, and `git status --short` shows only the untracked `evaluation-*.md`. A post-revert re-run of the two suites passed 32/32.
  - This corroborates the executor's recorded `mut-ask.txt` / `mut-renderer.txt`, which used different mutants.
- **AC2: the split is structural only and no test was lost.**
  - **Line-multiset compare:** I compared every trimmed non-blank line of the base `InsightRenderServiceSpec.scala` with the concatenated new files (5 specs plus the base trait). The only differences are imports, package lines, class/trait headers, scaladoc headers, closing braces, and `private` becoming `protected` on `ec`/`hour`/`wired`/`amountsRead`. No body line was added, removed or changed.
  - **Contiguity:** each of the 5 new specs' class bodies is a verbatim contiguous block of the old file, so in-group test order is preserved. Run 119, Guards 149, QuotaModel 78, CoalescingTick 86, Reads 87 non-blank lines.
  - **Fresh run at HEAD:** the 7 suites gave "Total number of tests run: 69 / Suites: completed 7, aborted 0 / Tests: succeeded 69, failed 0". There were 69 `- should` result lines, and the per-suite headers for all 7 suites were present. This matches the committed counts (37 = 10+7+8+6+6; plus 24 and 8).
  - **Size:** the new files run 110-173 lines, under the ~250 soft budget in CONTRIBUTING.md:24.
  - **Test names:** I diffed `split-tests-before.txt` against `split-tests-after.txt`. Only the suite-name column and the order differ. Every (group, test) name is accounted for.
- **No dangling references.** The only remaining non-archive mention of the old class is `backend/project/test-suite-weights.tsv:542`. `TestShards.lpt` selects suites from the defined tests and gives unknown suites the median weight (`TestShards.scala:65-66`), so a stale row is inert. See the notes below.
- **Constraints.** I did not touch `InsightRefreshGrantRecheckSpec` (it is not in the diff). No UI change, so no servers were started.

### Verdict: CONFIRM

### Non-blocking notes
- `backend/project/test-suite-weights.tsv:542` still lists `InsightRenderServiceSpec` (10.6 s). The 5 new suites fall back to the median weight until the next weight regeneration, so CI shard balance is slightly off. This is harmless and gets fixed by the next `gen-test-suite-weights.py` run.
- The renderer note is pinned to the full production sentence, so any wording change to `noteFor` will fail this test. That is intended (it is what makes the check failable), but it is a coupling to be aware of.
