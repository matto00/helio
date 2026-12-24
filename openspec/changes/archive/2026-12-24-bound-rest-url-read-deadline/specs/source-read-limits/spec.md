## ADDED Requirements

### Requirement: A REST read holds shared capacity until it has ended, and no longer than its deadline
A REST read's large-read permit, principal slot and body reservation SHALL be released when the read has ended, and SHALL
NOT be released while one of its requests may still be receiving bytes, including when the caller was already answered.
A server that never finishes its answer SHALL NOT keep any of them past the read's deadline by more than the time the
aborted request takes to end.

#### Scenario: A silent server gives the permit back at the deadline
- **WHEN** an opt-in REST read's server never answers
- **THEN** once the read's deadline has passed and its connection is closed, the next opt-in read gets the permit

#### Scenario: A silent server gives the slot and body reservation back at the deadline
- **WHEN** a default-limit REST read's server never answers
- **THEN** once the read's deadline has passed and its connection is closed, the principal's slot is free and the body
  pool is at its full capacity

#### Scenario: An aborted request that does not end
- **WHEN** a read's request was aborted at its deadline but has not ended a few seconds later
- **THEN** the caller is answered with the curated error, and the capacity stays held until the request ends

#### Scenario: A paged opt-in read is answered while a page is still arriving
- **WHEN** an opt-in paged read passes its total time budget while a page's body is still being received
- **THEN** the caller gets the time-budget error at once, and the large-read permit is released only after that request
  has ended
