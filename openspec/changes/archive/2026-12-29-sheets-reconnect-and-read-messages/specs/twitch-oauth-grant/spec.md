## MODIFIED Requirements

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
