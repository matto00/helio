## ADDED Requirements

### Requirement: The public frontend origin is configured for emailed links
The backend deploy workflow and `infra/deploy-backend.sh` SHALL set `HELIO_APP_URL`, the public frontend origin used to build emailed
links, and it SHALL be documented with the other production variables. A missing or invalid value SHALL turn verification email off
with a WARN naming the variable, and SHALL never yield a link to another origin.

#### Scenario: Missing origin
- **WHEN** the backend starts with a Resend key and sender but no `HELIO_APP_URL`
- **THEN** it boots, verification email is unavailable, and the beta-access request email still works
