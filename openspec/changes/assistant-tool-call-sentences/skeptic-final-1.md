## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 5a72d5192651e84c4addf753663208acfdb62b93. The base was resolved live with resolve-review-base.sh: 77b392666 (origin/main).

### What I verified (with evidence)
- **Spawn guard.** assert-cwd.sh returned READY on the lane branch.
- **Diff.** I read the diff `77b392666...HEAD` (53 files) in full for the product code:
  - `shared/resourceNames/*`
  - `features/assistant/{toolStepSentence,conversationNameIndex}.ts`
  - `ui/{ToolCallIndicator.tsx,.css,remarkNameKnownIds.ts,AssistantMarkdown*.tsx,MessageTurn.tsx,ActiveConversationPanel.tsx}`
  - `types.ts`
  - the one-line prompt rule and its spec case
- **Wire shapes checked against the backend myself:**
  - The tool registry has exactly 7 tools (`AssistantToolExecutor.scala:113-119`).
  - The `test_connection` `type` values are `rest_api` and `sql`. These match the `/rest/` and `/sql/` tests.
  - `web_search_tool_result.result` is Anthropic's `content`: a list of hits or an error object (`ClaudeProtocol.scala:153`, `AssistantConversationRepository.scala:200-213`). That matches `webSearchStepResult`.
- **AC1 (one plain sentence using names).** `describeToolStep` covers all 7 tools, `web_search`, and an unknown-tool fallback. Live probe at 390 and 1280 px, light and dark, against port 7473 on the lane DB, with a realistic transcript I wrote myself:
  - "Searched pipelines and Outputs for "orders revenue" and found 2 matches"
  - "Searched the web for "best practices … analy…""
  - "Looked up the Orders pipeline"
  - "Drafted a proposal for the Weekly revenue review dashboard with 3 panels"
- **AC2 (no raw id in the default view; type phrase as fallback).**
  - `resourceLabel` never returns an id. `scrubIdTokens` drops unknown id-shaped tokens from quoted text.
  - My probe's visible-text scan found none of the 4 fixture UUIDs in the transcript.
  - The Details region is not mounted while collapsed, so the default view's DOM holds no input or result text.
- **AC3 (Details toggle).**
  - It is a native `<button>` with `aria-expanded`, `aria-controls` and `aria-describedby` (the sentence), plus a `:focus-visible` ring.
  - The region holds Input and Result `<pre>` blocks, pretty-printed and passed through `redactSecrets` (key set matches `SecretRedaction.scala`).
  - Screenshot: `details-1280-dark.png` (below).
- **AC4 (replies name objects).**
  - The prompt rule is in `AssistantSystemPrompt.scala`.
  - `remarkNameKnownIds` rewrites only mdast `text` and `inlineCode` nodes; link URLs and fenced code are untouched.
  - Live, the reply "…from Output `<id>` and the Output <id> of the pipeline <id>" rendered as "…from Output Revenue by week and the Output Revenue by region of the pipeline Orders." No id was left and no article was doubled.
- **AC5 (shared formatter).**
  - `frontend/src/shared/resourceNames/` is a framework-free core with a separate `storeNameIndex.ts` Redux adapter.
  - The HEL-2042 reuse list is in the module header and `shared/README.md`.
- **Gates (fresh, by me):**
  - jest `src/shared/resourceNames` + `src/features/assistant` (3 workers): 33 suites, 282 tests passed.
  - `npm run typecheck` clean.
  - eslint `--max-warnings=0` on the changed dirs: clean.
  - prettier `--check` on the changed dirs and e2e files: clean.
  - I did not re-run backend sbt myself. The change there is one prompt string plus a string assertion, and `green-run-e2e-sbt.txt` holds the verbatim runner line (21 succeeded, 0 failed).
- **Design judgment (DESIGN.md).**
  - Tokens only (`--space-*`, `--text-*`, `--app-*`).
  - The sentence is in the body font; the mono style is kept for the Details data.
  - The error and cut-short modifiers are kept, and light and dark look the same.
  - At 390 px there is no horizontal overflow, the 44px expander is present, and the pills wrap cleanly.
  - The look is consistent with the sibling `MessageTurn` bubbles and the proposal card.
- **Console.** The only errors were a pre-login 401 and fonts.googleapis.com `ERR_CONNECTION_REFUSED`. I confirmed the latter with a `requestfailed` probe: it is sandbox network, not this change.
- **Evidence (persisted):**
  - /home/matt/Development/helio/.concertino/runs/HEL-2041/evidence/.concertino/scratch/HEL-2041/skeptic1/shots/default-1280-light.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2041/evidence/.concertino/scratch/HEL-2041/skeptic1/shots/details-1280-dark.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2041/evidence/.concertino/scratch/HEL-2041/skeptic1/shots/default-390-dark.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2041/evidence/.concertino/scratch/HEL-2041/skeptic1/shots/details-390-light.png
- **Servers.** Started with start-servers.sh (lane `DATABASE_URL` in the same command) and stopped with stop-servers.sh (STOPPED ports=7473,10380).

### Verdict: CONFIRM

### Non-blocking notes
- `.tool-call-indicator__row` uses `align-items: center`, so on a phone a sentence that wraps to 2-3 lines has its wrench icon centred on the block instead of on the first line (`default-390-dark.png`). `align-items: flex-start` plus a small top nudge would read better.
- In the e2e fixture `e2e/support/hel2041-tool-steps.ts`, the `web_search_tool_result` sits in a `role: "user"` turn. Real persistence keeps it in the assistant turn next to its `server_tool_use`. Rendering is unaffected, but `answerModels.ts:26` would treat that user turn as a new question.
- An unknown id in reply prose stays visible. This is an accepted design trade-off: no guessing.
- The Details `<pre>` blocks scroll (max-height 200px) inside the polite live log. This is unchanged from before the change; the evaluator already noted it.
