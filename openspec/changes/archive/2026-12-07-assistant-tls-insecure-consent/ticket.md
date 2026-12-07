# HEL-2011: Assistant: never choose tlsMode "insecure" for a SQL source without asking the user

## Description

Since HEL-1864, SQL sources verify TLS by default. A refused connection returns a curated message telling the owner to
set `tlsMode` to "insecure" if the server has no publicly trusted certificate.

The assistant's `test_connection` tool description and its golden schema do not mention `tlsMode`. The assistant can
still read that refusal message and set `insecure` on the user's behalf. The owner then sees the warning, but never
chose the downgrade.

Product rule (owner, 2026-12-07): by default the assistant must never choose `insecure` itself. When a `verify`
connection is refused for TLS, it explains the refusal and asks the user whether to turn verification off for that
source.

This overlaps HEL-1862 (the assistant's outbound connection gate) and HEL-2007 (refinement preview host gate, queued
after this ticket; not in scope). Coordinate the files with those tickets.

## Acceptance criteria

- [ ] The assistant's tool descriptions and golden schema list `tlsMode` (`verify` | `insecure`, default `verify`).
- [ ] The assistant never sends `tlsMode: "insecure"` in a tool call or proposal unless the user explicitly asked for
  it in this conversation. This is enforced in code, not only stated in the prompt.
- [ ] After a TLS refusal, the assistant asks the user, and the question states what `insecure` means.
- [ ] Tests cover both cases: the user did not ask (insecure is never sent), and the user asked (it is allowed).

## Agent notes

- Files: `AssistantProposalToolSchemas.scala`, `backend/src/test/resources/assistant/proposal-tool-schemas-golden.json`,
  `AssistantToolExecutor.scala`, `AssistantSystemPrompt.scala`, and `AssistantConnectionGate.scala` (from HEL-1862).
  The verified-config check compares the whole config, so a config tested under verify cannot be proposed as insecure
  without a new test.
- origin_kind: followup; origin_ticket: HEL-1864.
