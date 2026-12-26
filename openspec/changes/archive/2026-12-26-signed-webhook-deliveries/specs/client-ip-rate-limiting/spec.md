## MODIFIED Requirements

### Requirement: Webhook deliveries are limited per client address
The system SHALL count every request to the webhook ingest endpoint against a per-address budget before looking at its token or
signature, and SHALL count it against no other address budget. A request judged as signed SHALL have its own budget (default 6,000 per minute),
because a signing service sends every customer's deliveries from a few shared addresses; every other request SHALL use the first one (default 600 per
minute). Each SHALL be configurable by an environment variable. The refusal SHALL be the same whether or not the source or credential exists.
An address SHALL never be taken as proof of who is sending.

#### Scenario: A flood of wrong tokens
- **WHEN** one address exceeds the budget with wrong tokens
- **THEN** it gets `429` with `Retry-After` and no token lookup is made, and an address under budget is unaffected

#### Scenario: Deliveries do not spend the anonymous budget
- **WHEN** an address sends webhook deliveries
- **THEN** its budget for other requests without a credential is unchanged

#### Scenario: A shared sender above the token budget
- **WHEN** one address sends 601 verified deliveries for many sources within a minute
- **THEN** none is refused by the address limit

#### Scenario: Token and signed budgets are apart
- **WHEN** an address has used up one of the two budgets
- **THEN** its requests of the other kind are still answered
