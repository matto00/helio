## MODIFIED Requirements

### Requirement: Harness cleans up everything it creates, by exact id

The harness SHALL record the id of every resource it creates and SHALL delete or revoke each by that exact id before
exiting, whether the run passed or failed, confirming each removal. The harness SHALL NOT mint or revoke access tokens
itself (a PAT cannot create or revoke tokens); it SHALL run the MCP server under the access token it was given. The
isolated runner, which mints its bootstrap access token with a throwaway user's session, SHALL revoke that token with
the same session by exact id and confirm it no longer authenticates.

#### Scenario: Clean run leaves no residue

- **WHEN** the harness completes
- **THEN** every pipeline and data source it created returns not-found, and no access token was created by the
  harness

#### Scenario: Isolated run revokes its bootstrap token

- **WHEN** an isolated run completes, passed or failed
- **THEN** the bootstrap access token minted with the throwaway session is revoked and no longer authenticates

#### Scenario: Teardown failure fails the run

- **WHEN** any recorded resource cannot be removed
- **THEN** the harness reports the exact id and exits non-zero
