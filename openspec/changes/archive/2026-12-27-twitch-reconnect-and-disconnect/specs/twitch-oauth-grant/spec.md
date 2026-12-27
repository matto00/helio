## ADDED Requirements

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
A user with a Twitch grant, usable or not, SHALL be able to disconnect it in Settings > Connected accounts whether or not `twitchSource` is on. The section SHALL say,
before the button is pressed, that existing Twitch sources stay but cannot be read until Twitch is connected again, that saved rows
stay, and, while the flag is off, that connecting again is not possible until it is on. Disconnect SHALL ask for a confirmation. A user without a
grant SHALL see no such section; when the status could not be read the section SHALL say so and offer Retry.

#### Scenario: Disconnect while the flag is off
- **WHEN** a connected user whose flag is off confirms Disconnect in Settings
- **THEN** the grant and both credentials are deleted, a revoke is sent as before, and the section says Twitch is disconnected

#### Scenario: Never connected
- **WHEN** a user without a Twitch grant opens Settings, with the flag on or off
- **THEN** no Connected accounts section is shown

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
