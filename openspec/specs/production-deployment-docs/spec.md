# production-deployment-docs Specification

## Purpose
README documentation for deploying the backend to Cloud Run: required env vars, Docker image build, automatic Flyway migrations, and log access via Cloud Logging.

## Requirements

### Requirement: README documents production environment variables
README.md SHALL include a list of all required environment variables consumed by the backend at runtime, each with a brief description.

#### Scenario: Operator reads env var list
- **WHEN** an operator reads the "Running in production" section of README.md
- **THEN** they SHALL find DATABASE_URL and AKKA_LICENSE_KEY listed with descriptions

### Requirement: README documents Docker image build
README.md SHALL include the command to build the Docker image from the repository root.

#### Scenario: Operator builds Docker image
- **WHEN** an operator follows the Docker build instructions in README.md
- **THEN** they SHALL be able to build a runnable image with a single command

### Requirement: README documents database migrations
README.md SHALL explain that Flyway migrations run automatically on server startup and no separate migration command is required.

#### Scenario: Operator deploys without manual migration step
- **WHEN** an operator starts the Docker container
- **THEN** migrations SHALL run automatically and the README SHALL reflect this behavior

### Requirement: README documents Cloud Run deployment

README.md SHALL include documentation for running `infra/deploy-backend.sh`, including:
- The prerequisite that `infra/.env.deploy` must be created by copying `infra/.env.deploy.example` and filling in values.
- The list of Secret Manager secrets the script references: `helio-db-password`, `helio-google-client-secret`.
- The list of variables that must be populated in `infra/.env.deploy`: `GOOGLE_CLIENT_ID`, `GOOGLE_REDIRECT_URI`, `CORS_ALLOWED_ORIGINS`.
- That the backend connects to Cloud SQL over Cloud Run Direct VPC egress (`--network` / `--subnet`, `--vpc-egress=private-ranges-only`) + Private IP (not a Serverless VPC Access connector and not the `postgres-socket-factory` connector library), including the prerequisite that the egress subnet (name and range) and Cloud SQL Private IP peering already exist before the script can deploy successfully.
- That the script requires an explicit `--image=<full-image-path:tag>` flag (it hardcodes no default image tag), that this script is a manual/bootstrap deploy path distinct from the automated `cd-backend.yml` CD pipeline (which builds and deploys a fresh git-sha-tagged image on every push to `release/**`), and how to determine the correct tag to pass — either the currently-live tag (via `gcloud run services describe`) or a CI-built tag for a specific commit (via the matching `cd-backend.yml` run).

#### Scenario: Operator reads deploy prerequisites
- **WHEN** an operator reads the Cloud Run deployment section of infra/README.md
- **THEN** they SHALL find instructions to copy `.env.deploy.example` to `.env.deploy` and fill in `GOOGLE_CLIENT_ID`, `GOOGLE_REDIRECT_URI`, and `CORS_ALLOWED_ORIGINS`

#### Scenario: Operator reads Secret Manager prerequisites
- **WHEN** an operator reads the Cloud Run deployment section of infra/README.md
- **THEN** they SHALL find the list of Secret Manager secrets required before running `deploy-backend.sh`

#### Scenario: Operator reads private networking prerequisites
- **WHEN** an operator reads the Cloud Run deployment section of infra/README.md
- **THEN** they SHALL find that the backend requires the Direct VPC egress subnet and Cloud SQL Private IP already provisioned, and SHALL NOT find a Serverless VPC Access connector or the `postgres-socket-factory`/`cloudSqlInstance` connector path described as the current or primary connectivity method (a reference to the connector in a rollback or history context is permitted)

#### Scenario: Operator reads the explicit image tag requirement
- **WHEN** an operator reads the Cloud Run deployment section of infra/README.md
- **THEN** they SHALL find that `--image=<full-image-path:tag>` is a required flag, that the script is a manual/bootstrap path distinct from the automated `cd-backend.yml` CD pipeline, and how to determine the correct tag to pass

#### Scenario: Operator reads the cutover and rollback runbook
- **WHEN** an operator reads docs/deployment.md
- **THEN** they SHALL find an ordered, command-level runbook for moving the live service from the connector to Direct VPC egress (no-traffic tagged revision on the live image, verification, traffic shift, rollback, later connector deletion) and the criteria under which re-provisioning the connector is justified

### Requirement: README documents log locations
README.md SHALL document where application logs are accessible when running on Cloud Run.

#### Scenario: Operator accesses logs
- **WHEN** an operator needs to view logs for a running Cloud Run service
- **THEN** the README SHALL direct them to Cloud Logging (Google Cloud console) or gcloud CLI

### Requirement: deploy-backend.sh contains no hardcoded environment-specific identifiers
`infra/deploy-backend.sh` SHALL NOT contain any hardcoded environment-specific identifier values (OAuth Client IDs, redirect URIs, CORS origins, or other values that vary per deployment target).

#### Scenario: Grep confirms no hardcoded OAuth Client ID
- **WHEN** `grep -E 'GOOGLE_CLIENT_ID=' infra/deploy-backend.sh` is executed
- **THEN** the output SHALL be empty (the variable name may appear as a Secret Manager mapping key but no literal value SHALL be present)

#### Scenario: Script is syntactically valid
- **WHEN** `bash -n infra/deploy-backend.sh` is executed
- **THEN** the exit code SHALL be 0

### Requirement: .env.deploy.example template is committed
`infra/.env.deploy.example` SHALL exist in the repository as a template showing all variables an operator must set in their local `infra/.env.deploy` before running `deploy-backend.sh`.

#### Scenario: Operator copies the example file
- **WHEN** an operator copies `infra/.env.deploy.example` to `infra/.env.deploy` and fills in values
- **THEN** running `infra/deploy-backend.sh` SHALL succeed without any missing-variable errors

### Requirement: .env.deploy is gitignored
`infra/.env.deploy` SHALL be listed in `.gitignore` so that the operator's local deployment configuration file is never committed to the repository.

#### Scenario: Gitignore covers .env.deploy
- **WHEN** `git check-ignore -q infra/.env.deploy` is executed
- **THEN** the exit code SHALL be 0

### Requirement: deploy-backend.sh requires an explicit image tag

`infra/deploy-backend.sh` SHALL NOT contain any hardcoded or default container
image tag. It SHALL require the caller to supply an `--image=<value>` flag
(via its existing `"$@"` passthrough) and SHALL exit non-zero, before invoking
`gcloud run deploy`, with guidance on how to determine the correct tag, when
no `--image=` flag is present in its arguments.

#### Scenario: Script refuses to run without an explicit image
- **WHEN** `infra/deploy-backend.sh` is invoked with no `--image=` flag among its arguments
- **THEN** it SHALL exit non-zero without invoking `gcloud run deploy`, and SHALL print guidance for determining the correct image tag

#### Scenario: Script proceeds when an explicit image is provided
- **WHEN** `infra/deploy-backend.sh` is invoked with an `--image=<value>` flag among its arguments
- **THEN** it SHALL invoke `gcloud run deploy` with that image

#### Scenario: No hardcoded image tag remains
- **WHEN** `grep -E -- '--image=us-west1-docker' infra/deploy-backend.sh` is executed
- **THEN** the output SHALL be empty (no hardcoded image reference remains in the script)

### Requirement: Backend deploys keep CPU always allocated
The production backend deploy paths (the CD workflow and the manual deploy script) SHALL explicitly pass `--no-cpu-throttling`, and the deployment documentation SHALL state why: background scheduled pipeline runs, auto-run and rollups execute between requests and need CPU outside request handling, accepting instance-time billing.

#### Scenario: CD flags carry the setting
- **WHEN** the CD backend workflow's deploy flags are inspected
- **THEN** they contain `--no-cpu-throttling`, and a static guard fails if it is removed

#### Scenario: Manual deploy script carries the setting
- **WHEN** `infra/deploy-backend.sh` is inspected
- **THEN** its `gcloud run deploy` invocation includes `--no-cpu-throttling`

### Requirement: Owner allowlist is a Secret Manager secret, never a literal deploy flag
The owner-email allowlist (`HELIO_OWNER_EMAILS`) SHALL be injected into the backend service from the
Secret Manager secret `helio-owner-emails` by both deploy paths (`.github/workflows/cd-backend.yml`
via `--update-secrets`, `infra/deploy-backend.sh` via `--set-secrets`). Neither deploy path's
environment-variable flag (`--update-env-vars` / `--set-env-vars`) SHALL contain `HELIO_OWNER_EMAILS`
or any email address. A CI check SHALL fail when either does.

#### Scenario: Deploy configs carry no literal address
- **WHEN** the CI deploy-config guard runs on the repository
- **THEN** it passes, and both deploy paths map `HELIO_OWNER_EMAILS` to `helio-owner-emails:latest`

#### Scenario: A literal address reappears in an env-vars flag
- **WHEN** an email address or a `HELIO_OWNER_EMAILS=` entry is added to either deploy path's
  env-vars flag
- **THEN** the CI deploy-config guard fails and names the file

### Requirement: Workflow files carry no personal email address
No tracked file under `.github/workflows/` and no `gcloud run deploy` invocation in
`infra/deploy-backend.sh` SHALL contain an email address other than a reserved example-domain
address (`example.com`, `example.test`, `example.org`) or an address on the guard's explicit
allowlist of non-personal addresses. A CI check SHALL fail when one appears, and SHALL NOT embed the
value it is guarding against.

#### Scenario: A personal address appears in a workflow file
- **WHEN** an email address on a non-example, non-allowlisted domain is added anywhere in a workflow
  file, including a comment
- **THEN** the CI deploy-config guard fails and names the file

#### Scenario: Example and allowlisted addresses pass
- **WHEN** a workflow file contains only `owner@example.com`-style addresses or allowlisted
  non-personal addresses
- **THEN** the guard passes

### Requirement: The public frontend origin is configured for emailed links
The backend deploy workflow and `infra/deploy-backend.sh` SHALL set `HELIO_APP_URL`, the public frontend origin used to build emailed
links, and it SHALL be documented with the other production variables. A missing or invalid value SHALL turn verification email off
with a WARN naming the variable, and SHALL never yield a link to another origin.

#### Scenario: Missing origin
- **WHEN** the backend starts with a Resend key and sender but no `HELIO_APP_URL`
- **THEN** it boots, verification email is unavailable, and the beta-access request email still works

### Requirement: Deploys set the trusted proxy count
`.github/workflows/cd-backend.yml` and `infra/deploy-backend.sh` SHALL both set `RATE_LIMIT_TRUSTED_PROXY_HOPS`, and an automated
check SHALL fail when either does not. `docs/deployment.md` SHALL describe how to confirm the count after a deploy, when to change it, and
how to turn address limits off.

#### Scenario: The variable is dropped from a deploy file
- **WHEN** either file no longer sets the variable
- **THEN** the automated check fails naming the file
