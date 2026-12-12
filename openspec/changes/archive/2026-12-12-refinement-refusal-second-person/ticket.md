# HEL-2089: Refinement drawer refusal message is worded in the third person

## Description

When HEL-2007's host gate refuses a refinement (for example, a public API the user named but did not paste), the drawer's message talks about the user in the third person. It should address the user directly, in the same voice as the rest of the app's messages.

Found during HEL-2007; filed by owner triage on 2026-12-11.

## Acceptance Criteria

- The refusal reads in the second person. Its test asserts the new wording, and the wording stays value-free (no host is echoed back).

## Owner ruling (2026-12-12, ticket-drift escalation, answer `proceed-as-written`)

On main the host refusal names `host:port` (HEL-2007 design D5) and the same string is both the model's repair prompt and the
`422` body the drawer shows verbatim. The owner chose to drop the host from the user-facing text:

- The gate returns two texts. The model repair text keeps `host:port`, so HEL-2007's repair-path test stays valid.
- The user text is in the second person and names no host. It is used only for the final `422` the drawer shows, on all three
  branches (REST host, SQL host, SQL TLS).
- `RefinementWiredHostGateSpec:138` and the matching user-message assertions flip to absence. HEL-2090's checks that the SQL
  database, user and password are absent stay green.
- The `conversational-refinement` spec gets a delta.
