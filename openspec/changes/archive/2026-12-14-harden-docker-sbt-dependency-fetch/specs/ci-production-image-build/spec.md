## ADDED Requirements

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
