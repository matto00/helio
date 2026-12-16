## ADDED Requirements

### Requirement: A password reset revokes every PAT
A completed password reset SHALL delete every PAT of the account, scoped ones included, and with them every MCP
connection they back. `POST /api/tokens` SHALL create a token only while the calling session still exists at the moment of
the insert; otherwise it SHALL answer `401` and create nothing.

#### Scenario: Reset
- **WHEN** the owner of two PATs, one of them scoped, resets the password
- **THEN** both PATs answer `401` and `GET /api/tokens` lists none

#### Scenario: Session ended during a create
- **WHEN** the calling session is deleted after authentication and before the insert
- **THEN** the answer is `401` and no PAT exists
