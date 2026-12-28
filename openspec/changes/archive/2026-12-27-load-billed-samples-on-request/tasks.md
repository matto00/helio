## Standing Constraints

- [C1] Red first: commit the failing runs (raw runner output, `.txt`, under `red-run/`) before any implementation code.
- [C2] Each new test is shown to fail by a named mutation of the line it guards, or is labelled a guard.
- [C3] `billedPerRead` in the connector metadata is the only place that names which kinds are billed. No list of kinds elsewhere, frontend included.
- [C4] No real BigQuery, Google or Snowflake call from any test, probe or dev server. Fakes bind port 0 on loopback.
- [C5] A pipeline without a billed source sends exactly the requests it sends on main, proven by a count.
- [C6] No migration, no new role rule, no change to a run that a person, schedule or hook starts. The one change to run admission is D3a.
- [C7] The driver brief `.concertino/scratch/driver/prompts/p2288.txt` (main checkout) binds every role. No file this change creates or grows passes 400 lines.

## 1. Red run

- [x] 1.1 `requests.json` (lists `sent` and `refused`) and `BilledSourceEditorReadsSpec` (D8.1, D8.2), run against unchanged backend code: each `refused` request, the Output create, and a dataset write on a pipeline joined to BigQuery shows its own count. Output committed.
- [x] 1.2 e2e `hel2288-billed-samples-on-request` (D8.3): request count on open, rename and edit, StrictMode on, run against unchanged code, output committed. The CSV walk's counts on unchanged code are recorded in the spec as its expected values. (That control is now a jest count, see 5.1.)

## 2. Backend

- [x] 2.1 `ConnectorMetadata.billedPerRead` on every entry, `ConnectorRegistry.billedPerRead`, registry spec table, connector-types response and schema (D1).
- [x] 2.2 `DataSourceResponse.billedPerRead` written only when true; schema (D1).
- [x] 2.3 `BilledNodeReads` (node rule, closure roots) with `nodes.json`; `billedSourceIds` on GET and PATCH of one pipeline; schema (D2).
- [x] 2.4 `SOURCE_READ_BILLED` refusal in `previewStep`/`previewOutputs`, after access, before the engine; closure roots only when a billed root is not read; error schema (D2, D3).
- [x] 2.5 Sample: `load=true` (D3).
- [x] 2.6 Backfill: skip a billed node, closure roots otherwise (D3).
- [x] 2.6a Cost verdict: joined billed source denied (D3a). The reason text names the step, not the source's name or id. The batched analyze reads carry no verdict and get none.
- [x] 2.7 Specs: refusal order (stranger 404, owner, editor and viewer 409); CSV root beside a billed root answers 200 with no billed read, also for a viewer and for an image root; a lane across two roots, one billed; a disabled rejoin whose lane starts at a billed root (counts as billed); the truncation notice names the narrowed first root; billed secondary, enabled and disabled; root-bound Outputs of both roots; undecodable step config on the detail read; auto-run denied for every billed kind as a root and as a joined source, counted on the stub after the debounce has fired (dataset root, webhook root), with a CSV join that still auto-runs; all backfill entry points; every billed kind refuses a config edit (D6).

## 3. Frontend

- [x] 3.1 Types, the billed ids and the node rule against `nodes.json` (D2), in one hook.
- [x] 3.2 Sample store: billed sources wait for a request, `load=true`, a 409 to an automatic request becomes `waiting`, secondaries of billed nodes, re-capture of the other samples on page open (D5, D6).
- [x] 3.3 Per-node sample state used by `usePipelineDraftFrames` and `useLiveSampleState`; `tooLargeJoin`, `waiting` view status, reasons on `notPreviewed`, tracker reset at the end of a draft, `previewErrorFor`, `SpineStepRow`; `evaluate`; transport conditions (D5). Split a file before it passes 400 lines (`StepPreviewTable.tsx` has 337, `usePipelineDraftFrames.ts` 279).
- [x] 3.4 Step table, `liveOutputSource`, Output editor with frames separate from the draft and by the Output's own root (D5).
- [x] 3.5 Thunk conditions for the previews and the one re-read of the pipeline on `SOURCE_READ_BILLED` (D5).
- [x] 3.6 `SampleNotLoaded` and its places, the joined-source sample line, texts without draft wording, focus, viewer text (D7). Checked against the running app in both themes at 1280 and 390 px, by keyboard and accessible name.
- [x] 3.7 Guard test: no source-kind comparison decides a read (D1).
- [x] 3.8 Jest, one test per point of D5 plus: one press sends one request per source under StrictMode; draft that adds a billed root or join; failure and retry; rename keeps the billed ids and the sample; joined dataset is re-captured on page open; an Output fed by a CSV is not held up by a waiting BigQuery root; editor Save without a draft still writes at once; a root-bound Output of the second root in the editor; join with a truncated source in both directions, with no button when a free source blocks; joined-source label: age, refresh, failed capture; Discard drops the draft's last good rows; a running or failed refresh keeps the rows already held; an image source beside a billed one (`noSample`, no button); no editor error and no red spine row while a sample is not loaded; viewer.

## 4. MCP and docs

- [x] 4.1 `preview_outputs` and `list_source_objects` descriptions; a test that the 409 text reaches the agent; the assistant's tools checked and pinned (no source read).
- [x] 4.2 `.claude/skills/helio-api-contract/SKILL.md`, `docs/live-draft-preview.md`, `docs/feature-flags.md` if it lists launch conditions for the two flags.

## 5. End to end

- [x] 5.1 The e2e of 1.2 green, with the loaded-sample reuse walk, both themes and both widths, and the CSV control. Then cut to the 45 s browser limit: the walk and one check at 390 px stay; themes and the other widths are a review look; the CSV control moved to jest (measured on main there too, and red on a mutation).

## 6. First merge from main

- [x] 6.0 `billedPerRead = false` for `twitch` (HEL-2257) and any other new kind, with its registry spec line.

## 7. Snowflake (only after HEL-542 is on main)

HEL-542 and this change land in one pull request, so this was done on HEL-542's branch after merging main and this change into it.

- [x] 7.1 Merge main; `billedPerRead = true` for `snowflake`; registry spec line; one Snowflake case in `BilledSourceEditorReadsSpec` on its stub.
