## Standing Constraints

## 1. Red

- [x] 1.1 Add the heap cases to `scripts/docker-sbt-update.selftest.sh` and save the red run verbatim as `evidence/red-selftest.txt`

## 2. Fix

- [x] 2.1 `scripts/docker-sbt-update.sh`: 4 GB maximum heap, `-Xms1024m`, `-Xss4M` and `-Xlog:gc+init:stdout` in `sbt_opts_for`, before the caller's options
- [x] 2.2 `scripts/check-image-build-heap.sh`: the check on a build log
- [x] 2.3 `ci.yml` docker-image job: save the build log (`pipefail`), run the check, update the time budget comment
- [x] 2.4 `docs/backend-image.md`: the heap, where to change it, and the check

## 3. Proof

- [x] 3.1 Green selftests (`docker-sbt-update`, `docker-install-sbt`), saved verbatim; one mutation per new guard, each red
- [x] 3.2 A full local `docker build` passes, its log shows `Heap Max Capacity: 4G` in both sbt steps (three lines: `update` starts two JVMs), and the check passes on it; the check fails on the CI log of the failed job
- [x] 3.3 The final image's `Config` is identical before and after
