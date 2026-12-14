## Context

See proposal.md - Why. The builder stage today: `apt-get install curl gnupg`, add `repo.scala-sbt.org` apt source,
`curl keyserver.ubuntu.com | apt-key add -`, `apt-get install sbt` (the runner script, currently 2.1.2), then
`RUN cd backend && sbt update` and `RUN cd backend && sbt assembly`. The project pins `sbt.version=2.0.9`
(`backend/project/build.properties`). The sbt 2 runner defaults to the thin client (`entering thin client - BEEP
WHIRR`), which starts the sbt server in the background and waits up to 300 s; the launcher jar is fetched from
Maven Central by the runner at first start. CI's other backend jobs use `sbt/setup-sbt@v1` and
`scripts/ci-sbt.sh --server` (one foreground JVM, no sbtn) and have not shown this failure.

Observed (job 151383789165 attempt 1): thin client start, 300 s silence, `sbt server did not start within 300 seconds`,
`cat: .../sbt-launch-2.1.2.jar.sha1: No such file or directory`, then the shasum message. Hypothesis to confirm
or refute by probe (task 1): the runner's launcher download (curl, apparently without a time bound) stalled on
Maven Central; the 300 s client wait expired; the runner's verification then ran against a `.sha1` that was never
written, producing the misleading "shasum mismatch". The probe must name the real mechanism before code changes.

Probe result (evidence/probe.txt, red-repro.txt): confirmed with one refinement. The fetch need not stall; it
only has to fail once. The runner's `curl --fail --silent` (no timeouts, status ignored) leaves no `.sha1`; because
sbt 2 runs the runner as the background server of the thin client, the client then waits its full 300 s for a
server that already died, and the dead server's stderr ends in the false "shasum mismatch". Reproduced
deterministically (`SBT_LAUNCH_REPO` pointing at a refusing address): identical output, 301 s.

## Goals / Non-Goals

**Goals:**
- No run-time launcher download in the image build; sbt arrives verified against a pinned SHA-256.
- Bounded timeouts and retries on every fetch; a failure names URL + cause (transport vs checksum).
- Dependency resolution runs in the foreground (no thin client / background server).
- A failable self-test for the install script, run in CI.

**Non-Goals:**
- Changing the runtime stage, the jar, `ENTRYPOINT`, `HEALTHCHECK`, users or ports.
- Changing CD, registries, secrets, base images, or Maven dependency resolution itself (coursier fetches of
  library jars keep their own behaviour).
- Adding a docker layer cache or Actions cache to the image job (HEL-1299 budget; the existing
  spec forbids cache entries from this job).
- Changing ci-sbt / setup-sbt jobs.

## Decisions

**D1. Install sbt from the pinned official tarball instead of the apt repository.** A new script
(`scripts/docker-install-sbt.sh`, name final at executor's discretion) downloads the sbt universal tarball for a
pinned version (match `backend/project/build.properties`, 2.0.9, unless the probe shows a reason otherwise) from
the official GitHub release URL, verifies it against a pinned SHA-256, extracts it under `/opt/sbt` and links
`sbt` onto PATH. **Single source of truth for the pin:** the version and SHA-256 are constants in the install
script itself; the Dockerfile passes no version/checksum ARG and only invokes the script. The self-test reads the
pin from that same script (never a copy) and asserts its version equals `sbt.version` in
`backend/project/build.properties`. The script header states that bumping `sbt.version` requires bumping both
constants (an sbt bump turns the self-test red until then, by design), and the executor derives the SHA-256
independently (download + `sha256sum`, cross-checked with the release's published `.sha256`). The tarball ships the
launcher jar inside it, so the runner never downloads `sbt-launch-*.jar` (the executor must verify this against the
tarball's runner, not assume it). Alternatives: (a) keep apt sbt and pre-place the launcher jar + `.sha1` in
`~/.cache/sbt/boot/...` with a pinned checksum - keeps two moving parts (apt repo + keyserver + launcher path
layout tied to runner internals); (b) wrap `sbt update` in a retry - forbidden by the brief (blind retry, keeps
the misleading error and the 300 s stall). Also removes the deprecated `apt-key` + plain keyserver fetch.
If the probe shows the tarball runner still downloads the launcher, fall back to (a) with a pinned SHA-256 and
the same retry/timeout wrapper, and record why in this design.

**D2. Every fetch is bounded and its failure is named.** `curl --fail --location --connect-timeout <s>
--max-time <s>` inside a loop of N attempts with backoff; after each attempt compute `sha256sum` and compare with
the pinned value. Messages distinguish `download failed (<curl exit/HTTP>)` from `checksum mismatch: expected
<x> got <y> (<bytes> bytes)`, always with the URL. Exit non-zero after the last attempt. Concrete bounds:
`--connect-timeout 15`, `--max-time 60`, 3 attempts, backoff 2 s then 4 s: worst case 3 x 60 + 6 = 186 s, which
with the ~195 s measured build stays inside the job's 8-minute `timeout-minutes` (the 58 MB tarball normally takes
a few seconds from GitHub). The self-test may override the bounds/backoff through environment variables so it runs
fast; the defaults are the values above.

**D2a. Falsifiable "no launcher download" signal.** The runner logs a launcher download only under debug, so a quiet
build log proves nothing. The Dockerfile asserts after `sbt update` that `/root/.cache/sbt/boot/sbt-launch` does
not exist (the directory the apt runner's download writes to), failing the build with a message naming it if it
does. The executor shows this assertion goes red against the current apt-based builder (so it is a real signal)
and green against the new one.

**D3. Foreground sbt in the image.** Run `sbt --server -batch update` / `... assembly` (or the runner's
documented equivalent for disabling the thin client, verified against the pinned runner's `--help`), matching
ci-sbt.sh's `--server` precedent, so any boot failure is in the build log immediately.

**D4. Self-test.** `scripts/docker-install-sbt.selftest.sh` runs the install script against a local stub
(file:// URLs or a PATH-stubbed `curl`, no network) for: good artifact (passes), empty body, HTML body,
truncated body, wrong checksum (each fails naming expected/actual), transient failure then success (passes after
retry), persistent transport failure (fails naming the transport error). It takes the script under test as an
optional argument so mutated variants (checksum check removed, retry removed) are proven to go red. Wired as an
npm script and one CI step beside the other selftests; pre-commit parity per `check-precommit-ci-parity`.

**D5. `.dockerignore`.** Add `**/.env`, `**/.env.*`, `!**/.env.example`, `**/*.env` (with `!**/*.env.example` if
needed), `.concertino/` and `scripts/concertino/`. The Dockerfile only COPYs `backend/`, so nothing the image
needs is excluded; verify with a build.

## Risks / Trade-offs

- [GitHub release download is also a network dependency] → bounded retries + named failure; one artifact instead
  of apt repo + keyserver + Maven launcher (three fetches today).
- [Pinned version drifts from build.properties] → the self-test asserts the script's pinned version equals
  `sbt.version` in `backend/project/build.properties` (D1).
- [Residual: Maven Central stalls inside `sbt update`] → after this change the launcher still resolves the sbt
  2.0.9 core and library jars through coursier (its own retry behaviour, a non-goal here). In the foreground that is
  bounded only by the job's 8-minute timeout and its error is coursier's own. A future stall there is not a
  regression of this fix.
- [Probe hygiene] → probes copy only `backend/project/build.properties`, `plugins.sbt`, `project/*.scala` and
  `backend/build.sbt` into scratch; never bind-mount `backend/` (it holds a local `.env`).
- [Runner flags differ between sbt 2.0.x and 2.1.x] → verify `--server`/no-client flag against the pinned runner.
- [Heavy local verification] → real `docker build` under `nice -n 19`, at most a few times, counted in evidence;
  images removed by exact id; nothing pushed.

## Gate-Chain Implications Checklist

Not applicable unless the executor touches `.husky/**` or a script `.husky/pre-commit` invokes. If parity requires
adding the self-test to `.husky/pre-commit`, answer: What does it execute? / What environment does it inherit, and
from where? / Does it write anything outside its own sandbox? / Does it behave differently from a linked worktree
than from a main checkout? / What happens on its first run?
