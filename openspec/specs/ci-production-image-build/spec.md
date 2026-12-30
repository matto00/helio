# ci-production-image-build Specification

## Purpose
Ensures every pull request and main push proves the production backend container image still builds, so a break that
only the deploy path exercises fails CI instead of a release.

## Requirements

### Requirement: CI builds the production backend image
The CI workflow SHALL build the repository's root `Dockerfile` through its final stage on every pull request targeting
`main` that runs the backend suite (see `ci-suite-selection`; a change to the `Dockerfile` or the backend always does) and every push to `main` that does not reuse a pull-request result (see `ci-main-result-reuse`), using the same
build context as the deploy workflow, without authenticating to or pushing to any container registry.

#### Scenario: PR that breaks only the image build
- **WHEN** a pull request removes the `COPY backend/project/*.scala backend/project/` line from the `Dockerfile`
- **THEN** the image-build job fails at the dependency-resolution step and the PR's CI run does not pass

#### Scenario: PR with a buildable image
- **WHEN** a pull request leaves the image buildable
- **THEN** the image-build job succeeds and nothing is pushed to any registry

### Requirement: The required aggregate check gates on the image build
The `ci-complete` check SHALL depend on the image-build job and SHALL fail whenever that job fails or is cancelled.

#### Scenario: image build fails
- **WHEN** the image-build job concludes `failure`
- **THEN** `ci-complete` concludes `failure`

#### Scenario: image build succeeds
- **WHEN** the image-build job and every other required job succeed
- **THEN** `ci-complete` concludes `success`

### Requirement: The image build does not consume the Actions cache budget
The image-build job SHALL NOT save any GitHub Actions cache entry, and SHALL NOT alter any existing cache key, path or
restore/save behaviour of other CI jobs.

#### Scenario: PR run with the image build
- **WHEN** a pull request's CI run completes
- **THEN** no Actions cache entry created by the image-build job exists for that PR's ref

### Requirement: The runtime image stores the application jar once
The production backend image's runtime stage SHALL contain the application jar in exactly one image layer, already
owned by the runtime user, and SHALL NOT include a later layer that rewrites the jar only to change its ownership or
permissions. The runtime contract SHALL be unchanged by this: the same files under `/app`, `/app/helio-backend.jar` and
`/app/data` owned by the `helio` user and group, the same non-root `USER`, `ENTRYPOINT`, `HEALTHCHECK`, `EXPOSE` and
`WORKDIR`.

#### Scenario: Image history after a build
- **WHEN** the root `Dockerfile` is built through its final stage and its layer history is listed
- **THEN** the layer that copies the application jar is the only layer containing it, and no `RUN` layer re-stores it

#### Scenario: Ownership inside the image
- **WHEN** the built image's `/app/helio-backend.jar` and `/app/data` are inspected
- **THEN** both are owned by `helio:helio`, and the container runs as `helio`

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

### Requirement: sbt's own dependency resolution in the image build survives a rate-limited repository
The production backend image's builder stage SHALL resolve sbt's boot artifacts and the build's dependencies so
that a `429` response or a transient network error from Maven Central (`repo1.maven.org`) does not fail the build.
Every artifact SHALL still be verified by coursier's checksum check exactly as strictly as before this change (no
checksum policy is relaxed and no unpinned sbt runner or launcher is fetched). Every download in the CI docker-image
job's image build SHALL have a time bound (CD's base-image pulls are bounded only by its job timeout), any retry SHALL be bounded in attempts with a tested backoff, and the build's worst case
under those bounds SHALL fit inside the CI docker-image job's timeout with headroom stated in the repository.

#### Scenario: Maven Central rate-limits the sbt boot artifacts
- **WHEN** Maven Central answers `429` for `org/scala-sbt/sbt/2.0.9/sbt-2.0.9.pom` while the builder resolves sbt
- **THEN** the dependency-resolution step still succeeds and the image builds

#### Scenario: every source fails transiently on the first attempt
- **WHEN** the first resolution attempt fails for a network reason and a later attempt can succeed
- **THEN** the step waits the documented backoff, retries within its bounded number of attempts, and succeeds

#### Scenario: every source keeps failing
- **WHEN** every attempt fails
- **THEN** the step fails after its bounded attempts and within its stated time bound, and the build log shows the
  underlying resolution error of the last attempt

#### Scenario: a download stalls
- **WHEN** a repository accepts the connection but never sends a response
- **THEN** the download is abandoned after its read timeout rather than holding the job until the job timeout

#### Scenario: Maven Central rate-limits a jar after serving its metadata
- **WHEN** Maven Central serves a module's `.pom` and then answers `429` for its `.jar`
- **THEN** a later bounded attempt fetches that jar from the fallback mirror and the step succeeds

#### Scenario: base images in the CI job
- **WHEN** the CI docker-image job obtains the builder and runtime base images
- **THEN** each pull runs under a time bound with bounded retries before the build, and the build uses those images

#### Scenario: assembly after resolution
- **WHEN** the builder runs `assembly` after dependency resolution
- **THEN** it makes no network fetch and the backend jar is built as before

### Requirement: The image build gives sbt a measured heap and shows it
The production backend image's builder stage SHALL run sbt with an explicit maximum heap, chosen from a measurement recorded in the repository, that takes effect with a plain `docker build` and no build argument. The build log SHALL show the maximum heap the JVM really got. The heap SHALL apply to the builder stage only; the runtime stage's JVM settings SHALL NOT change.

#### Scenario: plain build
- **WHEN** `docker build .` runs with no build argument
- **THEN** sbt's JVM reports the configured maximum heap in the build log for both the dependency-resolution and the assembly step

#### Scenario: runtime image
- **WHEN** the final image's configuration is compared with the one from before this requirement
- **THEN** it is identical

### Requirement: CI fails before the image build runs out of heap
The CI docker-image job SHALL check the build log and SHALL fail, naming the file and the setting to raise, when the configured heap did not take effect or when sbt reported that garbage collection took more than half of its measuring window. The deploy workflow SHALL NOT be gated by this check. A failed image build SHALL still fail the build step itself.

#### Scenario: heap is tight
- **WHEN** the image builds but its log contains sbt's `were spent in GC` warning
- **THEN** the docker-image job fails and the message says where to raise the heap

#### Scenario: heap setting has no effect
- **WHEN** the log shows a maximum heap other than the configured one, or shows none
- **THEN** the docker-image job fails

#### Scenario: one sbt step shows no heap
- **WHEN** only the dependency-resolution step, or only the assembly step, shows the configured heap, however many lines it shows
- **THEN** the docker-image job fails

#### Scenario: healthy build
- **WHEN** both sbt steps show the configured heap and there is no such warning
- **THEN** the check passes
