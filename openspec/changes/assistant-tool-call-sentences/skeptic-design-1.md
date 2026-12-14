## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 8480421cd8fd8b3eb9081feb36b15d609da053ae. The planning artifacts are uncommitted in the worktree.

### What I verified (with evidence)

- **The cited facts mostly hold.**
  - `ToolCallIndicator.tsx` is 104 lines and the label is on line 82. `compactInput` (lines 35-42) prints every key as `key: JSON`. `summarizeResult` (lines 47-58) falls back to the first 80 raw characters.
  - `ActiveConversationPanel.tsx` is 285 lines. `buildToolResultsById` is at lines 35-48, close to the cited 32-45. In the transcript walk, any block that is not `text` or `tool_use` returns `null`.
  - `assistantConversationsSlice.ts` is 392 lines.
- **The tool list is correct.** `AssistantToolExecutor.scala:113-121` dispatches exactly `find`, `get_resource`, `test_connection`, `propose_dashboard`, `propose_pipeline`, `propose_combined` and `propose_patch_set`. Anything else is `Left("Unknown tool")`.
- **`web_search` is persisted but not rendered.** `AssistantConversationRepository.scala:200-213` writes `server_tool_use` and `web_search_tool_result`. `types.ts:79-82` lacks both variants. The hop-cap text is at `AssistantService.scala:139`.
- **The result shapes are as described.**
  - `find` returns `WorkspaceResourceSummary{id, resourceType, name, description}`.
  - `get_resource` wraps a `dataType` result as `{detail, panelCapabilities}` (lines 159 and 178-179).
  - The propose tools echo `proposal.toJson`.
  - `propose_patch_set` returns `{...preview, proposalId}` (line 373).
  - Patch-set kinds are `panel|dashboard|dataSource|pipeline|pipelineStep|output` (`schemas/patch-sets/patch-set.schema.json:123`), which matches D1's `ResourceKind`.
- **The system prompt is static.** `AssistantSystemPrompt.scala` injects no workspace ids, so the only ids the model can quote come from transcript tool results or the user's own text. A transcript-wide index therefore has good coverage for D5.
- **The Redux fallbacks exist:** `state.dashboards.items`, `state.sources.items`, `state.pipelines.items` and `selectAllOutputs` (`outputsSlice.ts:396`). A `connectors` slice also exists, but the design does not use it.
- **HEL-2042 needs** (from the Linear description):
  - field labels and noise filtering (ids, created-at and updated-at fields);
  - before and after values;
  - all four proposal kinds;
  - a "Show details" toggle;
  - use of this ticket's formatter.
- **Reply rendering has one path.** `MessageTurn` → `AssistantMarkdown` → `AssistantMarkdownView` (react-markdown with remark plugins `remarkGfm` and `remarkSoftBreaks`). `assistantMarkdownComponents.tsx:8-18` keeps root-relative links in the same tab, so a reply can carry `[Sales](/dashboards/<id>)`.
- **Secret handling exists elsewhere.**
  - `SourceConfigPayloads.scala` shows the `test_connection` input is `{type, config}`. The SQL config has a `password`. The REST config has `connectorId`, `headers: Map[String,String]` and a legacy `auth: {type, token, name, value, in}`, where an api_key secret sits in `value`.
  - The backend already has an exact-match secret list in `SecretRedaction.scala:14`: password, passwd, secret, clientsecret, apikey, api_key, authorization, accesstoken, refreshtoken, token, bearer, privatekey.
- **`expectTapExpander` is a jest CSS helper** (`frontend/src/shared/ui/tapTargetTestUtils.ts`, used by `*.css.test.ts`), not an e2e helper.

### Judgment on the driver's three questions

1. **Replies by name (D5).** The approach is right. Substituting known ids on the client is deterministic and can fail.
   - Substituting is better than flagging: a flag still shows the id to the user.
   - A server-side check could only flag or re-call the model (cost), or rewrite persisted text, which the non-goals exclude.
   - Leaving fenced code alone is right.
   - Leaving unknown ids alone is right: there is no kind to fall back to.
   - The mechanism as written is broken, though: it is a raw-text substitution "before markdown rendering". See CR1 and CR2.
2. **Shared formatter (D1).** The pure formatter API covers what HEL-2042 needs. However, the store-backed name lookup HEL-2042 will also need is placed inside the assistant feature (CR5).
3. **Coverage, redaction and tests.**
   - Tool coverage is complete.
   - Redaction has real gaps (CR3).
   - The `test_connection` sentence rests on a false input claim (CR4).
   - The test plan is mostly sound but has two inaccuracies (CR7).

### Verdict: REFUTE

### Change Requests

1. **D5: substitute in the markdown tree, not in raw text.**
   - **Problem.** Raw substitution before rendering rewrites link URLs. For example, `[Sales](/dashboards/<id>)` becomes `(/dashboards/Sales overview)`, which `AssistantLink` (`assistantMarkdownComponents.tsx:8-18`) then renders as a broken in-tab link. It also lets a name inject markdown syntax, such as `*`, `_`, `|` in a GFM table, or `[`.
   - **Fix.** Implement `nameKnownIds` as a remark plugin next to `remarkSoftBreaks`, added through `AssistantMarkdownView`'s plugin list with the lookup passed in. It should rewrite only `text` and `inlineCode` nodes, and leave `code`, `link.url` and `definition.url` untouched.
   - **Spec and tests.** Update the spec scenario. Add a jest case showing that a known id inside a link href is preserved while the same id in prose is replaced. Add the matching mutation.
2. **D1/D5: the `NameLookup` signature cannot support `nameKnownIds`.**
   - **Problem.** `(kind, id) => string | undefined` needs the kind up front, and prose has no kind. It cannot list the known ids to search for. It also cannot give the type phrase that D5 promises ("its name (or type phrase)"), which needs the kind of an unnamed id, such as a `pipelineStep` id from `get_resource` nodes.
   - **Fix.** Specify the index's data shape, for example a `NameIndex` with `get(id) → {kind, name?} | undefined` and `ids()`.
   - **Also specify:**
     - how `kind` is recorded for nested ids (`panels`, `outputs`, `nodes`, patch-set `target`);
     - how the Redux fallback composes into this shape;
     - that `resourceLabel` uses the same shape.
3. **D3a: the redaction misses real secret shapes. Close the gaps and test them.**
   - **Problems.**
     - With case-insensitive equality, the list `password|secret|token|apiKey|authorization` does not match `api_key`.
     - It omits `passwd`, `clientsecret`, `accesstoken`, `refreshtoken`, `bearer` and `privatekey`, which the backend `SecretRedaction.scala:14` already treats as secrets.
     - The REST `test_connection` config decodes `headers: Map[String,String]`, so a header such as `X-API-Key` passes as a plain key.
     - The REST config also decodes a legacy `auth`, whose api_key secret is in `value`.
   - **Fix.**
     - Mirror the backend's 12-key set, and name that file as the source.
     - Redact every value under an `auth` object.
     - Redact `headers` and `queryParams` entries whose names match the set or contain `key`, `token`, `secret` or `auth` (case-insensitive).
     - Add jest cases for `api_key`, an `X-API-Key` header and `auth.value`. Keep mutation (e).
4. **D2 `test_connection`: the input has no `sourceId`.**
   - **Problem.** The executor reads only `{type, config}` (`AssistantToolExecutor.scala:194-233`). A REST config identifies its target by `config.connectorId`, and `find` never returns connectors.
   - **Fix.** Rewrite the sentence rule: name the connector through `connectorId` and the `connectors` slice when it is loaded, else "a REST API connection". SQL stays "a SQL database connection". Do not print the host, user or database.
   - **Spec.** Note that the SQL result can carry an added TLS instruction field (`AssistantTlsConsent.withAskInstruction`, line 226), so read `ok` defensively.
5. **D3/D1: put the store-backed fallback lookup where HEL-2042 can import it.**
   - **Problem.** The proposal reviews name panel `outputId`s and patch-set targets outside the chat, so they need the same Redux-backed `NameLookup`. "Beside the panel" in `features/assistant` would force HEL-2042 into a cross-feature import or a copy.
   - **Fix.** Keep `shared/resourceNames` free of React and Redux. Put the store adapter in a separate shared entry, for example `frontend/src/store/resourceNameLookup.ts` or `shared/resourceNames/storeLookup.ts` as its own file outside the pure core, and list it in the "what HEL-2042 reuses" note (task 5.2).
6. **D1 `looksLikeId`: "20+ char hex/base62 tokens" also matches ordinary long words.**
   - **Problem.** "internationalization" has 20 characters, all base62. Under D2 such a query or name would be dropped to a type phrase.
   - **Fix.** Require at least one digit, or the `_` prefix form, for the long-token branch. Add a negative jest case with a 20+ letter word.
7. **Testing corrections.**
   - **(a)** `expectTapExpander` is a jest CSS util. Place it in a `ToolCallIndicator.css.test.ts`, not the e2e.
   - **(b)** D4 should state that the collapsed Details region is not mounted (today's behaviour), or that the e2e "no fixture id in the default view" check reads only visible text. Otherwise the assertion either fails falsely on hidden content or is satisfied vacuously.
   - **(c)** Add the CR1 link-href case and its mutation to the mutation list in 6.4.

### Non-blocking notes

- A failed `web_search` (the result is a `web_search_tool_result_error`-shaped object) should get a "Couldn't search the web for …" sentence, with a test.
- When an id inside inline code is replaced, the name renders in mono. Consider unwrapping it to a plain text node.
- Details opens inside a transcript with `role="log"` and `aria-live="polite"`, so opening it may be announced. Check this when judging the UI.
- Stacked compact rows with 44px `::after` expanders can overlap their neighbours. Check spacing at 390px.
- `frontend/src/shared/README.md` describes `shared/` as "UI building blocks". Add a line for the non-UI `resourceNames/` module (task 5.2 already covers this).
