- `scripts/docker-sbt-update.sh` — 4 GB maximum heap (`heap_max`), `-Xms1024m`, `-Xss4M`, `-Xlog:gc+init:stdout` before the caller's `SBT_OPTS`; marker line before `assembly`
- `scripts/check-image-build-heap.sh` — new: check on the image build log (heap shown by both sbt steps, value, sbt GC warning)
- `scripts/docker-sbt-update.selftest.sh` — heap cases, check cases, ci.yml wiring cases
- `.github/workflows/ci.yml` — docker-image job saves the build log under `pipefail` with `2>&1`, runs the check; time budget comment
- `docs/backend-image.md` — the builder's heap, where to change it, the check

## Root cause record

- **Root cause:** the Dockerfile's builder stage (`docker-sbt-update.sh`) set no `-Xmx`, so the sbt runner gave the JVM 1 GB and `assembly` ran out of it.
- **Probe:** `assembly` in the builder image at default and larger heaps (design.md table; `evidence/summary.txt`, `evidence/gc-summary.txt`).
- **Probe output:** default: OutOfMemoryError, 188 full GCs, `Heap Max Capacity: 1G`; 1536m and above pass.
