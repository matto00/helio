## MODIFIED Requirements

### Requirement: list_connectors MCP tool
The MCP server SHALL expose `list_connectors`, returning the caller's Connectors: `id`, `name`,
`kind`, `host` (the base host/origin only), `pending` and `needsSignIn` per entry. `needsSignIn` SHALL be true only for a
Connector whose owner has to sign in at a provider before it can be read. The credential SHALL NOT appear in
any form, including partially masked, truncated, or hashed. This tool is distinct from
`list_connector_types`, which lists connector *kind* capability metadata (no instances). The
tool description SHALL state plainly that credentials are never returned.

When the caller has no Connectors, the result SHALL additionally carry a message naming
`create_connector` as the way to obtain one, so an empty result is an actionable next step rather
than a dead end.

#### Scenario: Agent lists Connectors before authoring a source
- **WHEN** `list_connectors` is called
- **THEN** the result contains one entry per Connector visible to the caller, each with only
  `id`/`name`/`kind`/`host`/`pending`/`needsSignIn` — no credential field, masked or otherwise, appears anywhere in the
  JSON result

#### Scenario: No Connectors exist yet
- **WHEN** `list_connectors` is called by a caller with no Connectors
- **THEN** the result is an empty list, not an error
- **AND** the result carries a message naming `create_connector` as how to create one

### Requirement: Connectors surfaced in the MCP workspace-context fan-out
`helio-mcp/src/context.ts`'s `buildWorkspaceContext` (the client-side fan-out backing the
`get_workspace_context` MCP tool and the `helio://workspace/context` resource — confirmed to
never read the backend's own `WorkspaceContextResponse` internally) SHALL include a `connectors`
list in its returned context object: one entry per Connector visible to the caller, with only
`id`/`name`/`kind`/`host`/`pending`/`needsSignIn`. This is a distinct addition from the backend `WorkspaceContextResponse`
field of the same shape (used by the in-app assistant) — both surfaces gain a Connectors block,
independently, because they are independently assembled.

#### Scenario: MCP workspace context includes the caller's Connectors
- **WHEN** `get_workspace_context` (or `helio://workspace/context`) runs for a caller with one or
  more Connectors
- **THEN** the returned context object's `connectors` field contains one entry per Connector,
  each with exactly `id`/`name`/`kind`/`host`/`pending`/`needsSignIn` — no credential field of any kind, and no
  `config`/`defaultHeaders` value

#### Scenario: A failed connectors fetch degrades that section only
- **WHEN** the `GET /api/connectors` fan-out call fails during `buildWorkspaceContext`
- **THEN** `connectors` degrades to an empty list, mirroring the existing degrade-that-section-only
  behavior for the sibling `agentContext` preferences/memory fan-out calls (see
  `mcp-context-agent-block`'s "A failed preferences or memory fetch degrades that section only")
- **AND** the overall `get_workspace_context` call still succeeds with the rest of the workspace
  snapshot intact — a Connectors-fetch failure never propagates into a whole-call failure
