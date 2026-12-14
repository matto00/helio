- `Dockerfile` — builder stage installs sbt via scripts/docker-install-sbt.sh (no apt/keyserver), runs `sbt --server -batch`, asserts no launcher download
- `.dockerignore` — no env file at any depth, `.concertino/`, `scripts/concertino/` can enter the build context
- `scripts/docker-install-sbt.sh` — pinned version + SHA-256, bounded retried curl, named failures, tarball install
- `scripts/docker-install-sbt.selftest.sh` — network-free self-test (good/empty/HTML/truncated/mismatch/transient/persistent/bounds/pin/Dockerfile wiring)
- `package.json` — `selftest:docker-install-sbt` script
- `.github/workflows/ci.yml` — runs the self-test beside the other selftests
- `openspec/changes/pin-docker-sbt-launcher/**` — planning artifacts, evidence (probe, red-repro, mutations, docker-build, after), design Context refinement

Root cause: sbt runner script (apt sbt 2.1.2) fetches the launcher jar/.sha1 with an unbounded, silent `curl --fail --silent` and ignores
failures; the thin client waits 300 s for the dead background server, then the false "(shasum mismatch)". Probe: evidence/probe.txt;
reproduction: evidence/red-repro.txt.
