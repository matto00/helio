## Why

The image build's sbt runs with the sbt runner's default 1 GB heap. The backend has grown to 1,052 main sources and no longer compiles in it: PR #1590's docker-image job ran out of heap, and the release build uses the same Dockerfile.

## What Changes

- `scripts/docker-sbt-update.sh` passes sbt a 4 GB maximum heap and makes the JVM print the maximum it really got.
- A small script, run by the CI docker-image job on the saved build log, fails the job when the heap did not take effect or when sbt reports that it is short of heap.
- The existing selftest covers both; the time budget comment in `ci.yml` and `docs/backend-image.md` are updated.

## Capabilities

### Modified Capabilities

- `ci-production-image-build`: adds the heap requirement and the CI heap check.

## Impact

Builder stage and CI only. No product code, no change to the runtime stage or `cd-backend.yml`.

## Non-goals

- Reducing the compile's memory use.
- Any heap change outside the image build.
