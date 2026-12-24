# HEL-2239: Other reads of a wide source row parse inferred_schema without charging it

## Description

HEL-2215 bounded the infer, refresh, create, config-edit, apply and run paths. Other reads of a `data_sources` row
still parse the whole `inferred_schema` JSONB uncharged, about a 216 MiB JSON tree for Sleeper. Several at once can
exceed the heap.

Follow-up from HEL-2215 (PR #1563), measured there on the Sleeper reply (656,710 columns). Evidence:
openspec/changes/archive/2026-12-22-bound-wide-reply-schema-memory/ (measurements.md).
origin_kind: followup / origin_ticket: HEL-2215. Medium, labels Bug + Follow-up.

## Acceptance Criteria

- Each such read either avoids the parse (projection, as D7/D8 in HEL-2215) or is charged to the shared budget.
- An inventory of the call sites is delivered with the change.

## Driver notes (claims to verify, not acceptance criteria)

- The inventory is taken from the code on current main: list endpoints, by-id reads, ACL and ownership checks,
  scheduled runs, MCP and assistant context, background jobs.
- Prefer a projection; charge only where the columns are used; reuse the existing claim and projection helpers.
- A list endpoint that parses N wide rows is worse than one read: measure it.
- No migration expected (V169 belongs to HEL-568). Red first per changed path. A guard against a new uncharged
  whole-schema read if a cheap one is possible.
- HEL-2240 changes the create/config-edit response shape next: do not change that shape here.
