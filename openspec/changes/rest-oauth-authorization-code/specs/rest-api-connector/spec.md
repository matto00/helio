## MODIFIED Requirements

### Requirement: Auth injection
The `RestApiConnectorDriver` SHALL inject authentication into outgoing requests based on the
auth material stored on the source's *referenced Connector*, never on the source itself.
Supported types (the Connector's own stored shape): `none`, `bearer` (adds
`Authorization: Bearer <token>` header), `api_key` (adds a custom header or query parameter by
`name` and `value`, placement controlled by `in: "header"|"query"`), `oauth2` (the owner's Google
Sheets grant token as a Bearer header), `oauth2_client_credentials` (an access token fetched at the
Connector's token URL as a Bearer header; see `rest-oauth2-client-credentials`) and
`oauth2_authorization_code` (the access token of the Connector owner's sign-in as a Bearer header; see
`rest-oauth2-authorization-code`).

When the API key is placed in the query, the injected pair SHALL take precedence over any
source-configured query pair of the same name: every such source pair SHALL be removed before
the credential pair is appended, so the outgoing request never carries both. This mirrors the
existing auth-header-always-wins rule and SHALL survive the change from a single-value query
map to an ordered multi-valued list -- an append that left a source-supplied pair of the same
name in place would let a source shadow the credential on any server that reads the first
occurrence.

#### Scenario: Bearer token injected as Authorization header
- **WHEN** the source's Connector has stored credential auth `{ type: "bearer", token: "abc" }`
- **THEN** the outgoing HTTP request includes `Authorization: Bearer abc`

#### Scenario: API key injected as header
- **WHEN** the source's Connector has stored credential auth `{ type: "api_key", name:
  "X-Api-Key", value: "secret", in: "header" }`
- **THEN** the outgoing HTTP request includes `X-Api-Key: secret` header

#### Scenario: API key injected as query param
- **WHEN** the source's Connector has stored credential auth `{ type: "api_key", name: "key",
  value: "secret", in: "query" }`
- **THEN** the outgoing HTTP request URL includes `?key=secret`

#### Scenario: The injected query credential overrides a same-named source pair
- **WHEN** the Connector injects `key=secret` into the query and the source's `queryParams`
  contains `key=source-supplied`
- **THEN** the outgoing request carries `key=secret` once and does not carry
  `key=source-supplied`
