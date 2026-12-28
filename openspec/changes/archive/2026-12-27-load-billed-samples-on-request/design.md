## Context

What reads a source today, found by listing every caller of the engine's load and of the billed driver (`fetchInUnit`, `inferSchema`), not by name search in the UI:

| Read | Started by | Asked for? | After this change (billed source) |
|---|---|---|---|
| `GET /data-sources/:id/sample` | `useSourceSamples` on page open, on a new draft root | no | only with `load=true`, sent by the button |
| same | refresh control on the source card | yes | unchanged (sends `load=true`) |
| `GET /pipelines/:id/steps/:sid/preview` | `useStepPreviewFetch`: step selected, step or flag changed, undo; the phone Preview tab and step sheet | no | not sent; the server refuses it |
| same | `useOutputSheetNode`: Output editor opened on a new Output or another node | no | same |
| `POST /pipelines/:id/preview` | `refreshVisibleOutputPreviews` (run, dry run, save), `usePipelineRunStream` onTerminal, `useOutputImmediateActions.create`, `usePipelineStepStructure` aggregate tail, `useOutputSheetNode` | no | same |
| same | MCP `preview_outputs` | by an agent | refused with a text that says what to do |
| `PipelineRunBackfill` | server, in the background, when an Output is created, edited or restored | no | skipped |
| run, dry run, Save & run, schedule, hook, proposal create-and-run | the user, or the owner's schedule | yes | unchanged |
| auto-run after a dataset write or a webhook delivery | `PipelineAutoRunDebounceFirer`. A billed ROOT never auto-runs (`PipelineCostEstimator` denies remote roots), but a joined source is not looked at, so a dataset root joined to BigQuery does run and read | no | denied (D3a) |
| `PipelineProposalAnalyze`: schema of an inline proposal source, `sql` and `rest_api` only | opening a proposal | no | unchanged; a billed kind added there must be decided |
| `POST /sources`, `/sources/infer`, `/test`, `/:id/refresh`, `/:id/preview`; MCP `list_source_objects` | a form or button of the source's owner | yes | unchanged |

Not reads: analyze, node capabilities, expression validation, schema drift, `POST /draft-preview` (it evaluates rows the client sends), saved Output rows and history (stored snapshots), the assistant's tools (`find`, `get_resource` and `propose_*` use stored rows and schemas; `test_connection` does not run a query).

The client already evaluates a pipeline over a cached sample: `usePipelineDraftFrames` walks the steps in the browser and sends only what the browser cannot evaluate to `/draft-preview`, with the rows. Today it does this only while a draft exists.

## Decisions

### D1. One declaration, in the connector metadata

`ConnectorMetadata.billedPerRead: Boolean`, a required parameter without a default, beside `transport`. A new kind does not compile without an answer. `ConnectorRegistry.billedPerRead(kind: String): Boolean` canonicalises the kind; an unknown kind answers `true` (closed). `ConnectorRegistrySpec` holds a table with one row per kind, compared with `ConnectorRegistry.all` in both directions, so a new kind also needs a deliberate line in the test. No other list of these kinds exists, in either language: a guard test asserts that no file under `frontend/src/features/{sources,pipelines}` (tests aside) compares a source type with `"bigquery"`/`"snowflake"` to decide a read; the frontend knows only the flag.

Rejected: reusing `PipelineCostEstimator.RemoteKinds` (it also holds REST, SQL, GCS and S3, which must behave as today), a frontend constant (a second declaration).

Wire: `DataSourceResponse` gets a trait-level `billedPerRead`, derived from its `type`, and the union formatter writes the field only when `true`; other kinds' responses stay byte-identical. `GET /api/connector-types` carries it for every kind.

### D2. "This node reads a billed source"

The unit is the node (a step, or a root for an Output bound to the source), not the pipeline. A node's reads are: the roots its dependency closure starts from, and the `source` secondary input of every ENABLED `join`/`union`/`lookup` step in that closure (`NodeDependencyClosure.closureOf`: parents and lanes; a disabled step passes its input on and reads nothing). A node is billed when one of its reads is of a billed kind. Everything else on the same pipeline keeps today's server previews, with today's freshness, roles and image support.

One server function, `BilledNodeReads`, holds this rule. Today every preview loads all roots, so a node fed only by a CSV would still read a BigQuery root beside it. Therefore: when a pipeline has a billed root that the node does not read, the preview passes only the closure's own roots to the backend. The roots are the closure's, never just the target's, so a lane that crosses roots still works (the hazard `pipeline-step-preview` names). In every other case the full set is passed, as today.

`GET /api/pipelines/:id` and `PATCH /api/pipelines/:id` return `billedSourceIds`: the ids of all billed sources the pipeline uses as a root or a step input, enabled or not. The field is omitted when empty and never on lists. It holds ids only; a source's name is not shown to a grantee today and is not added. PATCH returns it because the client replaces its stored pipeline with that answer. If a stored step config cannot be decoded, the field falls back to the roots; the preview itself fails as today.

The client's billed ids are that list plus the caller's own sources with `billedPerRead` (a source added since the pipeline was read). The client applies the same node rule to its own step tree. A shared fixture of small trees with the expected billed nodes, `shared-test-fixtures/billed-source-editor/nodes.json`, is tested on both sides (lane across roots, joined source, disabled join, tail, root-bound Output).

### D3. The server refuses, so a forgotten path cannot bill

A preview of a billed node answers `409`, code `SOURCE_READ_BILLED`, before any engine call and after the existing access checks (a stranger still gets 404), for every caller. Text for people and agents: "These rows come from a source that bills for every read, so a preview does not read it. Run the pipeline, then read the Output's rows." There is no "do it anyway" parameter: a run already is the explicit request, needs the owner or an editor, and is counted by the run guard. `previewOutputs` without `outputId` fails as a whole when one Output's node is billed, as for any other failing node; the text adds "or preview one Output that does not use it."

`GET /sample` of a billed source without `load=true` answers the same code after its access checks: "This source bills for every read. Ask for the sample to load it." `load` has no effect for other kinds.

`PipelineRunBackfill` skips a billed node and logs at INFO; for another node of a pipeline with a billed root it passes the closure's roots as above. A new Output on a billed node shows the existing "not run yet" state until the next run. The check sits in the backfill, so Output create, update, restore, draft save and patch-set apply are all covered.

Rejected: a client-only rule (one new `dispatch(previewOutput)` would bill again, silently); a server-side sample cache (rows of a user's warehouse kept on the server, invalidation across instances, and it would still need the first explicit request); a rule per pipeline (viewers and image roots would lose rows that cost nothing).

### D3a. No automatic run reads a joined billed source

A dataset write or a webhook delivery starts a run by itself when the cost verdict allows it. The verdict classifies roots by kind and steps by op name only. It now also denies when an enabled `join`, `union` or `lookup` reads a source for which `ConnectorRegistry.billedPerRead` is true, with the existing reason code `remote-fetch` and the step's id. Everything that uses the verdict follows: the write, the debounce firing, webhook arming, and what analyze shows, so the page offers "Run to update" as it does for a billed root. `PipelineCostInputGathering` supplies the kind of each secondary source, read with the internal lookup (only the kind is used, never the name). A secondary that cannot be found gives no reason, as today: the run itself reports it. Other remote kinds as joined sources keep today's behaviour. Runs that a person, a schedule or a hook starts do not use the verdict and are unchanged.

### D4. Who may press the button

The people who may load a sample today (HEL-1648), unchanged: the source's owner, and the owner or an editor of the pipeline. They are also the ones who may run the pipeline, which costs the same. A viewer cannot spend the owner's money: for a billed node they see that the sample is not loaded and that people who can edit the pipeline can load one, and no button. They still see the last run's saved rows in the live Output, and all rows of nodes that are not billed. A viewer's step selection did read the source before; the server now refuses that for everyone, so this is not a new role rule.

### D5. One sample feeds the billed nodes

Billed nodes are shown from samples in the browser, with or without a draft. The parts, each with a test:

- `usePipelineDraftFrames`: `evaluate` = `hasDraft`, or the pipeline has a billed node. The walk and the views run for the saved steps too. Without a draft the `/draft-preview` transport is on only for a caller who can edit, and only when a billed node has all its samples.
- Its `sampleLoading` is true for any root without an entry, and it looks at roots only. It becomes a per-node sample state over the node's reads, secondaries included. In order of precedence: `noSample` (a source that never gets a sample here: an image, or one the caller may not sample), `tooLargeJoin` (an enabled join, union or lookup in the closure reads a source whose captured sample is truncated), `failed` and `loading` (a request failed, is running or is about to be sent, and no sample is held: rows already held stay visible during a refresh or re-capture), `waiting` (a billed source nobody asked for), `ready`. `noSample` for access reasons follows the caller's sample access (`sampleAccessOf`), not the role alone: a viewer who owns the source may load it. A node without billed reads keeps today's rules, so nothing waits for a source nobody captures. The free sources are captured first and by themselves, so `tooLargeJoin` from a free source is known before any button is offered; while they load the state is `loading`, and no button shows. `sampleTruncated` keeps meaning that a ROOT sample is truncated.
- `tooLargeJoin`: a join over the first 1,000 rows of the joined source would drop matches, so both evaluators refuse it (`combine.ts`, `DraftPreviewPlanner`), and this change keeps that. Such a node and everything after it show the last run (live Output) or a calm text (step table, editor), and no button. Steps before the join show their rows.
- Views: `DraftStepView` gets the status `waiting` (no message, no rows) and `mapStepView` gives it to a node in that state instead of `error`; `noSample` and `tooLargeJoin` become `notPreviewed`; `failed` becomes `waiting` too, because D7 shows the failure and its button in one place; `notPreviewed` carries its reason (`ai`, `tooLargeJoin`, other), and each consumer prints the text of the reason, never "(AI step)" for another one. `SpineStepRow` draws `waiting` in a draft like a row without a count, not as an error. `previewErrorFor` without a draft answers only for a billed node with status `error`. The view tracker resets when a draft ends (`hasDraft` goes false), not only when the walk is null.
- `StepPreviewTable`: for a billed node the saved-preview fetch is inactive and the evaluated view is shown. Header word "sample", never "live" (DESIGN.md §11 keeps that for a draft). It gets `columnOrder` too, which `previewDraftFor` gives only in a draft today. The changed-row flash and "saved -> draft" counts stay tied to `hasDraft`. A node that is not billed fetches as today.
- `useLiveSampleState`: a source that the caller owns and that has no entry counts as loading for ever. It becomes the same per-node state, so `waiting` shows the saved rows and the button, and an Output fed only by a CSV is not held up.
- `liveOutputSource`: for a billed node without a draft it uses the evaluated view (server-evaluated steps have no `baseFrame`), with the caption "Rendered from the saved pipeline over the cached sample." and no "live" or draft caption.
- Output editor: `useOutputSheetNode` and `PipelineDetailDialogs` use one `draft` object for "read these frames" and "save as a draft entry". The frames become a separate input, looked up by the Output's own `rootId` for a root-bound Output (today `draftNodeFrame` gets `roots[0]`, which is wrong with two roots). A truncated sample shows the live Output's sample note. Without a draft the sheet reads them for a billed node, keeps the saved capabilities, and Save still writes at once.
- `previewOutput` and `previewUnsavedOutputStep` get a thunk `condition` that stops them for a billed node: one gate for all dispatch sites. If the 409 arrives anyway (someone else added the source meanwhile), the client reads the pipeline once more, which brings the id.
- A 409 to an automatic sample request sets the entry to `waiting`, not to failed, and marks the source as billed.
- Messages that are written for a draft ("runs on Save & run", "Too large to preview before saving", "It will retry on your next change") get a wording without a draft. An AI step is not evaluated, as in a draft.
- Samples: on a pipeline with a billed node, the sources those nodes read are captured, secondaries included (the sample endpoint already allows them). Billed ones wait for the button.

A viewer and `noSample`: a billed source the viewer may not sample keeps the node `waiting`, with the explanation and no button (D4, D7); only a free source that cannot be sampled, or an image, makes a node `noSample`.

A pipeline without a billed source takes none of these branches.

### D6. When a loaded sample is still correct

A sample is the source's own rows before any step, so every step edit, reorder, undo, save and Output change can reuse it.

Billed source: the query of a source cannot change. `SourceConfigEditService` refuses a config edit for BigQuery, and for Snowflake on its branch; another query is another source with another id, and so another sample. A rename or a schema refresh changes nothing in the rows, so it must not throw away a paid read. A test asserts that every kind with `billedPerRead` refuses a config edit; its failure text says that an editable billed kind must drop its samples on edit. The rows in the warehouse can change at any time: the age and a refresh button are shown wherever its rows are used (D7), as for every live source today.

Other sources that a billed node reads (a dataset joined to BigQuery): today such a step is read on the server and shows current rows. So the samples of the sources that a billed node reads and that are not billed are captured again by themselves each time the page opens, and the earlier rows stay until the answer arrives. A source that no billed node reads is not touched. Within one visit the refresh control is there (D7). Pipelines without a billed source keep today's capture-once rule.

Reload and sign-out start empty.

### D7. What the user sees

`SampleNotLoaded`, one component on the shared `EmptyState` and button recipes:

| Place | Shown when | Text and action |
|---|---|---|
| Source card (spine, phone) | the root is billed and has no sample | label "Sample not loaded", button |
| "Rows after step N" (desktop, phone Preview tab, phone step sheet) | the node's state is `waiting` | title "Sample not loaded"; "<name> bills for every read, so Helio reads it only when you ask. One sample is used for every step."; for an AI step, or a step after one, also "This step's own rows are shown only after a run."; when the billed source is a joined one, also "If it has more than 1,000 rows, this step's rows are shown only after a run."; button |
| same | the state is `tooLargeJoin` | "<name> has more than 1,000 rows, so rows joined with it are shown only after a run." No button |
| "Rows after step N", under its header | the node is billed and reads a joined source | one line per joined source with the existing sample label (`SourceSampleLabel`: age, refresh button, "Sample unavailable" with refresh when its capture failed), prefixed with the source's name. Only root sources have a card, so this is the only place for it |
| Live Output | the Output's node is `waiting` | the last run's saved rows with their caption, plus one line and the button |
| Output editor preview | the node is `waiting` | the empty state with the button |

Button: "Read a sample of <name>"; with several missing for that place "Read samples of <n> sources", one request each. The name wraps. It is a root's name or the caller's own source's, else "Read a sample of the joined source". It is a real `<button>` and its accessible name is its text. While loading it is disabled and says "Reading <name>…". A failure shows the server's curated message in the same place with the button again; nothing retries by itself. When the button disappears, focus moves to the region's heading. For a billed node whose Output no run has ever saved rows for (`materialized: false` on the rows read it already makes), the live Output says "No saved data yet" in place of an empty table and the "last run" caption, and a failed load is shown in every place but announced as an alert only by the button that was pressed. A viewer gets the text of D4 and no button. A viewer who owns the source may load it; steps that only the server can evaluate then show the calm "after a run" text, because `/draft-preview` needs an editor.

The name in every text, label and accessible name is "the joined source" when the caller cannot see the source. A joined source that was not loaded yet reads "Sample not loaded", not "Sample unavailable".

A billed node that also needs a source that has no sample at all (an image) says calmly, not as an alert, that its rows are shown after a run.

### D8. Proof

1. Shared fixture `shared-test-fixtures/billed-source-editor/requests.json`, two lists of method and path templates: `sent`, all `/api/pipelines/**`, `/api/outputs/**` and `/api/data-sources/**` requests the editor may send for a billed pipeline; and `refused`, the source-reading requests today's editor sends: step preview, Output preview with and without `outputId`, sample without `load`.
2. Backend, `BilledSourceEditorReadsSpec`: the real route tree, a BigQuery source on the loopback stub (port 0) as a root and as a joined source, an Output, one succeeded run. It counts the reads the stub got, per request. On old code the red run shows each `refused` request and the Output create with its own count (at least 1 each). On new code each is 409 with 0 reads, all of `sent` give 0, one `load=true` sample gives exactly 1, and the sequence again gives 0 more. Mutations: removing the 409 from each route, and the backfill skip, turns its own line red.
3. e2e (Vite dev server, StrictMode on, real backend): open, select steps, edit, undo, save, add an Output, open the Output editor. The source is a seeded row whose credential does not exist, so even old code cannot reach Google; the test answers the `sample` route. The browser sends only from `sent`, and no sample request until the button, then exactly one. It also covers a rename. One more check runs at 390 px, where the offer has least room: a long source name does not widen it, and one press loads. Themes and the other widths are looked at in review, not kept as tests (owner test rules, 2026-12-27: at most 45 s of new browser time per ticket).
4. Control: a REST pipeline in the backend spec, and a CSV pipeline in jest (`PipelineDetailPage.billedSource.test.tsx`, the real page under StrictMode over `billedPipelineFakeApi`), give the request counts measured on main. The jest walk opens, selects steps, opens the Output editor, renames, saves and runs, undoes and adds an Output. The CSV control was first a second browser walk; nothing it counted needs a browser.
5. Red first: 2 and 3 run against unchanged code and the raw output is committed.

## Risks / Trade-offs

- [Previews are over the first 1,000 rows of the root, not the full read] → the same limit and note as every draft today.
- [A joined source of more than 1,000 rows has no preview for steps from the join on; today's server preview had one] → accepted: showing it would need the full, billed read. A paid read of a joined source can therefore end without joined rows; the offer says so before the button is pressed, and the steps before the join do show rows.
- [A new Output on a billed node shows no rows on a dashboard until the next run] → the "not run yet" state exists and says so; accepted, because the alternative bills without a request.
- [Opening a billed pipeline with a loaded sample can send `/draft-preview` without a draft, with up to 1,000 rows] → its own limiter and size caps apply; documented in `docs/live-draft-preview.md`.
- [The node rule exists on both sides] → the shared `nodes.json`, and the server's answer wins.
- [An editor and an owner each load their own sample] → at most one read per person and page load.
- [Open PRs touch `LiveOutputColumn`, `PipelineRunBackfill`, `PipelineProtocol`, `ConnectorRegistry`] → merge main once before the final gates. Twitch (HEL-2257) adds a kind and will not compile until it answers D1: `false`.

## Gate-Chain Implications Checklist

This change does not touch `.husky/**` or a script the hook runs. If execution finds that it must, stop and answer: **What does it execute?** / **What environment does it inherit, and from where?** / **Does it write anything outside its own sandbox?** / **Does it behave differently from a linked worktree than from a main checkout?** / **What happens on its first run?**

## Migration Plan

No migration. Both flags are off in production. An older MCP server gets the 409 text. Rollback is a revert.
