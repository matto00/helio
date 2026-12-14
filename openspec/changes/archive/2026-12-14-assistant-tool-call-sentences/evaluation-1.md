## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed head: 0f3495b9183a26535893e64db0f240caae70fa3a. Base: 8480421cd8fd8b3eb9081feb36b15d609da053ae (resolved live).

### Phase 1: Spec Review — PASS
- All five ACs have an implementation. One sentence per tool (all 7 executor tools plus `web_search`, and a fallback for unknown tools), the type phrase as fallback, Details toggle, prompt rule plus the remark plugin, and the shared `frontend/src/shared/resourceNames/` module with a pure core (`storeNameIndex.ts` is the only file that imports Redux). HEL-2042 can import the module.
- Every tasks.md item is ticked and matches the code. No scope creep. `assistantConversationsSlice.ts` is untouched.
- C1 holds: the plugin changes only `text`/`inlineCode` nodes. Confirmed live: link href keeps the id, fenced code keeps the id, autolink text is skipped.
- C2 holds: the key set matches `SecretRedaction.scala:14` exactly. Live probe: `X-API-Key`, `auth.*` and `queryParams.api_token` all show as `***` in Details, and the secret does not appear in the default view.
- Checked sentence inputs against the real backend result shapes:
  - `find` returns `WorkspaceResourceSummary[]` with `resourceTypes` input.
  - `get_resource` input is `{id,type}`. The output detail can be wrapped as `{detail,…}`.
  - `test_connection` input is `{type,config}`, and REST `connectorId` exists in `RestApiConfigPayload`.
  - Proposal echoes are `proposal.toJson`, with `dashboardName`/`pipelineName`/`panels`/`steps`/`outputs`. Combined is `{pipeline,dashboard}`.
  - Patch-set preview `EditPreview` has `index`/`after`/`before`.
  - `server_tool_use`/`web_search_tool_result` reach the client in exactly the DTO shape added: `AssistantConversationRepository.scala:200-213` is the format the routes serve.
- Executor claim: "created panel's parentId indexed as dashboard". Per `schemas/patch-sets/patch-set.schema.json`, a `panel` create REJECTS `parentId` and takes its dashboard from `patch.dashboardId`. So `PARENT_KIND.panel` (`entries.ts:72`) never fires on valid input. It is harmless (see suggestions).

### Phase 2: Code Review — FAIL
Gates, run fresh by the evaluator in WORKTREE_PATH:
- `npm run lint`: clean.
- `npm run format:check`: clean.
- `npm run typecheck`: clean.
- Root jest (3 workers): 134 suites, 1377 tests passed.
- Frontend jest: the full suite ran, 1224 suites and 12386 tests passed.
- `npm --prefix frontend run build`: OK.
- Backend: `nice -n 19 sbt -J-Xmx3g testOnly` on the six suites that reference `AssistantSystemPrompt` (AssistantSystemPromptSpec, AssistantServicePromptHistorySpec, AssistantServiceFailureBudgetSpec, WorkspaceSharedDashboardsSpec, AssistantConversationRoutesTierSpec, AssistantConversationRoutesSpec): 70 passed, hel1468-guard failed=0. The full `sbt testFull` was not run (it does not fit the lane's 600 s per-command cap). The backend diff is one prompt string plus one test.

File sizes are all under ~400 lines. The largest are `ActiveConversationPanel.tsx` at 299 lines and `resourceNames.test.ts` at 336.

Issues:
1. **The shared formatter repeats the kind noun when a name already ends with it.**
   - `labels.ts:7` always appends `kindNoun`. A pipeline named "Orders pipeline" renders as "Looked up the Orders pipeline pipeline". Captured live, in every theme and width.
   - "Sales dashboard" would render as "the Sales dashboard dashboard". Names that end with their kind are common.
   - The same pattern is in `toolStepSentence.ts` `dashboardPhrase` (~line 117), the `proposalParts` pipeline branch ("a proposal for the Orders pipeline pipeline"), and `unknownParts` ("Used the some future tool tool").
   - This module is the one HEL-2042 inherits, so the defect would spread.
2. **Reply naming inserts a full label, article and noun included, into the model's own prose, which produces ungrammatical text.**
   - `remarkNameKnownIds.ts:18-23` (`nameKnownIdsInText`) puts `resourceLabel(...)` in place of the bare id.
   - A reply of "The <id> board and `<pipelineId>` pipeline feed <outputId>." rendered live as: "The the Sales overview dashboard board and the Orders pipeline pipeline pipeline feed the Revenue by week Output."
   - The model's usual phrasings ("the dashboard <id>", "dashboard <id>") will always double up.
   - `scrubIdTokens` (`ids.ts:23`) does the same inside quoted queries: `Searched … for "revenue the Sales overview dashboard report"`.
3. **A new test was inserted between an existing comment and the test it documents.**
   - At `AssistantSystemPromptSpec.scala:155-165` the HEL-1127 comment block ("the ONLY wire value … is still dataType") now sits above the new HEL-2041 case. The `dataType` test it explains is left uncommented.

Other checks:
- Tests are meaningful. Mutations (a), (b), (c), (e) and (f) are red in jest. Mutation (d) (plugin unwired) is red only in e2e, because react-markdown is mocked in jest. The e2e runs the real react-markdown and runs in CI, so the reply-naming AC is adequately guarded.
- The recovery-poll jest case is weak, as the executor reported: it renders from the same slice twice. The guarantee is structural, though. `converse.fulfilled` writes the recovered detail to `activeConversation.data` (`assistantConversationsSlice.ts:372`), the same field a fetch writes, and the panel renders only from that field.
- The executor's `sed -i` edit to a test file is a C2 process breach only. It has no effect on the code.

### Phase 3: UI Review — PASS (objective checks), with issue 1 and issue 2 visible in the UI
- I ran the lane servers (start-servers.sh with the helio_hel2041 DATABASE_URL in the same command) and the executor's e2e: 4/4 passed (390/1280, light/dark).
- The shared Playwright MCP browser was on another lane's port (7557), so per the lane rules I did not use it. Instead I ran a scratch Playwright probe with 1 worker against port 7473.
  - Its transcript holds every tool, plus an unknown tool with ids in its input, a find query mixing an id with words, a failed `get_resource`, a web_search error result, a cut-short step and a REST test with secrets.
  - Persisted: `/home/matt/Development/helio/.concertino/runs/HEL-2041/evidence/.concertino/scratch/HEL-2041/eval1/eval.spec.ts`.
- What the probe showed:
  - No tool-step sentence contains an id. The only id in visible text is an UNKNOWN id in reply prose (accepted design trade-off) and a known id inside fenced code (C1).
  - No secret appears anywhere.
  - The Details button is a native button that opens on Enter. It sets `aria-expanded` and has a 2px `:focus-visible` ring.
  - At 390 px the 44px `::after` expander is present, and the centres of stacked toggles are at least 44px apart. At 1280 px it is not applied, as designed.
  - No horizontal overflow at 390, 768, 1100 or 1280.
  - The only console error is a pre-login `401 GET /api/auth/me`, which is unrelated to this change.
- Opening Details mounts the Input/Result text inside the `role="log" aria-live="polite"` transcript. `aria-atomic` is unset, so the whole log is not re-announced, but the new detail text is announced as an addition (see suggestions).
- Screenshots (persisted):
  - `/home/matt/Development/helio/.concertino/runs/HEL-2041/evidence/.concertino/scratch/HEL-2041/eval1/shots/default-390-light.png` (shows issue 2's "The the Sales overview dashboard board … pipeline pipeline pipeline")
  - `/home/matt/Development/helio/.concertino/runs/HEL-2041/evidence/.concertino/scratch/HEL-2041/eval1/shots/default-390-dark.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2041/evidence/.concertino/scratch/HEL-2041/eval1/shots/details-390-light.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2041/evidence/.concertino/scratch/HEL-2041/eval1/shots/details-1280-dark.png` (shows issue 1's "Looked up the Orders pipeline pipeline", and the redacted Details)
  - `/home/matt/Development/helio/.concertino/runs/HEL-2041/evidence/.concertino/scratch/HEL-2041/eval1/shots/default-768-light.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2041/evidence/.concertino/scratch/HEL-2041/eval1/shots/default-1100-light.png`

### Overall: FAIL

### Change Requests
1. **`frontend/src/shared/resourceNames/labels.ts:5-8`**: make `resourceLabel` return `the ${name}` when the trimmed name already ends with the kind noun as a whole word (case-insensitive; e.g. "Orders pipeline", "Sales Dashboard", "Weekly Output"). Keep `the ${name} ${noun}` otherwise.
   - Apply the same rule in `frontend/src/features/assistant/toolStepSentence.ts` `dashboardPhrase` and the `proposalParts` pipeline-name branch.
   - In `unknownParts`, drop a trailing "tool" word from the humanised tool name.
   - Add jest cases to `resourceNames.test.ts` and `toolStepSentence.test.ts`, for example `get_resource` on a pipeline named "Orders pipeline" reads "Looked up the Orders pipeline".
2. **`frontend/src/features/assistant/ui/remarkNameKnownIds.ts:18-23`** (`nameKnownIdsInText`): when a known id has a name, replace it with the bare name (e.g. `Sales overview`), not `resourceLabel`'s "the … dashboard". Fall back to the type phrase only when the id has no name.
   - Apply the same in `frontend/src/shared/resourceNames/ids.ts:23` (`scrubIdTokens`), so a quoted query reads `"revenue Sales overview report"`.
   - Update the jest and e2e expectations: e2e `toContainText("Found it: the Sales overview dashboard.")` becomes the bare-name form. Add a jest case for "The <id> board" that asserts no doubled article.
   - The spec scenario ("shows 'Orders' and does not contain the id") already fits this.
3. **`backend/src/test/scala/com/helio/services/assistant/AssistantSystemPromptSpec.scala:155-165`**: move the new "tells the model to refer to objects by name…" case (and its HEL-2041 comment) ABOVE the HEL-1127 comment block, so that comment again sits directly on the `keeps the "dataType" wire-value hint` test it documents.

### Non-blocking Suggestions
- All 11 Details buttons share the accessible name "Details". Consider `aria-describedby` pointing at the step's sentence span, so a screen-reader list of buttons can tell them apart.
- The "Input"/"Result" `<span>`s are only visual labels. Consider `aria-labelledby` on each `<pre>` (or `figure`/`figcaption`).
- Details content mounts inside the polite live log, so opening a long proposal step makes a screen reader read the JSON aloud. This was already true before the change. Consider `aria-relevant="additions"` with the detail region marked `aria-live="off"`, or rendering it outside the live subtree. It does not re-announce the whole log (`aria-atomic` unset).
- `aria-controls` points at an unmounted id while closed. axe-core exempts `aria-controls` when `aria-expanded="false"`, so this is acceptable. Keeping the region mounted with `hidden` is an alternative.
- `entries.ts:72` `PARENT_KIND.panel = "dashboard"` is unreachable for valid patch sets: panel create rejects `parentId` and carries `patch.dashboardId`. Either index `patch.dashboardId` for panel creates or drop the mapping.
- The recovery-poll jest case could dispatch the real `converse` thunk through the recovery path (mock a cut-off error, then `awaitSavedTurn` resolving), rather than pre-seeding the slice.
