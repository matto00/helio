## Context

`ToolCallIndicator.tsx` (104 lines at 8480421cd) renders a `tool_use` as `{verb}: {name}({compactInput(input)})`
(line 82) with a toggle labelled by `summarizeResult()` (an array count, else 80 raw characters).
`ActiveConversationPanel.tsx` (285 lines) walks the transcript: `text` → `MessageTurn` (HEL-2040 markdown), each
`tool_use` → a sibling `ToolCallIndicator` paired via `buildToolResultsById` (~35-48), anything else → `null`. The
HEL-2038 recovery poll yields the same transcript shape, so one renderer serves both paths.

Tools the assistant can call (backend `AssistantToolExecutor.scala:113-119`, spec "A bounded 7-tool conversational
loop"): `find`, `get_resource`, `test_connection`, `propose_dashboard`, `propose_pipeline`, `propose_combined`,
`propose_patch_set`, plus Anthropic's server-side `web_search`. Result shapes (all compact JSON strings):
- `find` → `[{id, resourceType, name, description}]` (`WorkspaceResourceSummary`), possibly empty.
- `get_resource` → a flat detail with `resourceType` and top-level `name` (dashboard adds `panels[{id,title}]`,
  pipeline adds `outputs[{id,name}]`); a `dataType` (Output) detail may be wrapped as `{detail, panelCapabilities}`,
  so read `parsed.detail ?? parsed`. The input carries only `{id, type}`.
- `test_connection` → `{ok, error?}` (unreachable is `ok:false`); its SQL input carries `host`, `user`, `password`.
- `propose_dashboard|pipeline|combined` → the validated proposal echoed back (`dashboardName`, `panels[]`,
  `pipelineName`, `roots[]`, `steps[]`, `outputs[]`; combined nests `{pipeline, dashboard}`).
- `propose_patch_set` → `{edits:[{index, kind, op, before?, after?, impact[]}], proposalId}`; names from
  `after|before.name|title` (as `patchSets/ui/createSummary.ts` reads them); input has `edits[].target.{kind,id}`.
- Any error (`isError: true`) is plain text, not JSON (incl. the hop-cap "Not executed — …", AssistantService ~139).
- `web_search` IS persisted (`AssistantConversationRepository.scala:200-213`) as `server_tool_use` (`input.query`)
  and `web_search_tool_result` (`toolUseId`, opaque `result`); the client drops both. This change adds both DTO
  variants and renders a `server_tool_use` through the same indicator, paired with its result.

## Decisions

**D1. Shared module at `frontend/src/shared/resourceNames/`** (framework-free TypeScript, no React, no Redux import).
Exports:
- `ResourceKind` (`dashboard | pipeline | output | dataSource | panel | pipelineStep | connector`) and
  `kindFromWire(s)` mapping wire strings (`dataType` → `output`, patch-set target kinds) to it.
- `kindNoun(kind)` ("dashboard", "Output", "data source", ...) and `typePhrase(kind)` ("a dashboard", "an Output").
- `NameIndex` (the one lookup shape, used by every function here): `get(id) → {kind, name?} | undefined` and
  `ids() → Iterable<string>`. `createNameIndex(entries)` builds one from `{id, kind, name?}` entries (first non-empty
  name wins per id; a later entry may add a name to a kind-only entry); `mergeNameIndexes(primary, ...fallbacks)`
  composes them (primary wins). An id with a known kind but no name (e.g. a `pipelineStep` from `get_resource`
  `nodes`) is still an entry, so it labels as its type phrase.
- `entriesFromToolResult(toolName, input, parsedResult)` → entries with kinds recorded per position: `find` hits
  (`resourceType` via `kindFromWire`), `get_resource` details (`parsed.detail ?? parsed`; dashboard `panels[]` →
  `panel` named by `title`, pipeline `outputs[]` → `output`, `nodes[]` → `pipelineStep` unnamed), proposal echoes
  (`panels[].outputId` → `output` unnamed), patch-set input `edits[].target.{id,kind}` paired with result
  `edits[index].after|before.name|title`. Pure data in, entries out: it knows wire shapes, not React.
- `resourceLabel({kind, id}, index)` → `the Sales overview dashboard` when a name resolves, else `typePhrase(kind)`.
  Never returns the id.
- `fieldLabel(key)` (`createdAt` → "Created at", `outputId` → "Output") and `isNoiseField(key)` (ids, `*Id`,
  `createdAt`, `updatedAt`, `lastUpdated`, `ownerId`, `meta`), and `formatScalar(value)` (short plain text; never
  JSON for objects: "3 items" / "an object").
- `looksLikeId(s)`: a UUID; a prefixed id (`^[a-z]{1,8}_[A-Za-z0-9]{4,}$`, e.g. `dt_a1b2c3`); or a 20+ character
  `[A-Za-z0-9-]` token that contains at least one digit. "internationalization" is not an id.
- `redactSecrets(value)` (D3a).
**Store adapter, separate file** `frontend/src/shared/resourceNames/storeNameIndex.ts`: the only file in the folder
that imports the Redux `RootState` type. `selectStoreNameIndex(state)` (memoised with `createSelector`) builds a
`NameIndex` from `state.dashboards.items`, `state.pipelines.items`, `state.sources.items`, `selectAllOutputs`, and
`state.connectors.items` (kind `connector`). The pure core (`index.ts` and its siblings) imports neither React nor
Redux; a jest test asserts that by reading the core files' import lines.
**What HEL-2042 reuses** (recorded in the module header and `frontend/src/shared/README.md`): `NameIndex`,
`createNameIndex`, `mergeNameIndexes`, `entriesFromToolResult` (proposal and patch-set bodies), `resourceLabel`,
`kindNoun`, `kindFromWire` (patch-set target kinds), `fieldLabel`, `isNoiseField`, `formatScalar`, `redactSecrets`,
and `selectStoreNameIndex`. Before/after rendering and the review layouts stay HEL-2042's.

**D2. Tool sentences live in `frontend/src/features/assistant/toolStepSentence.ts`** (assistant-specific, imports D1).
`describeToolStep(toolUse, result, index)` → `{sentence, status: done | failed | cutShort}`. Past tense when a result
exists; failed → "Couldn't …"; cut short → "Started to …". Per tool:
- `find`: `Searched dashboards and pipelines for "revenue" and found 3 matches` (types optional; count from result).
- `get_resource`: `Looked up the Sales overview dashboard` / `Looked up a dashboard`.
- `test_connection`: the input is `{type, config}` only (`AssistantToolExecutor.scala:194-233`; no `sourceId`). REST:
  `Tested the connection to the Weather connector` when `config.connectorId` resolves (connector kind, via the store
  index), else `Tested a REST API connection`; SQL: `Tested a SQL database connection` (host, user and database never
  printed). Outcome `: it works` / `: it failed` from `ok`, read defensively (the SQL result may carry an extra
  TLS-instruction field, `AssistantTlsConsent.withAskInstruction`); an unparseable result gives no outcome clause.
- `propose_dashboard`: `Drafted a proposal for the Orders overview dashboard with 4 panels`.
- `propose_pipeline`: `Drafted a pipeline proposal with 3 steps and 2 Outputs` (named when the body names it).
- `propose_combined`: `Drafted a proposal for a pipeline and the X dashboard with 4 panels`.
- `propose_patch_set`: `Drafted 3 edits to the Sales overview dashboard and the Orders pipeline` (targets named via
  lookup, else counted by kind: "3 edits to 2 panels and an Output").
- `web_search`: `Searched the web for "…"`; a `web_search_tool_result` whose `result` is an error object (not an
  array) → `Couldn't search the web for "…"`.
- unknown tool: `Used the <humanized tool name> tool` (the tool name is not an id; guarded by `looksLikeId`).
Every user-supplied string interpolated (query text, names) passes `looksLikeId` and is dropped to the type phrase if
it is one. Quoted query text is truncated to 60 characters.

**D3. Name sources.** `ActiveConversationPanel` builds one `NameIndex` per transcript (`useMemo`): the step's own
result entries first, then entries from every tool result in the transcript (`entriesFromToolResult`), merged with
`selectStoreNameIndex` (read only, no new fetch: the chat page does not reliably load the slices, so they are a
best-effort fallback) → type phrase. `assistantConversationsSlice.ts` is not touched.

**D3a. Secrets never shown.** The Details input (and result) view passes through `redactSecrets`, whose key set
mirrors the backend's `SecretRedaction.scala:14` exactly (password, passwd, secret, clientsecret, apikey, api_key,
authorization, accesstoken, refreshtoken, token, bearer, privatekey; matched case-insensitively after removing `-`
and `_`), at any depth. In addition, every value under an `auth` object is redacted, and each entry of `headers` or
`queryParams` whose NAME matches the set or contains `key`, `token`, `secret` or `auth` (case-insensitive, e.g.
`X-API-Key`) has its value redacted. Redacted values render as `"***"`. Today's `compactInput()` prints a
`test_connection` SQL password inline in the default view; this change removes that.

**D4. Details toggle.** One `<button type="button">` "Details" with `aria-expanded` and `aria-controls` pointing at a
region holding two labelled `<pre>` blocks: "Input" (pretty-printed JSON) and "Result" (pretty-printed when JSON,
else raw). Shown for cut-short steps too (input only). The region is NOT mounted while collapsed (today's behaviour),
so the default view's DOM holds no input or result text at all. Keyboard: native button (Enter/Space); focus ring
via `:focus-visible`; 44px hit via a sized `::after` expander (DESIGN.md "44px touch floor"), guarded by
`expectTapExpander()` in a jest `ToolCallIndicator.css.test.ts`; row spacing at 390 px is checked so stacked
expanders do not overlap a neighbour's control. The sentence is plain text (not mono); the detail stays mono.
Existing error/cut-short modifiers are kept. The transcript is `role="log"` `aria-live="polite"`; the evaluator
checks that opening Details does not re-announce the whole log.

**D5. Replies name objects: prompt guidance plus a client check.** Backend: `AssistantSystemPrompt` gains a rule
"In replies to the user, refer to dashboards, pipelines, Outputs, panels and data sources by name, never by id"
(spec string assertion). Because a prompt alone is not enforceable, the client also names known ids in the rendered
reply, in the MARKDOWN TREE, never on raw text: a remark plugin `remarkNameKnownIds(index)` in
`features/assistant/ui/` (next to `remarkSoftBreaks`), added to `AssistantMarkdownView`'s plugin list with the
conversation's `NameIndex` passed down from `ActiveConversationPanel` through `MessageTurn`/`AssistantMarkdown`. It
visits only `text` and `inlineCode` nodes: every token-bounded occurrence of an id in `index.ids()` is replaced by its
`resourceLabel` name (or type phrase); an `inlineCode` node whose whole value is a known id becomes a plain `text`
node (so the name is not shown in mono). `code` (fenced), `link.url`, `definition.url` and `image.url` are untouched,
so `[Sales](/dashboards/<id>)` keeps a working href while its visible text is named. Inserted names are text-node
values, so they can never inject markdown syntax. Deterministic and failable: jest proves a known id in prose is
replaced and the same id in a link href is kept; the e2e asserts the id is absent from the reply's visible text.
Persisted text is unchanged (Details and the API still carry raw data). Unknown ids are left as is (no guessing).

**D6. Files stay under ~400 lines.** `ToolCallIndicator.tsx` stays presentational; logic is in D1/D2 modules.
`assistantConversationsSlice.ts` (392) is not grown; the name index is derived in components/selectors.
`ActiveConversationPanel.tsx` (285) gains the web_search branch and index wiring; past ~400 it is split in this PR.

## Risks / Trade-offs

- Naming a quoted id: only ids the index knows; fenced code and URLs untouched. Unloaded slices: names come from
  tool results, else the type phrase. Both accepted.

## Testing

Red first (committed raw output): jest for `shared/resourceNames` (every export; `looksLikeId` incl. the negative
20+ letter word; `redactSecrets` for `password`, `api_key`, an `X-API-Key` header and `auth.value`; the no-React/Redux
import check), `storeNameIndex`, `toolStepSentence` (one case per tool incl. web_search success and error and an
unknown tool, failed and cut-short, each asserting no fixture id in the sentence), `ToolCallIndicator` (sentence
default, Details toggle aria/keyboard, full input and result inside, no password), `ToolCallIndicator.css.test.ts`
(`expectTapExpander`), `remarkNameKnownIds` (prose and whole-inline-code replaced, fenced code and link href kept,
unknown id kept), panel-level wiring (web_search step rendered; a reply's known id named) and the recovery-poll path
rendering identically. Backend: one `AssistantSystemPromptSpec` case. e2e `e2e/hel2041-tool-step-sentences.spec.ts`
with a route-stubbed transcript (pattern of `e2e/support/hel2039-chat-latest.ts`, no model call) at 390 and 1280 px,
light and dark: the default view's visible text has the sentences and none of the fixture ids, Details opens by
keyboard and shows input and result, the reply names a known id while its link href keeps the id.
Mutations (each red, then reverted): (a) drop the transcript name index (names fall back), (b) remove `looksLikeId`
scrubbing, (c) drop `aria-expanded`, (d) unwire `remarkNameKnownIds`, (e) remove `redactSecrets`, (f) make the plugin
also rewrite `link.url` (link-href case red).

## Planner Notes

- Self-approved: module location `shared/resourceNames`, sentence wording above.
- Design gate round 1 (skeptic-design-1.md) confirmed client-side substitution as the "check" (a server check could
  only flag, re-call the model, or rewrite persisted text); CR1-CR7 (markdown tree, `NameIndex`, redaction,
  connector-based `test_connection`, shared store adapter, digit-requiring `looksLikeId`, tests) are addressed above.
