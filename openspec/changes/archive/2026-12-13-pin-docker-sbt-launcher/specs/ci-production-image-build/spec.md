## ADDED Requirements

### Requirement: The image build obtains sbt through a pinned, verified download
The production backend image's builder stage SHALL obtain sbt (runner and launcher) from a pinned version whose
artifact is verified against a pinned SHA-256 checksum recorded in the repository before it is used. Every network
fetch the install makes SHALL have a bounded timeout and a bounded number of retries. No sbt runner, launcher or
checksum SHALL be fetched at build time without verification against a pinned value, and the dependency-resolution
step SHALL NOT need to download an sbt launcher at run time.

#### Scenario: transient network failure during install
- **WHEN** the first attempt to fetch the pinned sbt artifact fails or times out and a later attempt succeeds
- **THEN** the install succeeds after verifying the downloaded artifact against the pinned checksum

#### Scenario: download returns the wrong content
- **WHEN** every attempt returns an empty, truncated, HTML or otherwise non-matching body
- **THEN** the install fails, prints the expected and actual SHA-256 and the URL, and does not install or run sbt

#### Scenario: download never succeeds
- **WHEN** every attempt fails with a network or HTTP error
- **THEN** the install fails after the bounded retries, naming the URL and the transport error, within the bounded time

#### Scenario: dependency resolution after install
- **WHEN** the builder stage runs dependency resolution and assembly
- **THEN** no request for an `sbt-launch` jar or its `.sha1` is made and the backend jar is built as before

### Requirement: The image build context excludes environment files
The repository's `.dockerignore` SHALL exclude every `.env` and `.env.*` file (except committed `*.env.example`
templates) and Concertino's local env file from the docker build context.

#### Scenario: worktree with local env files
- **WHEN** `docker build .` runs from a checkout containing `backend/.env`, `frontend/.env` or `infra/.env.deploy`
- **THEN** none of those files is sent in the build context
