## Evaluation Report — EVAL_CYCLES=1 (evaluation-5.md)

Reviewed: 2a347a3fe676b795d831ecc9aa8363721afdacf7, the diff b4d9fc455..2a347a3fe on top of evaluation 4.

The changes themselves are right. While checking for timing I found one older HEL-2288 test that runs into its 5 s limit on a
slower machine. I missed it in evaluation 4. The fix is a timeout in two test files.

### Phase 1: Spec Review — PASS

Issues: none.

- The diff holds my three notes, my report and nothing else. The only Scala changes are two comments.
- The texts are true: runs read under 30 s, and a step or Output preview is refused. The words were also wrong in
  `ApiRoutesPipelineWiring.scala`, and that is fixed too. No other text names a step preview as a Snowflake read.
- HEL-2288's design now lists what the jest walk covers, and it matches the test.

### Phase 2: Code Review — FAIL

Issues: change request 1.

**Records.** All seven records at this head match their logs: the two billed jest files (28 passed), lint, types, format, both
OpenSpec checks and the Snowflake backend specs (106 passed).

**The new expectations can fail.**

| Expectation | Red run |
|---|---|
| Billed Output that no run saved still says why | `mutation-never-saved-note.txt`, the fault I had found |
| Free-source walk | `mutation-free-control.txt` |
| Free-source walk, my own fault: a save no longer refreshes Output previews | red, 2 previews against 3 |

**The longer walk is not timing-dependent.** I ran it on one CPU core shared with busy loops. The counts never changed.

| Busy loops on the core | Walk, limit 30 s |
|---|---|
| 0 | 8.4 s |
| 3 | 9.9 s |
| 7 | 11.4 s |

**Another test in these files is.** "offers the read on a billed source added as a root, and reads nothing"
(`PipelineDetailPage.billedJoin.test.tsx`) has six fixed waits of 700 ms, 4.2 s in all, under jest's default limit of 5 s.

| Busy loops on the core | Result |
|---|---|
| 0 | passed, 4.5 s |
| 1 | passed, 4.8 s |
| 2 | failed, over 5 s; the next two tests in the file then failed too |
| 3 | the same |

A CI runner is slower than this desktop and runs three jest workers, so this test may fail there. Several others in the two
files need 3.3 to 4.2 s under load.

### Phase 3: UI Review — N/A

No product code changed. Evaluation 4 covers the running app.

### Overall: FAIL

### Change Requests

1. In `frontend/src/features/pipelines/ui/PipelineDetailPage.billedJoin.test.tsx` and `PipelineDetailPage.billedSource.test.tsx`,
   set a file-wide limit near the top, for example `jest.setTimeout(30_000);`, with a short reason: each step waits a fixed
   700 ms. The walk's own `30_000` can then go. Rerun only these two files. No other suite is needed.

Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-542/evidence/.concertino/scratch/HEL-542/eval4/` (`join0.json`,
`join2.json`, `join2.txt`, `all3.json`, `t7.json`, `m3.txt`, and the scripts `stress2.sh` and `stress3.sh`).
