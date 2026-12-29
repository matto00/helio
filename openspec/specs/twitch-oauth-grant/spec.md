# twitch-oauth-grant Specification

## Purpose
Connecting, refreshing, validating and disconnecting a user's Twitch account, with its tokens encrypted and never shown.

## Requirements

### Requirement: Connect a Twitch account
A signed-in user SHALL be able to connect one Twitch account through Twitch's authorization-code flow with a single-use, user-bound
`state` and PKCE S256. The consent URL SHALL request exactly the scope `moderator:read:followers`. `POST /api/twitch/oauth/start` SHALL
refuse a personal access token with `403`. The callback SHALL store a grant only when the state is valid for the signed-in user and Twitch's
validation of the new token names Helio's client id and that scope. It SHALL answer every outcome with a redirect that carries only a fixed
status code, except that it SHALL answer a fixed `503` when the flow is not configured.

#### Scenario: Successful connection
- **WHEN** the user allows access and Twitch redirects to the callback with a valid state and code
- **THEN** the browser goes to `/home?twitch=connected` and `GET /api/twitch/oauth` answers `connected: true` with the channel's login

#### Scenario: Declined or incomplete consent
- **WHEN** the user declines, or the granted scopes lack `moderator:read:followers`
- **THEN** no grant is stored and the redirect carries `access_denied` or `scope_not_granted`

#### Scenario: Foreign or reused state
- **WHEN** the callback receives a state that is unknown, expired, already used or issued to another user
- **THEN** the redirect carries `invalid_state` and Twitch is not called

### Requirement: Tokens are encrypted and never shown
Access and refresh tokens SHALL be stored only as envelope-encrypted credentials readable by their owner. No token, authorization code, PKCE
verifier or client secret SHALL appear in a response, a log line or an error message.

#### Scenario: No leak on any path
- **WHEN** connecting, refreshing, validating, reading and disconnecting succeed and fail in every tested way with DEBUG logging on
- **THEN** no response body, stored error or log line contains any of those values

### Requirement: Expired tokens refresh once, unseen
A read that finds its access token expired or refused SHALL refresh it and continue. At most one refresh per grant SHALL be in progress at a
time across all backend instances, from before the request to Twitch until the new tokens are stored. Other reads SHALL wait for its result
within their own time limit. The refresh token Twitch returns SHALL replace the stored one.

#### Scenario: Expired token
- **WHEN** a source is read and the stored access token has expired
- **THEN** the read returns rows and the user sees no message

#### Scenario: Simultaneous reads on two instances
- **WHEN** several reads on two backend instances find the same expired token while Twitch accepts each refresh token only once
- **THEN** Twitch receives exactly one refresh request and every read succeeds

#### Scenario: Disconnect during a refresh
- **WHEN** the user disconnects while a refresh is in progress
- **THEN** no grant or credential is stored afterwards

#### Scenario: The process dies before the new token is stored
- **WHEN** a backend stops after Twitch has replaced the refresh token and before the new one is stored, and sources are read again later
- **THEN** the first such read ends with the reconnect message and later reads send Twitch no request

### Requirement: A revoked grant asks for reconnection
When Twitch says the refresh token is invalid, the stored tokens SHALL be deleted, and that read and every later one SHALL fail with a message
telling the user to reconnect, until they do. Any other token failure, a network failure and a server error included, SHALL keep the grant.

#### Scenario: Revoked at Twitch
- **WHEN** the user has removed Helio on Twitch and a source is read twice
- **THEN** both reads fail with the reconnect message and the status route answers that a reconnect is needed

#### Scenario: Server misconfiguration
- **WHEN** Twitch refuses a refresh because of the client id or secret
- **THEN** the read fails as unavailable and the grant is kept

### Requirement: Tokens are validated hourly
While the backend runs, every unexpired stored access token whose owner has `twitchSource` on SHALL be validated with Twitch at least hourly, as far as Twitch answers.
A token whose last validation is over an hour old SHALL be validated before a read uses it. Each check SHALL be claimed in the database, so that two
instances never make the same one, and SHALL release its claim when it ends, whatever its outcome. Checks that are due together SHALL be spread out, at most
50 a minute per instance. With no Twitch settings, no grant, or the flag off for the owner there SHALL be no background check.

#### Scenario: Idle but unexpired token
- **WHEN** an hour passes since a token was last validated and no source was read
- **THEN** the background check validates it, once across all instances

#### Scenario: Refused at validation
- **WHEN** Twitch answers a validation with its invalid-token `401`
- **THEN** one refresh is attempted, reads waiting for that validation wait for the refresh and share its result, and only if Twitch refuses the
  refresh token does the grant need a reconnect

#### Scenario: Twitch cannot answer
- **WHEN** a validation times out or gets a `5xx`
- **THEN** the grant is unchanged, the check is made again later, and a read that starts after the failure makes its own check at once

#### Scenario: Flag off for the owner
- **WHEN** a stored token is due and `twitchSource` is off for its owner
- **THEN** no background check is sent, and once the flag is on again the next read validates or refreshes the token first

### Requirement: Disconnect and user deletion remove the grant
`DELETE /api/twitch/oauth` SHALL delete the grant and both credentials, work while the feature flag is off, answer `204` whether or not Twitch
can be reached, and ask Twitch to revoke the access token. Deleting the user row SHALL remove the grant, its states, its credentials and the user's Twitch
sources, wherever the database allows that delete (it refuses one while the user owns a pipeline). Nothing Twitch-specific SHALL outlive the user's pipelines and user row.

#### Scenario: Disconnect
- **WHEN** the user disconnects
- **THEN** no Twitch grant or credential row of that user remains, a revoke request is sent, and later reads say Twitch is not connected

#### Scenario: User without pipelines deleted
- **WHEN** a user with a Twitch grant and Twitch sources but no pipeline is deleted
- **THEN** no grant, state, credential or source row of that user remains

#### Scenario: User with saved follower rows deleted
- **WHEN** a user's pipeline has saved follower rows, and first that user's pipelines and then the user are deleted
- **THEN** no snapshot, history, source, grant, state or credential row of that user remains

### Requirement: Missing settings make the feature unavailable
The backend SHALL start without any Twitch setting. While one is missing the `twitchSource` flag SHALL resolve off for every tier.

#### Scenario: No settings
- **WHEN** the backend starts with no Twitch client id, secret or redirect URI
- **THEN** it serves requests as before and the Twitch start route answers `403 FEATURE_OFF`

### Requirement: Reconnect from the source's page
While `twitchSource` is on for the owner, the page of a Twitch source SHALL offer Reconnect or Connect when its grant is missing, needs a
reconnect or belongs to another Twitch account, saying which channel the source reads. It SHALL offer nothing when the grant is usable for that
source. After a preview or refresh on that page fails, the grant's state SHALL be read again. Starting from that page, the user SHALL return to
that same page whatever the outcome, and the outcome SHALL be told. The return address SHALL be built by the app from the source's id, never
taken from a request or stored as a path.

#### Scenario: Revoked access
- **WHEN** the owner opens a Twitch source whose grant needs a reconnect, presses Reconnect Twitch and allows access
- **THEN** they are back on that source's page, told that Twitch is connected, and a preview returns rows

#### Scenario: Revocation found by a preview
- **WHEN** the page was opened while the grant still read as connected and a preview fails because Twitch revoked it
- **THEN** Reconnect Twitch appears without reloading the page

#### Scenario: Declined
- **WHEN** the user declines at Twitch after starting from a source's page
- **THEN** they are back on that page, told that access was declined, and can try again

#### Scenario: Another account connected
- **WHEN** the connected account is not the one the source was created with
- **THEN** the page names both channels, says that sources of the other account stop working after the change, and offers Reconnect

#### Scenario: Renamed channel
- **WHEN** the connected account is the source's own account with a new login
- **THEN** the page offers no reconnect

#### Scenario: Altered return record
- **WHEN** the saved record's source id is not a UUID, or the record belongs to another user or is over 15 minutes old
- **THEN** the user stays on Home and is not sent to any address taken from the record

### Requirement: Disconnect in Settings
A user with a Twitch grant, usable or not, SHALL be able to disconnect it in Settings > Connected accounts whether or not `twitchSource` is on. Its row SHALL say,
before the button is pressed, that existing Twitch sources stay but cannot be read until Twitch is connected again, that saved rows
stay, and, while the flag is off, that connecting again is not possible until it is on. Disconnect SHALL ask for a confirmation. A user without a
Twitch grant SHALL see no Twitch row, and without a grant of any provider no such section; when the status could not be read the row SHALL say so and offer Retry.

#### Scenario: Disconnect while the flag is off
- **WHEN** a connected user whose flag is off confirms Disconnect in Settings
- **THEN** the grant and both credentials are deleted, a revoke is sent as before, and the section says Twitch is disconnected

#### Scenario: Never connected
- **WHEN** a user without a Twitch grant opens Settings, with the flag on or off
- **THEN** no Twitch row is shown, and no Connected accounts section when no other provider has a grant

#### Scenario: Disconnect fails
- **WHEN** the request fails
- **THEN** the section says so and still offers Disconnect

### Requirement: Grant status while the flag is off
`GET /api/twitch/oauth` SHALL answer the caller's own grant status whether or not `twitchSource` is on, without calling Twitch or
decrypting a token. When a grant row exists the answer SHALL carry its `login` and `broadcasterId`.

#### Scenario: Flag off, connected
- **WHEN** the flag is off for a connected user and the app asks for the status
- **THEN** the answer is `200` with `connected`, `login` and `broadcasterId`, and Twitch receives nothing

#### Scenario: Flag off, never connected
- **WHEN** the flag is off for a user without a grant
- **THEN** the answer is `200` with `connected: false` and `reconnectNeeded: false`
