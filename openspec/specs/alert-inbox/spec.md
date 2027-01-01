# alert-inbox Specification

## Purpose
The in-app inbox for fired alerts: one entry per alert, its read and dismissed state, the unread count in the navigation, the Alerts page, and the message shown once when an alert fires while the app is open.

## Requirements

### Requirement: A fired alert always has an inbox entry

When an alert newly fires, the system SHALL write its inbox entry in `alert_inbox_entries` in the same transaction as
the alert event, so that a stored event and its entry exist together or not at all. The entry SHALL belong to the
event's owner and SHALL start unread. If the entry cannot be written, the event SHALL NOT be stored either, the
failure SHALL be logged, the run SHALL be unaffected, and the next breaching evaluation SHALL fire the alert anew. A
re-fire of an active alert SHALL NOT change its entry; an alert whose expired snooze fires again SHALL become unread,
undismissed and unannounced. Alert events stored before this table existed, or by the previous version during the
release, SHALL have no entry and SHALL NOT appear in the inbox until they fire anew.

#### Scenario: New firing

- **WHEN** a rule breaches with no active event
- **THEN** its owner's inbox holds one unread entry for that event

#### Scenario: Everything after the store dies

- **WHEN** the event is stored and the delivery dispatcher fails or never runs
- **THEN** the alert is still in the inbox as unread

#### Scenario: The entry cannot be written

- **WHEN** writing the entry fails
- **THEN** no event is stored, the run succeeds, and the next breaching evaluation stores both

#### Scenario: Repeated breach of an active alert

- **WHEN** the owner has read an alert and its rule breaches again while the event is active
- **THEN** there is still one entry and it stays read

#### Scenario: Ended snooze

- **WHEN** an alert's snooze has passed and its rule breaches again
- **THEN** its one entry is unread and in the list again

#### Scenario: Events from before the inbox

- **WHEN** the migration runs on a database with stored alert events
- **THEN** no entry is created and every owner's unread count is 0

### Requirement: Reading and dismissing never touch the alert

Marking an entry read SHALL lower the unread count. Dismissing it SHALL remove it from the list and from the count.
Neither SHALL change any column of the alert event. Both SHALL be idempotent. "Mark all as read" SHALL mark only
entries delivered up to the newest one the caller names.

#### Scenario: Mark read

- **WHEN** the owner of two unread entries marks one read
- **THEN** the unread count is 1, the entry stays in the list, and the event's row is unchanged

#### Scenario: Dismiss

- **WHEN** the owner dismisses an unread entry of a firing alert
- **THEN** it is gone from the list, the count is one lower, and the event is still firing

#### Scenario: An alert arrives while marking all

- **WHEN** an alert is delivered after the newest entry the caller names and "read-all" runs
- **THEN** that alert stays unread

### Requirement: The inbox belongs to its owner alone

Every `/api/alert-inbox` route SHALL answer only for the signed-in user. The table SHALL enable and force row level
security with an owner policy on reads and writes. Another user's entry id SHALL answer 404 exactly as an unknown id
does. The linked Output SHALL be absent from an item when the user can no longer read it.

#### Scenario: Another user through the API

- **WHEN** user B asks for the status and list, and marks, dismisses or announces while user A has an unread alert
- **THEN** B's count is 0, B's list is empty, A's id answers 404, nothing is announced to B, and A's entry is
  unchanged

#### Scenario: Another user at the database

- **WHEN** a role without superuser or BYPASSRLS reads, updates, deletes or inserts A's entry with B as the current
  user
- **THEN** reads, updates and deletes reach 0 rows and the insert is refused

### Requirement: The unread count is cheap and live

`GET /api/alert-inbox/status` SHALL answer from one query that a partial index on unread entries serves. A visible tab
SHALL read it every 30 s, when the tab becomes visible (at most once per 15 s), and shortly after an already open run
stream reports a finished run (at most one such extra read per 15 s). When the app opens, a visible tab SHALL read it at
once, unless the same user's last read in this browser is less than 30 s old: then it SHALL show that read's count, as
changed by the user's own actions since, and SHALL read again 30 s after that read. A page loaded at
`/alerts` SHALL always read at once. The kept answer SHALL hold no alert content, SHALL never be used for another user, and SHALL be
removed at sign-out. A hidden tab SHALL send nothing. No extra long-lived connection SHALL be opened. A failed read
SHALL keep the last known count.

#### Scenario: An alert fires while the app is open

- **WHEN** an alert is delivered and the tab is visible
- **THEN** the navigation shows the new count after the next read, without a reload

#### Scenario: Hidden tab

- **WHEN** the tab is hidden for five minutes and then shown
- **THEN** no status request was sent while hidden and one is sent at once when shown

#### Scenario: Pages opened one after another

- **WHEN** a user opens several pages by address or reload within 30 s of a status read
- **THEN** each shows the last known count and none of them sends a status request before 30 s have passed since that
  read

#### Scenario: Another user in the same browser

- **WHEN** a user signs out and another signs in within 30 s
- **THEN** the second user's page reads the status at once and never shows the first user's count

### Requirement: A newly fired alert is announced once

With the app open, a newly fired alert SHALL show one short message. The server SHALL hand each alert to one caller
only, by one atomic update, however many tabs, devices or server instances ask. With several devices open exactly one
of them shows the message; the count and the entry appear on all. A caller SHALL be given only alerts delivered since
its page was first shown or the user signed in, or, when the page shows a kept status read, since that read; after a
reload, also those delivered in the minute before it. Alerts claimed together SHALL be one message.

#### Scenario: Two tabs

- **WHEN** two callers claim at the same time after one alert fired
- **THEN** one of them gets the alert and the other gets nothing

#### Scenario: Reload

- **WHEN** an alert was announced and the page is reloaded
- **THEN** it is not announced again, and an alert delivered seconds before or during the reload is announced by the
  page's next status read

#### Scenario: Sign-in after the alert

- **WHEN** a user signs in an hour after an alert fired
- **THEN** no message appears and the alert is counted as unread

#### Scenario: Re-fire and bursts

- **WHEN** an announced alert fires again while active, and three other alerts fire between two reads
- **THEN** one message "3 new alerts" appears and nothing for the first

### Requirement: The Alerts page

`/alerts` SHALL list the owner's entries newest first, 50 at a time, each with its rule's name, severity as a word,
value, current state and time, and with controls to mark it read and to dismiss it. It SHALL work with the keyboard
alone and at phone width, keep focus in the list after a dismissal, and have a loading, an empty and an error state
with a retry. Unread SHALL NOT be shown by colour alone. The page SHALL show a visible title "Alerts". Marking one
entry read SHALL move focus to its row. When "Mark all as read" removes its control, focus SHALL move to the page's
region, and when "Show older" loads the last page, to the first newly shown row. While open, the page SHALL read its
first page again when the count changes from outside and after a claim that returned an alert.

#### Scenario: Empty

- **WHEN** the user has no entries
- **THEN** the page says "No alerts" and "When an alert fires, it appears here." and links to no page for creating a
  rule

#### Scenario: Keyboard dismissal

- **WHEN** the user dismisses a row with the keyboard
- **THEN** focus moves to the next row's Dismiss control, or the previous one's, or the page's region when the list is
  empty

#### Scenario: Focus after other actions

- **WHEN** the user marks one entry read, marks all read, or shows the last older page
- **THEN** focus is on that entry's row, on the page's region, or on the first newly shown row, in that order

#### Scenario: A new alert while the count is unchanged

- **WHEN** the page is open, one alert is read elsewhere, another fires, and this tab claims it
- **THEN** the page reads its first page again and shows the new alert

#### Scenario: Load failure

- **WHEN** the list cannot be loaded
- **THEN** "Failed to load alerts." appears with a retry that loads it
