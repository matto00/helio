## Why

The CI `docker-image` job intermittently fails in `RUN cd backend && sbt update` with `failed to download launcher jar ... (shasum mismatch)`, costing a ~30-minute rerun each time (five occurrences recorded between 2026-11-30 and 2026-12-13). The Dockerfile installs sbt from the scala-sbt apt repository, whose runner script downloads the sbt launcher jar from Maven Central at first run, inside the sbt 2 thin client's background server start, with a 300 s wait and a misleading error when that download stalls or fails.

## What Changes

- Probe and record the root cause first: how the apt sbt runner fetches `sbt-launch-<v>.jar` and its `.sha1`, what it does on a stalled, empty or failed response, and why the error names a checksum.
- Replace the apt-repository sbt install (and its `apt-key` keyserver fetch) in the builder stage with a single install step that obtains sbt from a pinned version and pinned SHA-256 checksum, with bounded timeouts and retries, and that fails naming the cause (network/HTTP failure vs checksum mismatch) — so no runtime launcher download remains in the build.
- Run the dependency-resolution and assembly steps without the thin client's background server, so a launcher/boot problem fails in the foreground with its own error instead of after a 300 s wait.
- Add a self-test, run in CI, proving the install step refuses an empty, truncated, HTML or mismatched download and names the cause, and that it retries a transient failure.
- Harden `.dockerignore` so the build context can never include a `.env` file.

## Capabilities

### New Capabilities

### Modified Capabilities
- `ci-production-image-build`: adds a requirement that the image build obtains sbt through a pinned, checksum-verified, retrying download that names its failure cause, with no unverified download.

## Impact

- `Dockerfile` (builder stage only; runtime stage, `ENTRYPOINT`, `HEALTHCHECK`, user and jar layout unchanged).
- A new install script under `scripts/` plus its self-test, an npm script and one CI step for the self-test.
- `.dockerignore`.
- CD (`cd-backend.yml`) builds the same Dockerfile and benefits unchanged; no workflow change to CD, no secrets, no registry change.
