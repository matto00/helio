## MODIFIED Requirements

### Requirement: Tokens never on the wire

No response, response header or log line SHALL contain an access or refresh token. The status route SHALL answer only
whether the user is connected and, while `googleSheets` is on, the granted scopes and timestamps; disconnect SHALL delete
the grant and its tokens, whatever the state of the flag or of Google.

#### Scenario: Status after a grant
- **WHEN** a connected user with the flag on calls `GET /api/google-sheets/oauth`
- **THEN** the body has `connected: true`, the scopes and timestamps, and no token value

#### Scenario: Disconnect
- **WHEN** a user calls `DELETE /api/google-sheets/oauth`
- **THEN** the response is `204`, or the `200` of an unconfirmed end at Google, and the grant and both credential rows are gone

### Requirement: Disconnect Google Sheets in Settings

A user with a Google Sheets grant SHALL be able to disconnect it in Settings > Connected accounts whether or not `googleSheets` is on. The row SHALL
say, before the button is pressed, that existing Google Sheets sources stay but cannot be read until Google Sheets is connected again, that saved rows
stay, and, while the flag is off, that connecting again is not possible until it is on. Disconnect SHALL ask for a confirmation. It SHALL also say, beside the
button there and in Add source, that other Helio accounts that use the same Google account lose access to Google Sheets too and must reconnect. When
Google did not confirm that the access ended, the user SHALL be told so after the disconnect, in both places, with where to remove Helio at Google.
Each provider SHALL
have its own row; a user without any grant SHALL see no such section, and a status that could not be read SHALL be said in that provider's row with Retry.

#### Scenario: Disconnect while the flag is off
- **WHEN** a connected user whose flag is off confirms Disconnect in Settings
- **THEN** the grant and both credentials are deleted and the row says Google Sheets is disconnected

#### Scenario: Google does not confirm
- **WHEN** a user disconnects in Settings or in Add source and Google can't be reached
- **THEN** Google Sheets is disconnected in Helio, and the text says that Google did not confirm the end of the access and that the user can remove
  Helio in their Google Account

#### Scenario: Two providers
- **WHEN** a user has both a Twitch and a Google Sheets grant
- **THEN** the section has one row for each, and disconnecting one leaves the other

#### Scenario: Never connected
- **WHEN** a user without any grant opens Settings
- **THEN** no Connected accounts section is shown

## ADDED Requirements

### Requirement: Disconnect ends the access at Google

`DELETE /api/google-sheets/oauth` SHALL delete Helio's own copy of the grant and its tokens first, and SHALL then ask Google to revoke the refresh
token of the grant it deleted. It SHALL answer `204` when Google confirmed, when Google says the token is no longer valid, and when there was no grant
(Google is then not asked). In every other case, a token that can't be read included, it SHALL answer `200` with `{"endedAtGoogle": false}`. It SHALL
wait for Google at most 5 seconds, and nothing Google does or fails to do SHALL keep Helio's copy or make the request fail. The token SHALL travel in
the request body only, and neither it nor Google's reply SHALL reach an answer or a log line. A reconnect SHALL NOT revoke the grant it replaces.

#### Scenario: Google confirms
- **WHEN** a connected user disconnects and Google answers `200`
- **THEN** the answer is `204`, the rows are gone and Google was asked once, with the refresh token of that grant

#### Scenario: Google is down or slow
- **WHEN** Google refuses the connection, answers an error, or does not finish answering within 5 seconds
- **THEN** the rows are gone, and the answer is `200` with `endedAtGoogle` false

#### Scenario: Already removed at Google
- **WHEN** Google answers that the token is invalid
- **THEN** the answer is `204`

#### Scenario: Another Helio account with the same Google account
- **WHEN** Google ended the access of a second Helio account together with the first one's
- **THEN** that account's next read ends in the message that its source's owner can reconnect Google Sheets

#### Scenario: Replaced while disconnecting
- **WHEN** another request replaces the grant while the disconnect is running
- **THEN** no grant is left, and the token sent to Google is the one of the grant that was deleted, or the answer says that Google did not confirm
