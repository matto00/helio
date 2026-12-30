## MODIFIED Requirements

### Requirement: The subscription recovers from a transient connection failure
If the page's event stream fails to establish, drops, or is silent for longer than its keep-alive allows, the frontend SHALL retry with a bounded
exponential backoff (capped at 30 seconds between attempts) for as long as at least one pipeline is watched. A run that finished
meanwhile SHALL be announced once the stream is back. While the server does not offer the shared stream, or after 3 failures in a row, the
page SHALL also check the pipelines' latest runs by reading them, at most one read a second.

#### Scenario: A transient connection failure recovers automatically
- **WHEN** the stream fails to establish due to a transient error, and a subsequent retry attempt succeeds
- **THEN** the connection is re-established without any user action, and a later `succeeded` event for
  that pipeline still refreshes its bound panels

#### Scenario: A new page meets an older server
- **WHEN** the server does not know the shared stream or the joint read
- **THEN** cards still update after a run, by reading latest runs and by single requests

#### Scenario: A stream that is opened but held back
- **WHEN** something between the browser and the server holds the stream's answer back (its headers, its body, or all but parts of its
  first message) so that the first message has not arrived whole in time, three times in a row
- **THEN** the page checks the latest runs, cards update also for a run that ended before the first such check, and it goes back to the stream
  as soon as a whole first message arrives
- **AND** a succeeded run is shown also when a later failed or dry run, one still in progress or an overlapping one follows it before the check

## ADDED Requirements

### Requirement: The page remembers that the stream does not get through
When three openings of the stream in a row, made while the browser was online, each waited at least 10 seconds without one whole first message, the page SHALL
remember for the rest of the visit that the stream does not get through, and SHALL check the latest runs at once on every dashboard opened after that. The count SHALL carry over from
one dashboard to the next. Quick failures, a refusal with `429`, an ended session, other server errors and an opening interrupted by the computer's sleep SHALL
NOT count. The page SHALL keep trying the stream, no sooner than 30 seconds after the last try ended, and at once (at most every 5 seconds) when the browser reports that it is online
again. When a check is the page's first look at a pipeline, a run that ended up to 30 seconds before the page began to watch it SHALL refresh the cards too, since no
event follows. The first whole first message SHALL end the memory and the checks. A reload and a sign-out SHALL forget it; it SHALL NOT be stored in the browser.

#### Scenario: The second dashboard behind a proxy that holds the stream back
- **WHEN** the page has learned that the stream does not get through, the user opens another dashboard, and a run of it ends
- **THEN** the cards show it at the next check, within about 30 seconds, without waiting for three openings again

#### Scenario: A short interruption
- **WHEN** the stream of a working page fails once, or the connection or the server is away for a short time
- **THEN** the next dashboard starts with the stream and no check of the latest runs

#### Scenario: The network works again
- **WHEN** the page has learned that the stream does not get through, and a later opening receives its whole first message
- **THEN** the page uses the stream again, stops the checks, and the next dashboard starts with the stream alone

#### Scenario: Another account in the same tab
- **WHEN** the user signs out and another user signs in
- **THEN** the page starts as on a first visit

#### Scenario: Nothing is held back
- **WHEN** the stream gets through
- **THEN** the page sends the same requests as without this rule
