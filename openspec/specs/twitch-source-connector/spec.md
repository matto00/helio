# twitch-source-connector Specification

## Purpose
The `twitch` source kind: its datasets and fixed schemas, whose grant and channel a read uses, its limits, its messages and its feature flag.

## Requirements

### Requirement: Create a Twitch source
A connected user SHALL be able to create a source of kind `twitch` by naming it and choosing one dataset: `current_stream`,
`channel_totals` or `recent_followers`. The server SHALL record the connected channel on the source; a client SHALL NOT be able to choose
another channel. Without a usable grant, create SHALL answer `400` and store nothing.

#### Scenario: Pick a dataset and get rows
- **WHEN** a connected user creates a source for each dataset
- **THEN** each response has the dataset's columns, and a preview returns rows with those columns

#### Scenario: Client names a channel
- **WHEN** a create request also carries a channel or broadcaster id
- **THEN** the stored source still uses the connected account's channel

#### Scenario: Not connected
- **WHEN** a user without a Twitch grant creates a Twitch source
- **THEN** the answer is `400` telling them to connect Twitch, and no source exists

### Requirement: Fixed schemas
Each dataset SHALL have one schema that never depends on the reply. `current_stream` has `channel`, `live`, `viewer_count`, `title`, `category`
and `started_at`; `channel_totals` has `channel` and `follower_count`; `recent_followers` has `follower_name` and `followed_at`, newest first, at most
100 rows. Follower ids and logins SHALL NOT be stored or returned.

#### Scenario: Text that cannot be stored
- **WHEN** a follower name or title holds U+0000, U+FFFF or an unpaired surrogate
- **THEN** each is replaced with U+FFFD and the row is read, run, saved and read back

#### Scenario: A count that is not one
- **WHEN** a count is negative, fractional or too large for a 64-bit integer, or a time is not a time
- **THEN** the read fails with the unreadable-answer message

#### Scenario: Offline channel
- **WHEN** the channel is not streaming and `current_stream` is read
- **THEN** the result is one row with `live` false, `viewer_count` 0 and null `title`, `category` and `started_at`, with the same schema as
  when live

#### Scenario: No followers
- **WHEN** the channel has no followers and `recent_followers` is read
- **THEN** the result is zero rows with the same schema and no error

#### Scenario: Unexpected reply
- **WHEN** Twitch answers success without the expected fields
- **THEN** the read fails with a curated message and no row is made up

### Requirement: Reads use the owner's grant and the source's channel
Every read SHALL use the source owner's grant, whoever started it. When that grant belongs to a different Twitch account than the source was
created with, the read SHALL be refused with a message naming the source's channel.

#### Scenario: Another account connected
- **WHEN** the owner reconnects with a different Twitch account and an older source is read
- **THEN** the read is refused, naming the channel to reconnect, and no row of the other channel is returned

### Requirement: Rate limits and failures are bounded and plain
A `429` from Twitch SHALL be retried at most twice, with at most 5 seconds of waiting in all, honouring Twitch's reset time. After that the read
SHALL fail with a message saying that Twitch is limiting reads and, when Twitch gave a reset time, roughly when to try again. A whole read SHALL
end within 15 seconds. No text from a Twitch reply SHALL reach a message. Every Twitch message SHALL be shown as it is by previews, refreshes
and pipeline runs, scheduled ones included, never replaced by a generic failure. A direct read (preview, refresh, sample, dry run) SHALL answer `503` when Twitch is unavailable or its reply cannot be
read, and `422` for every other Twitch message.

#### Scenario: A scheduled run meets a revoked grant
- **WHEN** a pipeline over a Twitch source runs after the user removed Helio on Twitch
- **THEN** the run's stored error is the reconnect message, not "Pipeline execution failed"

#### Scenario: Short limit
- **WHEN** Twitch answers `429` with a reset one second away and then succeeds
- **THEN** the read returns rows

#### Scenario: Long limit
- **WHEN** Twitch answers `429` with a reset 40 seconds away
- **THEN** the read fails at once with a plain message that names about 40 seconds

#### Scenario: Silent server
- **WHEN** Twitch accepts the connection and never answers
- **THEN** the read ends within 15 seconds saying Twitch is unavailable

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
