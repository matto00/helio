## ADDED Requirements

### Requirement: Deploys set the trusted proxy count
`.github/workflows/cd-backend.yml` and `infra/deploy-backend.sh` SHALL both set `RATE_LIMIT_TRUSTED_PROXY_HOPS`, and an automated
check SHALL fail when either does not. `docs/deployment.md` SHALL describe how to confirm the count after a deploy, when to change it, and
how to turn address limits off.

#### Scenario: The variable is dropped from a deploy file
- **WHEN** either file no longer sets the variable
- **THEN** the automated check fails naming the file
