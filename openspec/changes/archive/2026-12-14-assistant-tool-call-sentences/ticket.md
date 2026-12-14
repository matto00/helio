# HEL-2041: Assistant tool calls show ids and long payloads instead of plain descriptions

## Description

Many items in the chat show raw ids instead of names, which means nothing to someone using the app. Proposal tool calls are very long and show far more detail than most people need at a glance.

## Acceptance criteria

- [ ] Each tool step reads as one plain sentence that uses object names, for example "Looked up the Sales overview dashboard" or "Drafted a proposal for 4 panels".
- [ ] No raw id appears in the default view. Where a name can't be found, show the object type ("a dashboard") instead.
- [ ] The full input and result are still one tap away behind a Details toggle, so the transparency stays.
- [ ] The assistant's own replies refer to objects by name, not id (prompt guidance plus a check).
- [ ] The name and field formatter built here is shared with the proposal review ticket (HEL-2042).

## Agent notes

- `frontend/src/features/assistant/ui/ToolCallIndicator.tsx`: `compactInput()` prints every input key as `key: JSON value` (ids and whole proposal bodies); `summarizeResult()` falls back to the first 80 characters of the raw result.
- Names can come from the workspace context already loaded on the client, or from the tool result itself.
- Parent epic: HEL-2037 (assistant polish, lane A, serial). HEL-2042 (proposal review shows JSON blocks) is the next lane-A ticket and must reuse the formatter built here; it is NOT implemented in this ticket.

## Driver brief (claims to verify, not facts)

- Enumerate EVERY tool the assistant can call (backend registry AssistantToolExecutor + server-side web_search), one sentence each; an unknown future tool gets a safe generic fallback that shows no raw id.
- Details toggle must be keyboard and screen-reader accessible per DESIGN.md.
- Assistant replies by name: prompt guidance PLUS a meaningful, failable check (agreed at the design gate); a prompt string assertion alone is weak evidence.
- Shared formatter lives outside the assistant feature's ui folder, importable by HEL-2042.
- Red first: jest for formatter and indicator; e2e at 390 and 1280 px in both themes for default view and Details toggle; mutations. No real model calls (seed or stub transcripts).
- Recovery-polled replies (HEL-2038) must render tool calls identically.
- Split any file grown past ~400 lines (assistantConversationsSlice.ts is 392).
