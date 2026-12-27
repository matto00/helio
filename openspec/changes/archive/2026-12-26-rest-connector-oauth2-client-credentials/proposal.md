## Why

Many APIs only accept short-lived OAuth2 access tokens. Today a REST Connector can hold a static bearer token or API key, so such an API stops
working as soon as the pasted token expires.

## What Changes

- A REST Connector can use a new auth type, `oauth2_client_credentials`: token URL, client id, client secret, optional scope, and how the client
  signs in at the token URL (Basic header or request body).
- Helio fetches an access token when a read needs one, keeps it in memory, replaces it before it expires, and retries once with a new one when
  the API answers 401.
- Changing the token URL, the client id, any other sign-in setting or the origin of the base URL needs the client secret again, in one operation.
- Clear, fixed messages when sign-in fails, in every place a read reports an error.
- The connector forms, the completion page and the MCP `create_connector` tool support it.

## Capabilities

### New Capabilities

- `rest-oauth2-client-credentials`: configuration, token handling, secret protection, errors and UI of the new auth type.

### Modified Capabilities

- `connectors/connector-management`: the update and rotate scenarios gain the rules of the new auth type.

## Impact

Backend: `domain/connectors` (auth shape, resolver, driver), `services/oauth` (new), `services/sources` (connector rules, completion),
`ConnectorRepository`'s package (one new class), `Main`. Frontend: `features/connectors`. `helio-mcp`: `create_connector`. Contract: `schemas/sources`,
the helio-api-contract skill, connectors README, `docs/secrets-inventory.md`. No database migration and no new environment variable.
