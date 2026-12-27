# rest-oauth2-client-credentials Specification

## Purpose
How a REST Connector signs in with OAuth 2.0 client credentials: its settings, how access tokens are fetched, reused and replaced, where
the client secret may be sent, and what people, agents and logs can see.

## Requirements

### Requirement: A REST Connector can use OAuth2 client credentials
A `rest_api` Connector SHALL accept `config.authType: "oauth2_client_credentials"` with a `config.clientCredentials` block of `tokenUrl`, `clientId`, optional `scope` and
`clientAuth` (`basic`, the default, or `body`), and the client secret as `credential`. The token URL MUST be `https`, without user-info, query or fragment, and MUST pass the
egress policy, and the base URL MUST be `https`. A config key outside the documented set MUST be refused with a `400` that names the key and never its value. The auth types that existed before SHALL behave as before.

#### Scenario: Create a client-credentials Connector
- **WHEN** an owner creates a `rest_api` Connector with a valid block and a client secret
- **THEN** it is stored, the secret only as an encrypted credential, and the response holds the block and no secret

#### Scenario: A secret in the config is refused
- **WHEN** the config or its block carries an extra key such as `clientSecret`
- **THEN** the answer is `400`, nothing is stored, and the value appears in neither the answer nor a log line

#### Scenario: An unsafe token URL is refused
- **WHEN** the base URL is not `https`, or the token URL is not `https`, has user-info, a query or a fragment, or resolves to a disallowed address
- **THEN** the answer is `400` and nothing is stored

### Requirement: Access tokens are fetched, reused and replaced without user action
Before a read, the system SHALL use an unexpired access token of the Connector's current settings and credential, or fetch one from the token URL through the guarded outbound client, and SHALL send it as
`Authorization: Bearer` on every request of the read, each page included. Access tokens MUST NOT be written to storage. Concurrent reads of one Connector on one instance SHALL share one fetch. A token whose reply gives no usable
`expires_in` SHALL be treated as living 5 minutes. A redirect from the token URL MUST NOT be followed.

#### Scenario: Reads reuse a token and replace an expired one
- **WHEN** two reads run while a token is fresh, and a third after it expired
- **THEN** the token URL is called once for the first two and once more for the third, and all three return rows

#### Scenario: Concurrent reads fetch once
- **WHEN** several reads of one Connector start together with no cached token
- **THEN** the token URL receives one request

#### Scenario: An edit or rotation never serves an old token
- **WHEN** the client secret or a sign-in setting is replaced, even while a fetch for the old ones is in progress
- **THEN** every read that starts afterwards uses a token fetched with the new ones

#### Scenario: Both client authentication forms
- **WHEN** `clientAuth` is `basic`, or `body`
- **THEN** the id and secret travel form-encoded in the Basic header, or as form fields, and never in both

### Requirement: A refused token is replaced once
When the API answers `401`, the system SHALL drop that token. If the token came from the cache and no page has completed, it SHALL repeat the read once with a new token, within the read's existing time limit. It MUST NOT retry more than once.

#### Scenario: A cached token was revoked
- **WHEN** the API answers `401` to a cached token and accepts a new one
- **THEN** the read succeeds after exactly one more token request

#### Scenario: The API refuses every token
- **WHEN** the API answers `401` to the new token as well
- **THEN** the read fails with the API's `401` after at most two API requests

### Requirement: The client secret is sent only where its owner chose
Changing `clientCredentials` or the origin (scheme, host, port) of the base URL of such a Connector SHALL require the client secret in the same request, through the credential rotation operation, and SHALL be applied with it atomically. An update without the secret
that changes either MUST be refused with `400`, for a pending Connector too. The auth type MUST NOT change into this type, nor from it to anything but `none`; the auth type of a pending one MUST NOT change at all. An update whose config leaves out `authType`, or gives a value that is not a string, MUST be refused with `400` and MUST NOT be read as `none`. An update or rotation that loses a race with another change of these fields MUST write nothing and answer `409`.

#### Scenario: Update refuses a new destination
- **WHEN** an owner patches the token URL, the client id or a base URL on another origin
- **THEN** the answer is `400`, the row is unchanged and no request is sent to the new address

#### Scenario: A pending Connector keeps what its link described
- **WHEN** the completion page has been opened for a pending client-credentials Connector, and a patch then changes its auth type to `none`, its token URL or its base URL's origin
- **THEN** the patch is refused with `400`, and the secret the person submits is bound to the settings the page showed

#### Scenario: A config without an auth type is refused
- **WHEN** an owner patches such a Connector, pending or not, with a config that has no `authType`, or one that is not a string
- **THEN** the answer is `400`, and the auth type, settings and secret stay as they were

#### Scenario: Update allows harmless edits
- **WHEN** an owner patches the name, the default headers or the base URL's path on the same origin
- **THEN** the update succeeds and the stored secret still works

#### Scenario: Re-key with new settings
- **WHEN** an owner sends a new client secret with new settings to the rotation operation
- **THEN** all of it is applied together, the old secret is deleted, and the next read signs in at the new token URL with the new secret

#### Scenario: Changing to no auth
- **WHEN** an owner patches such a Connector, not pending, to `authType: "none"`
- **THEN** its secret and its sign-in settings are deleted and later reads send no `Authorization` header

### Requirement: Sign-in failures are clear and reveal nothing
A failed token fetch SHALL give one of a fixed set of messages, the same in a source create (`fetchError`), a preview, a refresh, a connection test and a pipeline run. The system MUST NOT put any text of the token URL's reply, the client secret or an access token in a
response, a log line, a stored error, an audit event or an MCP result. Malformed reply headers are not written to the log.

#### Scenario: Wrong client secret on source create
- **WHEN** a source is created and the token URL answers `invalid_client`
- **THEN** the source is created with that fixed message in `fetchError`, not a `500`

#### Scenario: A run shows the message
- **WHEN** a pipeline run reads such a source and the token URL refuses the client
- **THEN** the run's error names the source and holds the same message, not a generic one

#### Scenario: An error body that echoes the secret
- **WHEN** the token URL or the API answers an error that repeats the secret or the token
- **THEN** neither value appears in any response, run error or log line

### Requirement: An agent prepares the Connector and a person gives the secret
The pending-Connector route and the MCP `create_connector` tool SHALL accept the `clientCredentials` block and MUST NOT accept the secret. The completion page SHALL ask for the client secret and, before it is submitted, SHALL show the origin of the token URL, which gets the secret, and the origin of the base URL, which gets the access token, and say which gets which. It MUST NOT offer the submit when either is missing. The addresses shown MUST be the ones in use when the secret is submitted. Text chosen by whoever prepared the Connector MUST stand in its own labelled place, after both addresses, and never inside a sentence of the page.

#### Scenario: Completion through the link
- **WHEN** an agent creates a pending client-credentials Connector and a person opens its completion link
- **THEN** the page names both origins and what each one gets, and after the person submits the secret the Connector can be read

#### Scenario: Two different addresses
- **WHEN** the token URL is `https://login.example.test/token` and the base URL is `https://api.example.test/v1`
- **THEN** the page says that the client secret goes to `https://login.example.test` and the access token to `https://api.example.test`

#### Scenario: A client ID that reads like a sentence
- **WHEN** the client ID contains words that name another address
- **THEN** both real addresses stand before it under their own labels, and the client ID stands only under its own label

### Requirement: The connector forms support client credentials
The create form and the inline setup SHALL offer the type with its fields. The edit form SHALL show the settings without the secret and SHALL offer one action that changes them together with a newly entered secret.

#### Scenario: Create in the app
- **WHEN** a user picks "OAuth 2.0 client credentials" and fills in the fields
- **THEN** the Connector is created and listed as "OAuth client credentials", and the secret is not shown again

#### Scenario: Change sign-in settings in the app
- **WHEN** a user changes the token URL without entering a client secret
- **THEN** the form cannot be submitted
