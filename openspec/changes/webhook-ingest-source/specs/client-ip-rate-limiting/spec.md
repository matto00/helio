## ADDED Requirements

### Requirement: Webhook deliveries are limited per client address
The system SHALL count every request to the webhook ingest endpoint against its own per-address budget (default 600 per
minute, configurable by an environment variable) before looking at the token, and SHALL count it against no other
budget. The refusal SHALL be the same whether or not the source or token exists.

#### Scenario: A flood of wrong tokens
- **WHEN** one address exceeds the budget with wrong tokens
- **THEN** it gets `429` with `Retry-After` and no token lookup is made, and an address under budget is unaffected

#### Scenario: Deliveries do not spend the anonymous budget
- **WHEN** an address sends webhook deliveries
- **THEN** its budget for other requests without a credential is unchanged
