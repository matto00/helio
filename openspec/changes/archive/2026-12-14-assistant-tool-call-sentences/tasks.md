## Standing Constraints

- [C1] Reply id naming happens in the markdown tree (a remark plugin over `text`/`inlineCode` only), never on raw text; fenced code, link/definition/image URLs and persisted text are never changed (design-gate round 1).
- [C2] Secret redaction mirrors the backend `SecretRedaction.scala` key set, plus every value under `auth` and secret-looking `headers`/`queryParams` names; nothing secret is shown in the default view or Details (design-gate round 1).

## 1. Red first (before any implementation code)

- [x] 1.1 Run `cd frontend && nice -n 19 npm ci` in the worktree
- [x] 1.2 Write jest specs for `shared/resourceNames` (every D1 export; `looksLikeId` negative long word; `redactSecrets` password/api_key/X-API-Key/auth.value; core imports no React/Redux)
- [x] 1.3 Write jest specs for `storeNameIndex` (dashboards, pipelines, sources, Outputs, connectors)
- [x] 1.4 Write jest specs for `toolStepSentence` (8 tools + unknown; web_search error; done/failed/cut-short; no fixture id; no SQL host/user/database)
- [x] 1.5 Rewrite `ToolCallIndicator.test.tsx` (sentence, Details aria-expanded/controls, keyboard, input+result, region unmounted when closed, no secrets); add `ToolCallIndicator.css.test.ts` (`expectTapExpander`). Keyboard note: `@testing-library/user-event` is not installed and jsdom turns no key press into a click, so jest asserts a native focusable `<button type="button">` and the e2e presses Enter and Space for real.
- [x] 1.6 Write jest specs for `remarkNameKnownIds` (prose and whole inline code named, fenced code kept, link href kept, unknown id kept)
- [x] 1.7 Write panel-level jest: web_search step rendered; a reply's known id named; recovery-poll transcript renders identically
- [x] 1.8 Add the `AssistantSystemPromptSpec` case for the refer-by-name rule
- [x] 1.9 Write `e2e/hel2041-tool-step-sentences.spec.ts` (route-stubbed transcript, no model call; 390 and 1280 px, light and dark; visible text only)
- [x] 1.10 Run all of the above, save verbatim runner output as `.txt` in the change dir, and commit the red run (`red-run-jest.txt`, `red-run-sbt.txt` and `red-run-e2e.txt` are grep-filtered; `red-run-jest-full.txt` and `red-run-sbt-full.txt` are the complete runner stdout, regenerated from the red commit d22b0e9aa in a scratch `git worktree add --detach` (since removed) with `--silent --noStackTrace` and terminal colour codes stripped, as the orchestrator asked after owner triage)

### Backend

## 2. Prompt guidance

- [x] 2.1 Add the refer-by-name rule to `AssistantSystemPrompt.scala`; 1.8 goes green

### Frontend

## 3. Shared formatter (D1, D3a)

- [x] 3.1 Create the pure core in `frontend/src/shared/resourceNames/` (NameIndex, entries, labels, fields, `looksLikeId`, `redactSecrets`)
- [x] 3.2 Create `shared/resourceNames/storeNameIndex.ts` (`selectStoreNameIndex`, the only Redux-typed file)

## 4. Tool sentences, indicator and replies (D2-D5)

- [x] 4.1 Add `server_tool_use` and `web_search_tool_result` DTO variants to `features/assistant/types.ts`
- [x] 4.2 Implement `features/assistant/toolStepSentence.ts`
- [x] 4.3 Rework `ToolCallIndicator.tsx`/`.css`: sentence by default, Details toggle (44px `::after` expander, `:focus-visible`, unmounted when closed)
- [x] 4.4 Build the conversation `NameIndex` in `ActiveConversationPanel` (merged with the store index); render web_search steps (the builder lives in `features/assistant/conversationNameIndex.ts` to keep the panel small)
- [x] 4.5 Implement `remarkNameKnownIds` and pass the index through `MessageTurn`/`AssistantMarkdown` to `AssistantMarkdownView`

- [x] 4.6 Design-gate round 2 notes: name known ids in the Suspense plain fallback too; scrub interpolated strings token by token; memoise the `[remarkNameKnownIds, index]` entry and walk by hand (no `unist-util-visit`); skip autolink text equal to its url; add `entriesFromProposal`/`entriesFromPatchSet` wrappers; index patch-set `target.parentId` as a pipeline (a created panel's parent is indexed as a dashboard, since a panel lives on a dashboard)

## 5. Files and docs

- [x] 5.1 Confirm every touched file is under ~400 lines (split in this PR if not); `assistantConversationsSlice.ts` untouched (largest touched file: `ActiveConversationPanel.tsx`, 299 lines)
- [x] 5.2 Record what HEL-2042 reuses in the module header and `frontend/src/shared/README.md`

### Tests

## 6. Green and mutations

- [x] 6.1 Run the jest specs from section 1 green; record output as `.txt` (the pre-commit hook ran the full root and frontend suites green on the implementation commit: 1377 and 12386 tests)
- [x] 6.2 Run `AssistantSystemPromptSpec` green with `nice -n 19 sbt -J-Xmx3g` (`green-run-e2e-sbt.txt`)
- [x] 6.3 Run the e2e spec green at both widths and themes with the lane DB; record output as `.txt` (`green-run-e2e-sbt.txt`)
- [x] 6.4 Mutations (a)-(f) from design.md Testing, each red then reverted, committed as `.txt` (`mutations.txt`)
- [x] 6.5 Run lint, typecheck, format check and the full frontend jest suite (3 workers)
- [x] 6.6 Stop every server and process you started by exact PID
