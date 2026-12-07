## Why

HEL-1864 made SQL sources verify TLS by default, and its refusal message names `tlsMode: "insecure"`. The workspace
assistant can read that message and downgrade a source itself, so an owner can end up with an unverified connection
they never chose. Owner rule (2026-12-07): the assistant never chooses `insecure` unless the user explicitly asked for
it in this conversation, enforced in code.

## What Changes

- The assistant's tool schemas (`test_connection`, the inline `sql` root of `propose_pipeline`/`propose_combined`) and
  the golden schema file list `tlsMode` (`verify` | `insecure`, default `verify`).
- A new deterministic consent check reads only the user's OWN messages in this conversation (the HEL-1862 notion used
  by `UserTypedHosts`) for an explicit request to turn verification off. A host mention, a bare "yes", a question, a
  negated phrase, an assistant turn, a tool result or a web search result never counts.
- Without that consent, every assistant path that can carry a SQL config refuses a non-`verify` `tlsMode` before
  anything is contacted or previewed: `test_connection`, `propose_pipeline` and `propose_combined` inline roots, and
  `propose_patch_set` pipeline-create inline roots. With consent, `insecure` is allowed as today.
- A `verify` connection refused for TLS returns a tool result that tells the model to explain the refusal and ask the
  user, stating what `insecure` means; the system prompt says the same.

## Non-goals

- The refinement patch-set preview host gate (HEL-2007), and the `tlsMode` rule on the separate refinement surface
  (`POST /api/refinements`): raised as a follow-up triage at Delivery (design.md Planner Notes).
- Any change to `tlsMode` semantics, the REST/MCP surfaces, or the SQL driver (HEL-2000's files).
- A UI consent control; consent is the user's own typed words.
- Per-source consent scoping: one explicit request covers this conversation (the ticket's wording).

## Capabilities

### New Capabilities

- `assistant-sql-tls-consent`: when the assistant may send `tlsMode: "insecure"`, how consent is decided, and what it
  tells the user after a TLS refusal.

### Modified Capabilities

None.

## Impact

- Backend only: `services/assistant` (new consent object, executor and patch-set gate call sites, system prompt),
  `api/protocols/assistant` schemas, `backend/src/test/resources/assistant/proposal-tool-schemas-golden.json`, new and
  updated specs under `backend/src/test/scala/com/helio/services/assistant/`.
- No API, database or frontend change.
