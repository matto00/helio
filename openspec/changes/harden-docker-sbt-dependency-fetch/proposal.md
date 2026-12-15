## Why

HEL-2138 made the sbt install itself pinned, checksummed, bounded and retried. The very next Dockerfile step,
`RUN cd backend && sbt --server -batch update` (`[builder 9/11]`), still has the sbt launcher resolve sbt 2.0.9's own
boot artifacts (and then the build's plugins and libraries) from Maven Central through coursier, with no time bound,
no retry and no fallback. On 2026-12-14 that step failed three times (main run 49267966845, PR #1490, PR #1497): a
`429` from `repo1.maven.org` on `sbt-2.0.9.pom`, then `could not retrieve sbt 2.0.9`, and each cost a rerun. HEL-2138
also left four follow-ups: unbounded coursier downloads, an untested backoff delay, thin worst-case headroom against
the job's 8-minute limit, and no note on booting the image locally.

## What Changes

- The image's sbt resolution (launcher boot and build) gets a second, independent source for Maven Central artifacts
  (a public Maven Central mirror), so a `429` or transient error from `repo1.maven.org` falls through instead of
  failing. Artifact integrity is not weakened: the same coursier checksum verification applies, and the probe states
  which checksums are verified.
- The dependency-resolution step runs through a small script with a bounded number of attempts, exponential backoff
  and a wall-clock bound per attempt; every coursier download gets connect and read timeouts.
- Odd attempts use a Central-first list; even attempts use a mirror-only list, so a jar Central rate-limits after
  serving its metadata is fetched from the mirror on the retry (a mirror-first list does not work: coursier's local
  cache of the failed attempt wins, probe D0.6).
- The assembly step makes no network fetch (proven under `--network none`, probe D0.5) and runs under the repository
  list the successful attempt used.
- The CI job pre-pulls its base images under a time bound with bounded retries.
- A network-free self-test covers the retry and backoff path (including the delay values), with mutations that go
  red; it runs in CI beside the existing `selftest:docker-install-sbt`.
- A 429 simulation (a local fake repository) shows the current step failing (red, committed) and the new step
  surviving; the real CI docker-image job passes.
- The worst case of every download bound is written down against the job timeout with stated headroom; the job
  timeout is raised only if the arithmetic requires it.
- A dev note documents booting the image locally with placeholder `GOOGLE_*` values and `--add-host`.

## Capabilities

### New Capabilities

### Modified Capabilities
- `ci-production-image-build`: adds a requirement that sbt's own dependency resolution in the image build survives a
  rate-limited or transiently failing repository, with every download time-bounded and the worst case inside the job
  timeout.

## Impact

`Dockerfile`, a new `scripts/docker-sbt-update.sh` (name at the executor's discretion) and its self-test, a committed
sbt repositories file, `package.json` (one selftest script), `.github/workflows/ci.yml` (one selftest step, possibly
the docker-image `timeout-minutes`), a dev doc. No runtime-stage, jar, CD, registry or backend code change.
