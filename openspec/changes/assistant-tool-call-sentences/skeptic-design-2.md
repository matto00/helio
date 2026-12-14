## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 8480421cd8fd8b3eb9081feb36b15d609da053ae. The planning artifacts are uncommitted. I read `ticket.md`, `proposal.md`, `design.md`, `tasks.md`, the three spec deltas, `skeptic-design-1.md`, the lane constraints and HEL-2042 (from Linear). Every file and line claim below was re-checked against the tree.

### What I verified (with evidence)

**Cited facts**
- `ToolCallIndicator.tsx` is 104 lines. The label is at line 82, `compactInput` at 35-42 and `summarizeResult` at 47-58.
- `ActiveConversationPanel.tsx` is 285 lines and `buildToolResultsById` sits at 35-48. Any non-`text`, non-`tool_use` block returns `null`.
- `types.ts`: the `ClaudeContentBlockDto` union has only `text`, `tool_use` and `tool_result`.
- `MessageTurn` renders user turns as plain text and assistant turns through `AssistantMarkdown`. That goes to `AssistantMarkdownView`, which uses a module-level `REMARK_PLUGINS = [remarkGfm, remarkSoftBreaks]`.

**Tool coverage**
- `AssistantToolExecutor.scala:111-121` dispatches exactly the 7 named tools. Anything else gets `Left("Unknown tool: …")`.
- `web_search` is persisted as `server_tool_use` (`id`, `name`, `input`) and `web_search_tool_result` (`toolUseId`, `name`, `result`) in `AssistantConversationRepository.scala:191-204`.
- The GET wire carries the transcript as a raw `JsValue` (`AssistantConversationProtocol.scala:76`), so both blocks reach the client.

**Result shapes**
- `find` returns `WorkspaceResourceSummary` with 4 fields.
- `get_resource` returns a flat detail with `resourceType`. It is written by `workspaceResourceDetailFormat`:
  - dashboard: `panels[{id,title,type,outputId,outputPipelineId}]`
  - pipeline: `nodes[]` and `outputs[{id,name,…}]`
  - dataType: wrapped as `{detail, panelCapabilities}` (executor lines ~165-176)
- `test_connection`:
  - The input is `{type, config}` only.
  - `RestApiConfigPayload` has `connectorId`, `headers: Map`, `queryParams` and `auth: JsValue`.
  - The result is `TestConnectionResponse(ok, error)`. For SQL it may also carry the extra instruction field from `AssistantTlsConsent.withAskInstruction`.
- Proposal fields match the schemas: `dashboardName`/`panels`, and `pipelineName`/`roots`/`steps`/`outputs`.
- `propose_patch_set` returns `{edits:[EditPreview{index,kind,op,before,after,impact,…}], proposalId}`.
- In the patch-set schema, `EditTarget.id` is optional for `create`. Kind-only counting therefore matters, and D2 covers it.

**Store adapter inputs**
- These all exist: `state.dashboards.items`, `state.sources.items`, `state.pipelines.items`, `state.connectors.items` and `selectAllOutputs` (`outputsSlice.ts:396`).
- ESLint has no boundary rule against `shared/` importing `features/`, and other `shared/` files already do.

**Other checks**
- `SecretRedaction.scala:13` holds exactly the 12-key set the design mirrors. The design's rule (case-insensitive after removing `-` and `_`) is a superset of it.
- `expectTapExpander` exists in `shared/ui/tapTargetTestUtils.ts:63`.
- `AssistantSystemPrompt.scala` and `AssistantSystemPromptSpec.scala` exist.
- `e2e/support/hel2039-chat-latest.ts` is a stubbed-transcript precedent with no model call.
- The recovery poll fulfils the same `converse` thunk shape (`assistantConversationsSlice.ts`, ~155), so one renderer covers both paths.

**Round-1 change requests: each is resolved**
- **CR1 (markdown tree):** resolved. D5 specifies a remark plugin over `text`/`inlineCode` only, leaves `code`, `link.url`, `definition.url` and `image.url` alone, and inserts names as text values. Spec scenario "A link to a known object keeps its target", task 1.6 and mutation (f) cover it.
- **CR2 (NameIndex shape):** resolved.
  - `get(id) → {kind, name?}` and `ids()` are specified.
  - Kinds are recorded for nested ids: panels, outputs, nodes, proposal `outputId`s and patch-set targets.
  - The store index composes via `mergeNameIndexes`, and `resourceLabel` takes the index.
- **CR3 (redaction):** resolved. It covers the full backend set, values under `auth`, and secret-looking `headers`/`queryParams` names. Jest cases exist for `api_key`, `X-API-Key` and `auth.value`, plus mutation (e) and spec scenarios.
- **CR4 (test_connection):** resolved. The connector is named via `connectorId` from the store index, with fallbacks "a REST API connection" and "a SQL database connection". It reads `ok` defensively and never prints the host, user or database.
- **CR5 (shared store adapter):** resolved. `shared/resourceNames/storeNameIndex.ts` is a separate file, the core is checked import-free by jest, and it is listed among the parts HEL-2042 reuses.
- **CR6 (looksLikeId):** resolved. The long-token branch needs a digit, and there is a negative "internationalization" case in both the spec and jest.
- **CR7 (tests):** resolved.
  - (a) `expectTapExpander` moves to `ToolCallIndicator.css.test.ts`.
  - (b) The region is not mounted while collapsed.
  - (c) Mutation (f) is added.

**Acceptance criteria coverage**
- AC1 (sentences): D2 and task 4.2.
- AC2 (no raw id): D1, D2 and the spec requirement.
- AC3 (Details): D4 and task 4.3.
- AC4 (replies by name): D5 prompt plus the remark check, tasks 2.1, 4.5 and 1.8.
- AC5 (shared with HEL-2042): D1, the reuse list and task 5.2.

**HEL-2042 reuse:** it needs names, field labels, noise filtering and before/after, for all four proposal kinds.
- `NameIndex` plus `selectStoreNameIndex` covers names outside the chat.
- `fieldLabel`, `isNoiseField` and `formatScalar` cover fields.
- `entriesFromToolResult` covers proposal and patch-set bodies.
- Before/after layout is left to HEL-2042, which is appropriate.

**Plan quality:** there are no placeholders or TBDs, and no contradictions between proposal, design, tasks and specs. Non-goals are respected: no API, schema or persistence change, and `assistantConversationsSlice.ts` is left untouched.

### Verdict: CONFIRM

### Non-blocking notes

1. **Suspense fallback shows raw ids.** `AssistantMarkdown` shows the raw reply text in a `message-turn__plain` Suspense fallback until the lazy view loads. Raw ids therefore flash in replies on first load.
   - Cheap fix: apply the same id→name substitution to that fallback's plain string. It is safe there because nothing is parsed as markdown.
   - Otherwise, record the flash as an accepted residual.
2. **Mixed id and words in an interpolated string.** D2 scrubs a user-supplied string only when the whole string `looksLikeId`. A `find` query such as `orders dt_a1b2c3` would still print the id. Scrub token by token, matching the per-token rule the remark plugin already uses, and add one jest case.
3. **Plugin options.** `REMARK_PLUGINS` is a module constant. The index-bearing plugin entry (`[remarkNameKnownIds, index]`) must be memoised per index, or react-markdown re-parses on every render. Follow `remarkSoftBreaks`' hand-written walk, because `unist-util-visit` is ESM-only and jest will not load it (see its header comment).
4. **GFM autolinks.** A bare URL becomes a `link` whose child text is the URL itself. Its visible text would be renamed (for example `…/dashboards/Sales overview`) while the href keeps the id. Consider skipping text children of a link whose text equals its url.
5. **`entriesFromToolResult` is keyed by assistant tool names.** HEL-2042 would have to pass `"propose_dashboard"` etc. to parse a review body. A thin `entriesFromProposal(kind, body)` / `entriesFromPatchSet(patchSet, preview)` pair would read better there. `shared/README.md` also says modules there carry "no feature-domain knowledge", which this module stretches, so update that line together with task 5.2.
6. **Patch-set `target.parentId`** (the pipeline of a created step or Output) is not indexed as a `pipeline` entry. Adding it would let a later reply naming that pipeline resolve without the store.
