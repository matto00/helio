## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed: 4135868df712deb27347567bb7af741c548b26ca against 19936da84d28a37415ca90b67a0a80dc6b58e832.
Groups 6 and 7 of `tasks.md` are open on purpose and were not counted.

### Phase 1: Spec Review — FAIL

Issue: D5/D7 are not met in one state of a billed node (change requests 1 and 2). Everything else matches.

**Can a billed source still be read without a request?** I found no path.
- Server: the only callers of the engine's load are `InProcessExecutionBackend` (from the run executor, `PipelineRunPreview` and `PipelineRunBackfill`) and `SourceSampleService`. Both preview arms, both backfill arms and the sample check first, after access. The BigQuery driver's other callers are the source's own forms and buttons. The cost verdict is the one gate for automatic runs (dataset write, webhook delivery) and now sees joined sources.
- Browser: step preview, Output preview, unsaved-step preview and sample are the only requests that read. Each is gated on the client and refused by the server. The source page has no preview for BigQuery and reads only on a button.
- When the client's billed ids are briefly missing (another pipeline's late answer holds the store), it can send a request; by the code, the server answers 409 and nothing is read. I read this case, I did not run it.

**Is the zero honest?** Yes. The backend count comes from the loopback stub behind the real routes, with a positive control (`load=true` gives 1, a run gives 1), and the red run on old code shows 1 for every refused request, the Output create and the dataset write. The browser count records requests under StrictMode and was red on old code.

**Pipelines without a billed source**
- Requests: same. The CSV walk equals the counts of the red run on old code; I re-ran it. The REST control gives 1 call per request.
- Rows and roles: same. The roots are narrowed only when a billed root exists.
- Texts: a draft step that is not previewed for a reason other than AI no longer says "(AI step)", on the spine row and in the live Output. Also, in a draft, a root-bound Output on the second root now previews its own root instead of the first. D5 orders both.
- One extra cost: `GET`/`PATCH` of one pipeline reads its steps and each used source's row once more.

**Node rule**: same on both sides, through the shared `nodes.json`. Two roots, crossing lane, disabled join and disabled rejoin are covered on the server; two roots also seen in the browser (the CSV step sent one preview and showed its rows, the BigQuery step sent none).

**Constraints C1 to C7**: honoured. Red commits come before the implementation. No migration. No kind list in the frontend.

### Phase 2: Code Review — FAIL

Gates, all run by me in the worktree:

| Gate | Result |
|---|---|
| Backend, changed specs (20 suites) | 180 passed |
| Backend, preview, backfill, draft save, pipeline service, run service, auto-run, webhook, connector specs | 1066 passed |
| Root jest, helio-mcp included | 142 suites, 1428 passed |
| Frontend jest | 1404 suites, 14041 passed |
| lint, typecheck, e2e types, MCP types, format, schema drift, spec structure, OpenSpec hygiene, scala quality, tokens, api-url guard and the other static hook checks I ran | 0 failures |
| `openspec validate --strict` | valid |
| Frontend production build | ok |
| e2e hel2288, 1628, 1631, 1632, 1648 | 34 passed |
| e2e hel1705, 1733, 1582 | 64 passed |

Not run: `sbt testFull` (the orchestrator asked for targeted specs) and the `:selftest` scripts of the commit hook.

File length: no created or grown file is over 400 lines. `PipelineService.scala` is at 399 and will need a split if the merge from main adds two lines.
Comments follow the CONTRIBUTING rule.

Issue: dead field (change request 3).

### Phase 3: UI Review — FAIL

Looked at in the running app, light and dark, 1280 and 390; also 1440, 1100, 768 and 320 in dark (no page overflow at any). The sample route was answered by the test; nothing reached Google.

Good: the not-loaded place, source card, live Output and Output editor match their neighbours; a long name wraps, one-word names too; focus ring visible; Enter loads; focus goes to the region's heading; the button's name is its text; a failed load of the billed source shows the server's message with the button again and is announced once; a viewer gets the explanation, no button, and rows for the CSV step; a free join over 1,000 rows says so with no button. No console errors except the 404 of `GET .../schedule`, which the page makes today, and the failure I injected.

Not seen in the browser: a billed live Output with rows of an earlier run (my fake source cannot complete a run); jest covers it.

Issues: change requests 1 and 2.

### Overall: FAIL

### Change Requests

1. **An owner is told that other people can load the sample, in a sentence with a missing name.** `frontend/src/features/pipelines/state/nodeSample.ts:76-90`.
   Seen: BigQuery root joined to two CSV sources, one sample failed, the other still loading. "Rows after step 2" shows "Sample unavailable. The sample of could not be read. People who can edit this pipeline can load one." The live Output says "Sample unavailable. People who can edit this pipeline can load one." It lasts until the slow source answers. Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2288/evidence/.concertino/scratch/HEL-2288/eval/shots/joins-1-settling.png`, and the line `SETTLING` in `explore2.txt` in the same evidence folder.
   Cause: `state` becomes `failed` while `settling` empties `offer` and sets `canLoad` to false; the consumers read `failed` as "show the offer" and `!canLoad` as "viewer".
   Fix: while `settling`, the state is `loading` (D5: "while they load the state is `loading`, and no button shows"). Add a test: one free source failed, one loading, a billed root not loaded, for an owner: no viewer sentence, no "Sample unavailable".

2. **Retrying a failed free source removes the button and never announces the result.** Same lines, with `frontend/src/features/sources/hooks/useSampleOffer.ts:55-56`.
   Seen: BigQuery root not loaded or loaded, joined CSV failed. Pressing the read button with Enter removes it at once (the grid says "updating"), focus jumps to the heading, and when the CSV fails again the message is back but no element with `role="alert"` holds it. Evidence: the `RETRY` and `ONLY FREE FAILED` lines in `/home/matt/Development/helio/.concertino/runs/HEL-2288/evidence/.concertino/scratch/HEL-2288/eval/explore4.txt`.
   D7 asks for a button that stays, is disabled and says "Reading <name>…", and for an alert by the button that was pressed. The press makes the free source `loading`, which counts as `settling`, so the button unmounts; the new one has another `useId`, so `announcer` never matches.
   Fix: a free source that is being read because the user pressed (its entry has an `announcer`) must not count as settling. Add a test: the press on a free failed source keeps the button with "Reading …" and focus, and a second failure is announced.

3. **Dead field.** `NodeSample.billedMissing` (`nodeSample.ts:30-31, 52`) is written and never read; the only other use is the fixture in `draftStepView.billed.test.ts:32`. Remove it.

### Non-blocking Suggestions

- `PipelineRunPreview.scala` (from `case Right(nodeRoots) =>`) and `PipelineRunBackfill.scala` (same, and the `fold` in the root arm): the body is not indented under its case, so the nesting is hard to see.
- `PipelineCostEstimator.StepInput.readsBilledSource` has a default of `false`. A required parameter would fit D1 better: a new caller could not forget it.
- `SpineStepRow.tsx`: the label ``N${notPreviewedLabel(draft).slice(1)}`` swaps a first letter; two plain strings read better.
- `ConnectorProtocol.scala` and the scaladoc of `ConnectorMetadata`: `requiredFields` lost its alignment.
- `scripts/concertino/stop-servers.sh <worktree> 7720 10627` with `CONCERTINO_STOP_LABELS=backend` also stops the frontend, because it clears both ports. Pass `0` as the dev port to keep it.
