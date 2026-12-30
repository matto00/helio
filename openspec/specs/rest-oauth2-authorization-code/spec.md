# rest-oauth2-authorization-code Specification

## Purpose
Letting the owner of a REST Connector sign in at a provider with the OAuth 2.0 authorization-code flow, and reading with that sign-in: settings, state and PKCE, renewal, messages, secret protection, the agent path and the forms.

## Requirements

### Requirement: A REST Connector can sign its owner in at a provider
A `rest_api` Connector SHALL accept `config.authType: "oauth2_authorization_code"` with a `config.authorizationCode` block of `authorizationUrl`, `tokenUrl`,
`clientId`, optional `scope` and `clientAuth` (`basic`, the default, or `body`), and a required client secret as its credential. Both URLs and the base URL MUST be
`https`. The authorization URL MAY have a query but MUST NOT set a parameter that Helio sets or that could replace the request. An unknown key MUST be
refused with `400` naming the key and never its value.

#### Scenario: Create
- **WHEN** a user creates such a Connector with valid settings and a client secret
- **THEN** it is stored, the response holds the settings and `signIn.state: "needs_sign_in"`, and the secret is in no response

#### Scenario: An unsafe address is refused
- **WHEN** the authorization URL or the token URL is not `https`, has user info or a fragment, or the token URL resolves to a disallowed address
- **THEN** the answer is `400` and nothing is stored

#### Scenario: A reserved parameter is refused
- **WHEN** the authorization URL's query sets `redirect_uri`, `state` or another reserved parameter, in any letter case
- **THEN** the answer is `400` naming the parameter

### Requirement: The redirect address comes from the server's settings
The system SHALL use one redirect address, the configured public API origin followed by `/api/connectors/oauth/callback`, SHALL never derive it from a request, and SHALL show it to be copied. When the API origin or the app origin is not
configured the server SHALL start normally, SHALL refuse to create, prepare or start a sign-in of this type with `503`, and the form SHALL say why instead of offering the fields.

#### Scenario: Copy the address
- **WHEN** a user picks the type on a configured server
- **THEN** the form shows the redirect address and a way to copy it

#### Scenario: A server without the setting
- **WHEN** a user picks the type on a server without the API origin
- **THEN** the form says that signing in is not set up on this server and names the missing settings, and the Connector cannot be created

#### Scenario: A forged Host header
- **WHEN** start is called with another `Host`
- **THEN** the redirect address in the authorization URL is unchanged

### Requirement: The owner signs in with a single-use state and PKCE
Only the Connector's owner, in a signed-in browser session, SHALL be able to start and finish a sign-in. A state SHALL belong to one user, one Connector and the settings it
was issued for, expire after 5 minutes and be spent by its first use. The authorization request SHALL use PKCE S256. The code SHALL be sent only to that Connector's token URL.

#### Scenario: Sign in and read
- **WHEN** the owner allows access and the browser returns with a valid state and code
- **THEN** the Connector shows `signed_in`, and a source on it reads rows with the token

#### Scenario: A state that is not usable
- **WHEN** the callback gets a state that is unknown, expired, already used, issued to another user, or issued before the settings changed
- **THEN** the status is `invalid_state`, no request goes to a token URL, and another user's state still works for that user

#### Scenario: Two Connectors with different providers
- **WHEN** sign-ins of two Connectors are open and one's state and code come back
- **THEN** the code goes only to that Connector's token URL, with that Connector's client

#### Scenario: Declined or failed at the provider
- **WHEN** the provider returns an error, or refuses the code
- **THEN** no sign-in is stored, and the user sees a fixed message with none of the provider's text

#### Scenario: Signed out before the browser returns
- **WHEN** the callback is opened without a valid session cookie, with or without a personal access token in a header
- **THEN** the status is `signed_out` and the state is not spent

#### Scenario: An access token cannot start a sign-in
- **WHEN** a personal access token calls start
- **THEN** the answer is `403` and no state is issued

### Requirement: The callback does not leak the code or the state
The callback SHALL answer every outcome with a redirect to a fixed page of the configured app, carrying only a status from a fixed list, with `Cache-Control: no-store` and `Referrer-Policy: no-referrer`, except that it SHALL answer a fixed `503` on a server where signing in is not set up. No log line SHALL hold the code or the state.

#### Scenario: Return from the provider
- **WHEN** the browser opens the callback with a code and a state
- **THEN** it is redirected to the app's Connectors page with a status only, and no log line at any level holds either value

### Requirement: Access tokens are renewed unseen, one at a time
The system SHALL renew an access token before it can expire during a read, with at most one renewal per Connector in progress across all backend instances. A returned refresh token SHALL
replace the stored one; without one the stored one SHALL be kept. A token with no known lifetime SHALL be used until it is refused.

#### Scenario: Expired token
- **WHEN** a source is read and the access token has expired
- **THEN** the read returns rows and the user sees no message

#### Scenario: Simultaneous reads on two instances
- **WHEN** reads on two instances find the same expired token and the provider accepts each refresh token once
- **THEN** the provider gets exactly one renewal request and every read succeeds

#### Scenario: The reply is lost
- **WHEN** the provider has replaced the refresh token and its reply is lost
- **THEN** the next read ends with the sign-in message, and later reads send the provider nothing

#### Scenario: Removed during a renewal
- **WHEN** the owner disconnects, re-keys or deletes the Connector while a renewal is in progress
- **THEN** no sign-in or token is stored afterwards

### Requirement: A refused token is renewed at most once in ten minutes
When the API answers 401 to a stored token before any page is complete, the system SHALL repeat the read once with a newer token: one that is already stored, one whose renewal is due or in progress, or one it renews for this read. It SHALL NOT start a renewal because of a 401 when a 401 already caused one for
this Connector in the last 10 minutes. A token refused right after its renewal SHALL be kept. A read that has no newer token to use SHALL end with a fixed
message, and the Connector SHALL show that a sign-in is needed until a read with it succeeds or its owner signs in.

#### Scenario: The API refuses a token that can be renewed
- **WHEN** the API answers 401 to a stored token and accepts the renewed one
- **THEN** the read succeeds, with two API requests and one renewal

#### Scenario: Two reads refused at the same time
- **WHEN** two reads, on one instance or two, send the same stored token, both get a 401, and the API accepts the renewed token
- **THEN** both reads succeed with exactly one renewal, and the Connector shows `signed_in`

#### Scenario: The renewed token is refused as well
- **WHEN** one source's endpoint always answers 401 and it is read twice in a row
- **THEN** the first read makes two API requests and one renewal, the second one API request and no renewal

#### Scenario: Two sources on one Connector
- **WHEN** one source's endpoint always answers 401 and another source on the same Connector is read afterwards
- **THEN** the other source reads its rows with the stored token and without a renewal, and the Connector shows `signed_in` again

#### Scenario: A revoked token that cannot be renewed
- **WHEN** a token without a refresh token and without a known lifetime is revoked and a source is read
- **THEN** the read ends with the message, and the Connector shows `needs_sign_in`

### Requirement: A lost sign-in asks to sign in again
When the provider says the grant is invalid, or an access token expired and cannot be renewed, reads SHALL fail with a fixed message saying that the Connector's owner can sign in again and
where, in a create, a preview, a connection test, a dry run and manual, scheduled and automatic runs. Any other failure at the token URL SHALL keep the sign-in.

#### Scenario: Revoked at the provider
- **WHEN** a pipeline run needs a renewal and the provider answers `invalid_grant`
- **THEN** the run's error holds the message, the Connector shows `needs_sign_in`, and later runs send the provider nothing

#### Scenario: A wrong client secret
- **WHEN** a renewal is answered with `invalid_client`
- **THEN** the message says to check the client settings, and the sign-in is kept

### Requirement: Secrets and tokens stay with the addresses they were given for
A change of the authorization URL, token URL, client id, scope or base-URL origin SHALL need the client secret again and SHALL end the sign-in and every open sign-in attempt in the same transaction. A sign-in
SHALL never be used with settings or a base-URL origin other than those it was made for. A personal access token MUST NOT move any of the three addresses to another origin. The access token SHALL be sent only to the base URL's origin.

#### Scenario: Re-key to another address
- **WHEN** the owner sends a new token URL or base URL with the client secret
- **THEN** the old sign-in and its tokens are deleted, and the Connector needs signing in

#### Scenario: Only the client secret changes
- **WHEN** the owner replaces the client secret and nothing else
- **THEN** the sign-in is kept and the next renewal uses the new secret

#### Scenario: A read overlaps a re-key
- **WHEN** a read loaded the Connector before a re-key and its sign-in after it
- **THEN** the read says that the connector changed and to try again, and no token is sent

#### Scenario: A sign-in left from other settings
- **WHEN** the stored sign-in was made for settings the Connector no longer has, and the Connector is not changing
- **THEN** reads say to sign in again, the Connector shows `needs_sign_in`, and no token is sent

#### Scenario: A redirect or a page on another origin
- **WHEN** the API answers with a redirect, or names a next page on another origin
- **THEN** the read fails and the token is not sent there

### Requirement: Nothing secret is shown
The client secret and all tokens SHALL be stored encrypted. The client secret, tokens, authorization codes and PKCE verifiers SHALL NOT appear in a response, a log line at any level, a stored error or an MCP result. The state SHALL
appear only in the authorization URL given to its owner.

#### Scenario: Echoing servers
- **WHEN** the token URL or the API answers errors that repeat the secret, the code or a token, with DEBUG logging on
- **THEN** none of them is in any response, run error or log line

### Requirement: An agent prepares the Connector and only a person finishes it
The pending-Connector route and the MCP `create_connector` tool SHALL accept the `authorizationCode` block and MUST NOT accept the secret. Before the client secret is typed, the completion page SHALL show the origin where the person signs in, the origin the client
secret goes to, the origin the access token goes to and the redirect address, and it MUST NOT offer the field when an origin is missing. The addresses shown MUST be the ones in use when the secret is submitted. Text the agent chose MUST stand in its own labelled place after them. Submitting the secret SHALL NOT
sign in, and the page SHALL say that the owner still has to. An agent MUST NOT be able to start or finish a sign-in, or to see the secret, a token, a code or a state.

#### Scenario: From the agent to the first read
- **WHEN** an agent prepares such a Connector, a person submits the client secret through the link, and the owner signs in
- **THEN** the page has named all three origins and what each gets, and a source on the Connector reads rows

#### Scenario: After the client secret
- **WHEN** the person has submitted the client secret
- **THEN** the page says that the owner signs in on the Connectors page to finish, and a read says that the connector is not signed in

#### Scenario: A secret in the agent's request
- **WHEN** the block, or the request beside it, holds a client secret or any other unknown key
- **THEN** it is refused, the key is named without its value, and nothing is stored

#### Scenario: The address cannot move under the link
- **WHEN** the agent changes an address of the pending Connector after the person opened the link
- **THEN** the change is refused, and the secret is bound to the addresses the page showed

#### Scenario: The address moves after completion
- **WHEN** an access token tries to change an address of the completed Connector
- **THEN** the answer is `403`, and the secret and the sign-in stay with the old address

### Requirement: The connector forms support signing in
The create forms SHALL offer the type. The edit dialog SHALL show the sign-in state and offer sign in, sign in again and disconnect, and before the browser leaves it SHALL name the
origins that the user, the client secret and the access token go to. The connector list SHALL show when a sign-in is needed, whether it was never made, has ended or was last refused by the API. Agents SHALL see that a sign-in is needed.

#### Scenario: Create in the app
- **WHEN** a user creates such a Connector on the Connectors page
- **THEN** the sign-in section opens, and the list shows "OAuth sign-in" and that a sign-in is needed

#### Scenario: Disconnect
- **WHEN** the owner disconnects
- **THEN** the tokens are deleted, the Connector and its sources stay, and its reads say it is not signed in

#### Scenario: An agent lists connectors
- **WHEN** an agent lists connectors and one needs signing in
- **THEN** its entry says so and holds no settings and no token

### Requirement: The edit form serves a sign-in that is still to be set up
The edit form of a Connector of this type SHALL show the redirect address with a way to copy it, also while the Connector is
pending. On a server that is not configured for signing in it SHALL say so instead. A name changed in that form but not saved SHALL
survive a sign-in started from it: when the browser returns with any outcome, the form SHALL be open again with that name, still
unsaved, unless the user was signed out of Helio meanwhile. The name SHALL NOT be saved by signing in, SHALL be kept for that user only and for at most 15 minutes, and nothing else
typed in the form SHALL be kept.

#### Scenario: The owner of an agent-prepared Connector
- **WHEN** the owner opens the edit form of a Connector an agent prepared, before or after its completion
- **THEN** the redirect address is shown and can be copied

#### Scenario: A name not saved yet
- **WHEN** the user changes the name, picks "Sign in" and comes back from the provider
- **THEN** the edit form is open with the changed name, and the stored name is unchanged until the user saves

#### Scenario: No unsaved name
- **WHEN** the user signs in without having changed the name
- **THEN** the return shows the outcome on the Connectors page and opens no form
