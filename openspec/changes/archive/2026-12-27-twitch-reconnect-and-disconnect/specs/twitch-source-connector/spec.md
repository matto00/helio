## ADDED Requirements

### Requirement: Messages say where to connect
Every message of a read that ends because Twitch is not connected, needs a reconnect or is connected with another account SHALL name the same place, the
source's page under Sources, and SHALL say that the source's owner can do it there, so that it is true for every reader of the message. A
create refused for want of a usable grant SHALL name Add source instead. All of these texts SHALL come from one place in the code and SHALL
reach previews, refreshes, dry runs, step previews, stored run errors and the API unchanged.

#### Scenario: A run after access ended
- **WHEN** a pipeline over a Twitch source runs after Twitch access was revoked
- **THEN** the run's stored error says that access was revoked or expired and that the source's owner can reconnect on the source's page, under Sources

#### Scenario: An editor of a shared pipeline
- **WHEN** someone who does not own the source runs a pipeline shared with them and the owner's Twitch access has ended
- **THEN** the message they see tells them that the source's owner can reconnect, and offers them no button

#### Scenario: Create without a grant
- **WHEN** a user without a usable grant creates a Twitch source
- **THEN** the `400` names Add source, not a source's page

## MODIFIED Requirements

### Requirement: The twitchSource flag gates everything
The `twitchSource` flag SHALL be off for every tier. While it is off for the caller there SHALL be no tile and no way to connect or
reconnect in the app, and connect, create, infer, test and config edit SHALL answer `403 FEATURE_OFF`; the grant status SHALL still be answered. While it is off for the source's owner, every read SHALL be refused before a token is decrypted or Twitch is
called. Existing sources and their stored data SHALL be kept, and rename, delete and disconnect SHALL still work. The page of an
existing Twitch source SHALL say that Twitch is turned off and that the source and its data are kept, and SHALL lead a user whose Twitch account is
still connected to the place where they can disconnect it.

#### Scenario: Flag turned off after use
- **WHEN** the flag is turned off for a user who has Twitch sources and pipelines
- **THEN** previews, refreshes and runs are refused with the off message, those reads send Twitch no request, and saved Outputs still show
  their rows

#### Scenario: The source's page while the flag is off
- **WHEN** a connected user whose flag is off opens one of their Twitch sources
- **THEN** the page says Twitch is turned off and the data is kept, links to Settings > Connected accounts, and offers no Connect or Reconnect

### Requirement: The form says what is kept
While an account is connected, the form SHALL say before Disconnect is pressed that existing Twitch sources stay but cannot be read until
Twitch is connected again. Before connecting and on disconnecting, the form SHALL say that follower names are other people's names, that people a dashboard is shared with can see
them, and that rows a pipeline has already saved stay until the user deletes the whole pipeline (or the dataset that holds them), history copies
also expiring on their own. It SHALL NOT promise that removing only a step, an Output or a source deletes them.

#### Scenario: Recent followers chosen
- **WHEN** the user picks the recent followers dataset
- **THEN** that text is visible before the source is created
