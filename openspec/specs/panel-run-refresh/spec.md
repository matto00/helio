# panel-run-refresh Specification

## Purpose
Automatically refreshes dashboard panels bound to a pipeline's Output when that pipeline's run
completes successfully, by fanning a single shared SSE subscription per pipeline out to every
interested panel, so a write-triggered auto-run is visible without a manual refresh or reload.

## Requirements

### Requirement: Panels bound to a succeeded pipeline's Output refetch automatically
While a dashboard is mounted, the frontend SHALL be subscribed, for every distinct `pipelineId` backing at least one currently-mounted
output-bound panel, to that pipeline's finished runs through the page's shared event stream (`POST /api/run-events`). When a
pipeline's run succeeds, every currently-mounted panel whose bound Output's `pipelineId` matches SHALL refetch its data with that viewer's own
filters, controls and sort, without a manual refresh action and without a full page reload. As before, a refresh reads the first 200 rows under them, so rows
added with "Load more" are replaced.

#### Scenario: A chart panel refreshes after its pipeline's auto-run succeeds
- **WHEN** a form panel submit triggers a downstream pipeline's auto-run, and that pipeline's run
  reaches `succeeded`
- **THEN** a chart panel on the same dashboard, bound to an Output of that pipeline, refetches and
  renders the updated data without the user taking any refresh action

#### Scenario: A failed run does not trigger a refetch
- **WHEN** a watched pipeline's run reaches `failed` rather than `succeeded`
- **THEN** panels bound to that pipeline's Outputs do not refetch

#### Scenario: Twenty pipelines over HTTP/1.1
- **WHEN** a dashboard shows 20 pipelines over HTTP/1.1 and each of them finishes a run
- **THEN** every card shows its new rows within a few seconds

### Requirement: One SSE connection per relevant pipeline per dashboard, not per panel
The frontend SHALL hold one shared event stream for all pipelines a page watches (one per 100 pipelines), not one per pipeline or per panel, and
SHALL dispatch a finished run to every panel bound to that pipeline. While the watched set changes or the stream is renewed, the new stream MAY
briefly overlap the old one; a run delivered on both SHALL be announced once.

#### Scenario: Two panels bound to the same pipeline both refresh from one connection
- **WHEN** two panels on a dashboard are bound to different Outputs of the same pipeline, and that
  pipeline's run succeeds
- **THEN** both panels refetch, and the page held one event stream

#### Scenario: Several pipelines, one connection
- **WHEN** a dashboard shows panels of several pipelines and has settled
- **THEN** it holds exactly one event stream

### Requirement: Refetch is scoped to affected panels only
A `succeeded` event for a given pipeline SHALL NOT cause a panel bound to a different pipeline's
Output (or a non-output panel) to refetch or re-render.

#### Scenario: An unrelated panel is unaffected
- **WHEN** pipeline A's run succeeds
- **THEN** a panel bound to an Output of unrelated pipeline B does not refetch

### Requirement: The watch subscription survives across multiple runs
The page's event stream SHALL stay open when a watched pipeline's run reaches a terminal status, so a
subsequent write-triggered run is also caught while the dashboard remains open.

#### Scenario: A second write after the first run also refreshes the panel
- **WHEN** a watched pipeline's run succeeds and refreshes its bound panel, and a second form submit
  later triggers a second auto-run of the same pipeline that also succeeds
- **THEN** the bound panel refetches again for the second run, with no reload of the dashboard page
  in between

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

### Requirement: A refetch update is announced to assistive technology
When a panel's data changes as a result of this fan-out refetch, the update SHALL be exposed via a
computed accessible state change (e.g. an `aria-live` region's accessible text actually changing, or
an equivalent computed ARIA property) — the mere presence of a live region in the DOM, with no
computed value change, does not satisfy this requirement.

#### Scenario: Screen reader users are notified of the refreshed panel
- **WHEN** a chart panel refetches new data as a result of a watched pipeline's `succeeded` event
- **THEN** the accessible name or description computed for the panel's live region changes to reflect
  the update, verifiable via the browser's computed accessibility tree — not merely by the presence
  of an `aria-live` attribute in markup

### Requirement: The reads after finished runs are joined
The reads that a page makes because runs finished SHALL be sent in one joint request (one per 100 reads). Runs that finish close together SHALL
be joined: after a refresh has started, the next SHALL start no earlier than 2 seconds later and not while the reads of the last are unanswered
(for at most 10 seconds). A run that finishes in between SHALL be announced with the next refresh, and the page SHALL hold at most one waiting joint
request.

#### Scenario: One request per finished run
- **WHEN** a run of a pipeline with several panels succeeds
- **THEN** the rows of all its panels are fetched by one request

#### Scenario: A busy dashboard stays under the account limit
- **WHEN** a dashboard with 1, 3 or 10 pipelines, each finishing a run every 5 seconds, stays open
- **THEN** its requests stay under 120 a minute and none is refused

#### Scenario: A run finishes while the last refresh is loading
- **WHEN** a second run succeeds while the cards are still reading the rows of the first
- **THEN** the cards read again when that refresh is done

### Requirement: Opening a dashboard joins its metadata, summary and history reads
When a user opens a dashboard they own, the Output metadata, pipeline summary and history reads its cards make while they mount SHALL be sent in
one joint request (one per 100). The rows SHALL still be read by a request of their own per panel. When the joint request fails as a whole, each of
its reads SHALL be sent as its own request, so each card ends in the state its own request leads to.

#### Scenario: The first minute after opening
- **WHEN** a user opens their dashboard with 10 pipelines and 3 panels each, all running every 5 seconds
- **THEN** opening it and refreshing it for the first minute together stay under 120 requests, and none is refused

#### Scenario: The joint request fails
- **WHEN** the joint request made on opening is refused or fails
- **THEN** each card reads its metadata by itself and ends as it would have without the joint request

#### Scenario: Access lost to one Output
- **WHEN** a user opens a dashboard with an Output they no longer have access to
- **THEN** that card gets the same not-found answer as its own request, and the others load

### Requirement: A refused refresh is repeated and shown as delayed
When a joint read is refused with `429`, the page SHALL send it again after the time the server names, SHALL NOT show an error for it, and SHALL
keep the rows on screen. When a refresh has waited 3 seconds, the dashboard SHALL say that updates are delayed, in words and as a status for
assistive technology, until a refresh succeeds. Leaving the dashboard or signing out SHALL end the repetition.

#### Scenario: The read cap is reached
- **WHEN** a run finishes and the account's read budget is used up
- **THEN** the cards keep their rows without an error, the dashboard says updates are delayed, and once the budget allows it the new rows appear and
  the words go away

#### Scenario: The cap stays reached while runs go on
- **WHEN** runs keep finishing for longer than 10 seconds while the refresh is refused
- **THEN** no further joint requests pile up, and the first refresh that succeeds shows the newest rows

#### Scenario: Signing out while a refresh waits
- **WHEN** the user signs out while a refused refresh is waiting, and another user signs in
- **THEN** none of the first user's reads is sent

### Requirement: Output metadata is not read again after every run
After a run, Output metadata that the page read less than 60 seconds ago SHALL stay usable without a request, and SHALL be read again once those 60
seconds are over. Metadata that an edit had made invalid SHALL be read again as before. When the columns of the refreshed rows changed, the metadata
SHALL be read again at once and the open panel SHALL use the new column information.

#### Scenario: A run changes an Output's columns
- **WHEN** a run succeeds and an Output's rows then have a new or a missing column
- **THEN** the open panel reads the metadata again at once and shows the rows with the new column information

#### Scenario: A pipeline that runs every few seconds
- **WHEN** a pipeline finishes a run every 5 seconds for a minute
- **THEN** each of its Outputs' metadata is read at most twice in that minute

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

### Requirement: A refresh nobody asked for shows no busy state
When a finished run, a poll or a panel-status change makes a panel re-read its rows, the panel SHALL NOT show a spinner,
disable a button, show "Loading..." or move keyboard focus. After 1 second the refresh button MAY show a spinner; it
SHALL stay enabled and keep focus. A refresh a person started SHALL show busy as before.

#### Scenario: A run ends
- **WHEN** a finished run makes an open card re-read its rows
- **THEN** the card's buttons stay enabled with their icons and words, and focus stays where it was

#### Scenario: The refresh waits
- **WHEN** that re-read has taken more than 1 second
- **THEN** the refresh button shows a spinner and can still be focused and pressed

### Requirement: Loaded rows survive a refresh
A refresh SHALL read again as many rows as the panel had loaded, up to 1,000, in pages of at most 200 through the joint
read. Above 1,000 it SHALL read the first page. A change of sort, filter or control SHALL start at the first page. The
rows shown SHALL all come from one saved table: when the pages answer for different ones they are read again, and after
three tries the rows shown stay. "Load more" SHALL append after the loaded rows, or re-read them all when a run has
saved the table since.

#### Scenario: A run after loading more
- **WHEN** a reader has 400 rows loaded and a run saves new values
- **THEN** the table still has 400 rows, all with the new values, and the scroll position stays
