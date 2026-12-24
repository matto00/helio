## ADDED Requirements

### Requirement: The paging time budget ends the request in flight
When a paged fetch's total time budget passes while a page or the early-stop probe is being requested, the system SHALL
close that request's connection, whatever stage it is in, in addition to answering the caller as the total time budget
requirement says.

#### Scenario: A page never finishes
- **WHEN** a paged read's second page sends headers or body bytes without end
- **THEN** at the budget the read fails with the time-budget error and the server sees the connection close
