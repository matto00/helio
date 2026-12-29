## Why

Many APIs only give a person's data to an app that person has signed in to. A REST Connector can hold a static token or sign in as itself
(HEL-595), but it cannot send a user to a provider to grant access.

## What Changes

- A REST Connector can use a new auth type, `oauth2_authorization_code`: authorization URL, token URL, client id, client secret, optional scope.
- Its owner signs in at the provider from the Connectors page, with a single-use state and PKCE. The form shows the redirect address to register.
- Helio stores the tokens encrypted, renews the access token before it expires, one renewal at a time across backend instances, and reads with it.
- A Connector shows whether it is signed in. A lost sign-in reads as "sign in again" everywhere a read reports an error, pipeline runs included.
- Changing an address, the client id or the scope needs the client secret again and ends the sign-in.
- An agent can prepare such a Connector; a person gives the client secret through the completion link, and only the owner can sign in.
- A new optional setting, `HELIO_API_URL`, set in both production deploy paths. There is no feature flag (owner's answer).

## Capabilities

### New Capabilities

- `rest-oauth2-authorization-code`: configuration, sign-in, token handling, secret protection, agent path, errors and UI of the new auth type.

### Modified Capabilities

- `connector-spi`: the auth-type vocabulary gains the type.
- `connector-brands`: the `rest_api` brand offers it.
- `rest-api-connector`: the access token is injected as a Bearer header.
- `connectors/connector-management`: rotation accepts the new type's settings.
- `connectors/pending-connector-handoff`: the completion page names three origins for the type.
- `mcp-data-source-tools`, `workspace-context-assembly`: connector entries say when a sign-in is needed.

## Impact

Backend: `domain/connectors`, `services/oauth`, `services/sources`, `infrastructure/persistence` (two new tables, V177), connector routes, `Main`.
Frontend: `features/connectors`. `helio-mcp`: `create_connector` and the connector list. Deploy files: one environment variable each. Contract:
`schemas/`, the helio-api-contract and helio-env-vars skills, connectors README, `docs/secrets-inventory.md`, `docs/user-reference-inventory.md`.
No new dependency.
