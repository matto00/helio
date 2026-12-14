## Why

The assistant chat shows each tool step as `Searching: find(query: "revenue")` or
`Calling: propose_patch_set(edits: [...whole JSON body...])`, and summarises results with the first 80 raw
characters. Readers see raw ids and payloads that mean nothing to them, and proposal steps run for screens.
The assistant's own replies also sometimes name objects by id.

## What Changes

- A shared, framework-free **resource naming formatter** module (outside the assistant feature's `ui/`
  folder) that resolves an object's display name from a tool result or loaded workspace state, falls back
  to its type phrase ("a dashboard"), and never returns a raw id. HEL-2042 (proposal review) reuses it.
- A **tool-step sentence** per tool the assistant can call (`find`, `get_resource`, `test_connection`,
  `propose_dashboard`, `propose_pipeline`, `propose_combined`, `propose_patch_set`, the server-side
  `web_search`), plus a safe generic sentence for any unknown future tool. Sentences use object names
  ("Looked up the Sales overview dashboard", "Drafted a proposal for 4 panels").
- `ToolCallIndicator` shows that sentence by default; the full input and the full result move behind one
  accessible **Details** toggle (keyboard and screen reader, 44px touch target per DESIGN.md).
- Assistant replies refer to objects by name: system-prompt guidance plus a deterministic, failable check
  (agreed at the design gate; see design.md).
- The same rendering applies to replies recovered by converse recovery polling (HEL-2038).

## Capabilities

### New Capabilities
- `assistant-tool-step-sentences`: plain-sentence tool steps, the Details toggle, the no-raw-id rule for
  the default view, and the replies-by-name check.
- `resource-display-names`: the shared name/type/field formatter contract HEL-2042 builds on.

### Modified Capabilities
- `assistant-conversation-loop`: the system prompt gains the refer-by-name guidance.

## Impact

Frontend: `features/assistant/ui/ToolCallIndicator.tsx` (+ CSS, tests), a new shared formatter module,
`MessageTurn` wiring. Backend: `AssistantSystemPrompt.scala` and its spec. New e2e spec at 390 and 1280 px,
both themes, with a seeded transcript (no model calls). No API, schema or migration change.

## Non-goals

- Restyling the proposal review screens (HEL-2042).
- Changing tool inputs, tool results or what the backend persists.
- Streaming or live progress for tool steps.
