## ADDED Requirements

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
