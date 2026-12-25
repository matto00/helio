# HEL-2240: Create and config-edit responses carry the column list twice

## Description

The create and config-edit response envelope carries the schema twice (`source.inferredSchema` and `inferredSchema.fields`), about 117 MiB on Sleeper. HEL-2215 streams both byte-identically, but sending it twice doubles the bytes on the wire and the client's parse.

Follow-up from HEL-2215 (PR #1563), measured there on the Sleeper reply (656,710 columns). Evidence: the archived change `openspec/changes/archive/2026-12-22-bound-wide-reply-schema-memory/` (measurements.md).

Priority Medium, label Bug. origin_kind: followup. origin_ticket: HEL-2215.

## Acceptance criteria

- The envelope carries one copy of the column list (with the frontend/contract change, the JSON schema and the API-contract SKILL.md updated in the same PR), or the decision to keep both is recorded. Keeping both is the owner's decision, not this run's.

## Scope set by the driver

- The already-deployed MCP server must still work with the new response (it is not redeployed by this change).
- The response stays streamed (HEL-2215); bytes are measured before and after.
- A seam test proves client and server agree on the wire.
- No migration.
