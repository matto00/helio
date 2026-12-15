## MODIFIED Requirements

### Requirement: Refinement surface renders tier denials
The refinement chat surface SHALL display the server's tier-denial or limit-reached message when `/api/refinements`
returns 403 or 429, rather than a generic failure.

#### Scenario: Refinement shows limit-reached
- **WHEN** `/api/refinements` returns 429 `CHAT_LIMIT_REACHED`
- **THEN** the refinement dialog shows the server message as its error state
