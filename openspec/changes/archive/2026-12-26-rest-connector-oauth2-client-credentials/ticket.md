# HEL-595: REST OAuth2 token handling (client-credentials + auth-code, refresh + storage)

## Description

Many APIs require OAuth2. Scope of THIS change after the split approved on 2026-12-25: the client-credentials grant (a server signs in as
itself) for a REST Connector. The authorization-code grant (a user grants access) moves to its own ticket, which comes after HEL-2257 and
this one.

The ticket was written when auth lived on the source. It lives on the Connector now, so it maps as follows:

| Ticket text | Today |
| --- | --- |
| `RestApiAuth.OAuth2` variant in `domain/model.scala` | a new `ConnectorAuthType` and a settings block in `ConnectorAuthShape` (`connectors.config`) |
| client secret stored through HEL-460 | the Connector's `connector_credentials` row (envelope encryption, HEL-536) |
| tokens stored | access tokens are kept in memory only, never written; client credentials has no refresh token |
| `redactRestAuth`, `DataSourceConfigCodec` | not involved: a source holds only `connectorId`; the Connector response has no credential field |
| fetch-error envelope (HEL-468) | `CreateSourceResponse.fetchError` |

## Acceptance criteria

1. A REST source whose Connector uses client credentials fetches a token and reads data; the token is replaced on expiry with no user action.
2. The access token is sent as a Bearer header on every request of a read, each page included.
3. The client secret and access tokens never appear in an API response, a log line, an error, an audit row or an MCP result.
4. An auth failure on source create gives `fetchError`, not a 500, and a run, preview, refresh and connection test show the same clear message.
5. ScalaTest covers it with a local fake token endpoint; no real provider is called.
6. `none`, `bearer`, `api_key` and Google Sheets Connectors behave as before.
7. The stored secret is never sent to a token URL, client id or base-URL origin that was changed without giving the secret again.
8. A user can create, edit and re-key such a Connector in the app; an agent can prepare one through MCP but never handles the secret.

## Out of scope

The authorization-code grant, `audience`/`resource` and other extra token-request parameters, private-key or mTLS client authentication,
pagination, rate limits, response shaping.
