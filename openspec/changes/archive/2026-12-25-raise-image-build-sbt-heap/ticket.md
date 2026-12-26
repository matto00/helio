# HEL-2278: The backend image build runs out of memory: sbt has only 1 GB of heap in the Dockerfile

## Description

The `docker-image` CI job failed on PR #1590 with `java.lang.OutOfMemoryError: Java heap space` while sbt compiled the backend's 1,052 main sources. That PR has no backend change. `cd-backend.yml` builds the production image from the same Dockerfile, so a release can fail at the same step. This blocks v0.10.7.

Evidence from the CI logs: sbt runs with its default heap in the image build ("max 1.00GB"). Worst GC share: 6f3ac786c (1,030 sources) 56%; fef23d2dd (1,037) 62%; ca0b53247 (1,052, HEL-604) 98%, passed; #1590 (same backend) 98%, failed.

## Acceptance Criteria

- The image build gives sbt enough heap, chosen from a measurement, and the build log shows the real maximum. HEL-1273 found that `-J-Xmx3g` alone still gave 1 GB on the runner, so check the effect, not the setting.
- The heap applies to the build stage only. The runtime image and its JVM settings do not change.
- The build works on the CI runner and on the CD runner, and still builds on a developer machine.
- CI fails, or warns clearly, before the heap gets this tight again.

## Scope (driver)

No product code. No change to `cd-backend.yml`. No image push.
