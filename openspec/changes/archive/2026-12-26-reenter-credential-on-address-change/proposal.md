## Why
A stored credential belongs to the address it was entered for. Today the edit form and `PATCH /api/connectors/:id` can move a Connector to another address without asking for its credential again (HEL-2274).

## What Changes
- `PATCH /api/connectors/:id` refuses a move to another origin (scheme, host or port) with a `400` while a credential is stored, and says how to do it. A path change on the same origin stays an ordinary edit.
- `PUT /api/connectors/:id/credential` accepts an optional `baseUrl`, so the new address and the credential for it are saved together.
- A personal access token cannot move a Connector that has a stored credential (`403`). **BREAKING** for a script that does so today; name, path, header, change-to-`none` and credential-only changes by token stay as they are.
- A pending Connector cannot move to another origin (`400`).
- An edit only writes the fields it names, so a rename cannot restore an older address, and the edit form sends only what changed.
- The edit form asks for the credential when the new address is on another origin.
- The page where a person completes a pending Connector names the address the credential will be sent to; the completion lookup returns it as `destination`.

## Capabilities

### New Capabilities
None.

### Modified Capabilities
- `connectors/connector-management`: the origin rule for update and rotation.
- `connectors-page-ui`: the edit form asks for the credential again.
- `connectors/pending-connector-handoff`: the completion page names the address.
- `connectors/connector-completion-token`: what a valid token's lookup returns.

## Impact
Backend: Connector service, repository, route and request type; the completion lookup's response and its JSON schema; a small shared origin comparison (the one HEL-595 also uses). Frontend: the edit Connector form and the completion page. Docs: the API contract reference. No migration, no new dependency. helio-mcp has no tool that edits a Connector, so it is unaffected.
