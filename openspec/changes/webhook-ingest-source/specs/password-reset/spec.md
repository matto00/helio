## ADDED Requirements

### Requirement: A reset revokes webhook ingest tokens
In the same transaction a reset SHALL revoke the ingest token of every webhook source the account owns, as it revokes
access tokens. A token creation authenticated before the reset SHALL NOT leave a working ingest token after it. Stored rows
SHALL be kept. The audit row SHALL hold the number revoked, and the notice email SHALL say that webhook tokens have to be
created again. If revoking fails, the whole reset SHALL fail.

#### Scenario: Ingest token before and after
- **WHEN** an ingest token that just worked is used after its owner's reset
- **THEN** the answer is `401`, the source keeps its rows, and another user's ingest token still works
