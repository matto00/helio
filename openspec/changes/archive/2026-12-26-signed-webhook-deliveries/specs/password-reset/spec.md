## MODIFIED Requirements

### Requirement: A reset revokes webhook ingest tokens
In the same transaction a reset SHALL revoke the ingest token and delete the signing secret of every webhook source the
account owns, as it revokes access tokens. A token or signing-secret creation authenticated before the reset SHALL NOT
leave a working credential after it. Stored rows SHALL be kept. The audit row SHALL hold the number revoked, and the notice
email SHALL say that webhook tokens and signing secrets have to be created or entered again. If revoking fails, the whole
reset SHALL fail.

#### Scenario: Ingest token before and after
- **WHEN** an ingest token that just worked is used after its owner's reset
- **THEN** the answer is `401`, the source keeps its rows, and another user's ingest token still works

#### Scenario: Signing secret before and after
- **WHEN** a delivery signed with a secret that just worked arrives after the owner's reset
- **THEN** the answer is `401`, no encrypted copy of the secret remains, the source keeps its rows, and another user's
  signed source still works
