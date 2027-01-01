## MODIFIED Requirements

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
