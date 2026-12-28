## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed: 33308f158daaae30c9420a92f056a739a0f851a3, the diff 4135868df..33308f158 on top of evaluation 1.
Groups 6 and 7 of `tasks.md` (merge of main, `twitch`, Snowflake) are open on purpose and were not counted. This verdict does not cover them.

### Phase 1: Spec Review — PASS

Issues: none. The three change requests of `evaluation-1.md` are done, and the states of D5 and D7 now match the design.

### Phase 2: Code Review — PASS

Issues: none.

- `nodeSample.ts`: while a free source is read by the page itself, the node is `loading` and nothing is offered. A free source read because of a press does not count as that, so its button stays. `billedMissing` is gone.
- Backend: apart from white space, the only change is that `StepInput.readsBilledSource` has no default any more. All callers state it.
- The two new jest tests failed on the old code (`red-run/eval1.txt`) and each has its own mutation.
- `e2e/support/hel2288.ts` now holds the Outputs list on the first page load of the CSV walk until the steps and the sample have answered. The expected counts are unchanged. This makes the order fixed, so the control no longer covers a page where the Outputs arrive first. I accept it: the count depended on that order, and no request is hidden.
- No created or grown file is over 400 lines (`PipelineService.scala` is still at 399).

| Gate, run by me at this head | Result |
|---|---|
| Backend: billed specs, cost, auto-run, preview, backfill, connector registry and protocol (64 suites) | 513 passed |
| Root jest, helio-mcp included | 1428 passed |
| Frontend jest | 14043 passed |
| lint, typecheck, e2e types, format, schema drift, scala quality, OpenSpec hygiene, spec structure, tokens, e2e guards | 0 failures |
| `openspec validate --strict` | valid |
| Frontend production build | ok |
| e2e hel2288, hel1631, hel1632 | 30 passed |

Not run again, because this diff cannot affect them: e2e hel1628, 1648, 1705, 1733, 1582 (green in evaluation 1). `sbt testFull` was not run in either round.

### Phase 3: UI Review — PASS

Both failing states checked again in the running app at 1280, dark and light, with a BigQuery root and two joined CSV sources, one slow and one failing. The sample route was answered by the test.

1. One free source failed, the other still loading: "updating" and "Loading the Output…". No viewer sentence, no empty name, no button.
2. Read pressed with Enter: the button stays, says "Reading 2 sources…" and then "Reading bad-csv…", and keeps the focus. The second failure is announced once. A third press that succeeds shows the rows and moves the focus to the heading. BigQuery was asked exactly once in the whole sequence, by the first press.

No uncaught page error. Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2288/evidence/.concertino/scratch/HEL-2288/eval/round2.txt` and `shots/r2-dark-billed-done-free-reading.png` in the same folder.

The other views, widths and roles were checked in evaluation 1; this diff does not change them.

### Overall: PASS

### Non-blocking Suggestions

- While a sample is being read again, the live Output shows "Loading the Output…", "Sample not loaded." and "Reading bad-csv…" together. The middle line could go while the read runs.
