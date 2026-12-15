## Context

See proposal.md - Why. Builder stage today (main 50e385fac): `scripts/docker-install-sbt.sh` installs sbt 2.0.9 from
the pinned, SHA-256-verified GitHub tarball (3 attempts, `--connect-timeout 15 --max-time 60`, backoff 2 s then 4 s;
worst case 186 s). Then `RUN cd backend && sbt --server -batch update` followed by an assertion that
`/root/.cache/sbt/boot/sbt-launch` does not exist, then `COPY backend/` and `RUN cd backend && sbt --server -batch
assembly`. The CI job (`.github/workflows/ci.yml`, `docker-image`) builds with no layer cache, `timeout-minutes: 8`,
and HEL-1427 measured the whole build at ~195 s.

The three failures (orchestrator-confirmed from attempt-1 logs) are all at `[builder 9/11]`, about 7 s in: the
launcher's coursier resolving `org.scala-sbt:sbt:2.0.9`. Run 49267966845 shows coursier tried two repositories
(`repo1.maven.org` and `repo.scala-sbt.org`, which also answered with Central's 429), so it already walks a
repository list and reports every repository's error. Today every repository in that list is ultimately Maven Central,
so a Central rate-limit fails all of them at once.

The checksum guarantee HEL-2138 established covers the sbt runner and launcher (pinned SHA-256). Artifacts coursier
resolves are verified by coursier against the `.sha1`/`.md5` files the repository serves; that is today's behaviour
and it is not to be weakened.

## Goals / Non-Goals

**Goals:**
- A 429 or transient error from Maven Central during `[builder 9/11]` does not fail the build (cause level: a second
  source; belt: a bounded, tested retry).
- Every download in the image build has a time bound; the worst case fits the job timeout with stated headroom.
- The backoff path is tested, network-free, in CI, with mutations proving the test can fail.
- A red-then-green 429 simulation for this step, raw output committed.
- A dev note on booting the image locally.

**Non-Goals:**
- Changing the runtime stage, the jar, `ENTRYPOINT`, CD, base images or registries.
- Changing `scripts/docker-install-sbt.sh`'s pin or checksum logic (its bounds may be retuned only if D4's arithmetic
  needs it, with the self-test kept green).
- A docker layer cache or Actions cache for the image job (the existing spec forbids cache entries).
- Changing the other CI sbt jobs (`ci-sbt.sh`, `setup-sbt`).
- Pre-pinning every sbt boot artifact individually (sbt 2.0.9 boot resolves on the order of a hundred jars; a
  per-artifact SHA-256 manifest would be a large, hand-maintained list that breaks on every sbt bump, while coursier
  already checksum-verifies each artifact). Rejected below, D1 alt (b).

## Decisions

**D0. Probe first (Iron Law: no fix without a probe-confirmed mechanism).** Before writing implementation code the
executor confirms, inside the builder base image with the pinned sbt installed (`docker run`, `--network host`,
copying only `backend/project/build.properties`, `plugins.sbt`, `project/*.scala` and `backend/build.sbt` into a
scratch dir; never bind-mounting `backend/`, which can hold a local `.env`), and records in
`evidence/probe.txt`:
1. The exact mechanism the launcher and the build use to choose repositories, and that
   `-Dsbt.repository.config=<file>` plus `-Dsbt.override.build.repos=true` (or whatever the pinned 2.0.9 runner
   documents) governs BOTH the launcher's boot resolution of `org.scala-sbt:sbt:2.0.9` and the build's plugin and
   library resolution.
2. Whether coursier, on a `429` (and on a connection refusal) from the first repository, continues to the next
   repository for that artifact. This is the property D1 depends on; if it does not hold, D1 is replaced by D2 alone
   and design.md is revised before implementing (no silent substitution).
3. Which HTTP client coursier uses here, and whether the JVM properties
   `sun.net.client.defaultConnectTimeout` / `sun.net.client.defaultReadTimeout` bound its downloads (prove it against
   a local server that accepts and never answers: the read timeout must fire). If they do not, find the mechanism
   that does, or rely on D2's per-attempt wall bound and say so.
4. The checksum policy in effect for these resolutions (which algorithms are checked, and whether a missing checksum
   file is accepted), unchanged before vs after.
5. Whether `sbt --server -batch assembly` after a completed `update` makes any network request (for example by
   running it with no network). The Scala 2.13 compiler bridge is a likely compile-time fetch; name every artifact
   assembly fetches, if any.
6. (Skeptic-design-1 #1.) Coursier's fall-through granularity: with a two-repository list, make the first repository
   serve a module's `.pom` and answer `429` for its `.jar`, and record whether the jar is retried from the second
   repository (expected: no, the jar comes only from the repository that served the metadata) and what a second
   resolution attempt with the SAME list does (expected: the cached metadata sends it back to the first repository).
   Then confirm D2's order switch (attempt 2 lists the mirror first) does fetch that jar from the mirror.
7. That the pinned 2.0.9 launcher and the build accept a local fake repository: an `http://localhost` entry may be
   rejected as insecure. Record what works (an insecure-protocol allowance in the repositories file, or an HTTPS fake
   with a throwaway certificate supplied through a throwaway trust store in `SBT_OPTS`); whichever is used applies
   identically to the red and green runs.
8. That a timed-out attempt leaves no JVM behind: the sbt runner starts java as a child; `timeout --kill-after` (or
   a process group kill) must take the JVM with it.
9. The healthy `update` duration on this machine and in CI logs, as the floor for D2's per-attempt bound.
10. Base-image pulls (D4a): whether `docker build` with the default (docker) builder uses locally present base images
   without contacting the registry, so a bounded pre-pull step bounds them.

**D1. A second source for Maven Central artifacts (cause level).** Commit an sbt repositories file (for example
`scripts/docker-sbt-repositories`, final name at the executor's discretion) listing `local`, Maven Central, and then
Google's public Maven Central mirror (`https://maven-central.storage-download.googleapis.com/maven2/`) as a
fallback, and make the builder use it for both launcher boot and build resolution (D0.1). What D1 alone covers is
module metadata: a `429` from `repo1.maven.org` for a `.pom` falls through to the mirror for that module (D0.2). It
does NOT cover a `429` on a jar whose `.pom` Central already served: coursier fetches a module's artifacts only from
the repository that served its metadata (D0.6 confirms or refutes). That case, the likely one when a rate limit
starts part way through a ~100-artifact resolution, is covered by D2's list switch below (even attempts use a mirror-only list; see its REVISED note), not by D1. The mirror is a different service from
Central's rate limiter, the same artifacts and checksum files; coursier verifies each artifact against the checksum
served alongside it exactly as it does for Central today (D0.4 states it; no `checksums` setting is relaxed). This
follows HEL-1452's precedent for Docker Hub (a Google mirror for a rate-limited public registry). The executor
verifies the mirror serves the `.sha1` for `sbt-2.0.9.pom` and the jars it resolves. If the plugin
(`sbt-assembly`) or any artifact is not on Maven Central (and so not on the mirror), keep whatever repository it needs
in the file and say so. Alternatives: (a) mirror only, Central dropped: one fewer source, and a mirror outage then
fails every build; rejected, Central first keeps today's primary path. (b) Pin every boot artifact by SHA-256 in the
install step: see Non-Goals. (c) Retry only: works but leaves every attempt hitting the same rate-limited host; kept
as the belt (D2), not the fix.

**D2. A bounded, tested retry with backoff around resolution (belt).** A new script (for example
`scripts/docker-sbt-update.sh`) replaces the Dockerfile's inline `sbt --server -batch update` and keeps the existing
launcher-jar assertion (moved into the script or left in the `RUN`, either way still failing the build if
`/root/.cache/sbt/boot/sbt-launch` exists). It runs the resolution up to N attempts (default 3), each under a
wall-clock bound (`timeout --kill-after`, so no JVM outlives the attempt, D0.8; the bound has a floor of at least
2x the measured healthy duration, D0.9), with exponential backoff between attempts (default 10 s then 20 s, or values
D4 justifies). **List switch (REVISED after D0.6, evidence/probe.txt):** odd attempts use the Central-first list (`local`,
Central, mirror); even attempts use a MIRROR-ONLY list (`local`, mirror). D0.6 refuted the original "mirror first over
the same entries" idea: coursier looks in the local cache of every listed repository before it downloads, so metadata
and jar bindings cached from a failed Central-first attempt win whatever the order, and a mirror-first retry still
fetched the jar from the rate-limited fake. A mirror-only list has no Central entry to be bound to, and with the failed
attempt's cache kept it succeeded (D0.6 case D). Odd attempts keep Central first so the primary path is tried first and
a mirror outage cannot fail a build Central alone would pass (attempt 3 is Central-first again). The assembly step uses
the list of the attempt that succeeded (D3), because the cache is keyed by URL. Coursier's cache persists between
attempts, so artifacts already verified under a repository's URL are reused rather than refetched. It passes D1's
repository settings and D0.3's download timeouts through `SBT_OPTS` (or the runner's documented equivalent). Every
failed attempt prints `sbt update attempt k/N failed (exit c)` to stderr; after the last it exits non-zero with the
last attempt's own output left in the log. Test-only overrides (the self-test sets them; the image build sets none):
the sbt command, attempts, backoff base, per-attempt bound, and a sleep command, mirroring
`docker-install-sbt.sh`'s override style.

**D3 (RESOLVED by D0.5; supersedes the text below).** D0.5 found that assembly after a completed `update` makes NO network
request: it succeeded under `--network none`, compiler bridge included, so no pre-resolve step exists. `RUN --network=none`
is NOT added: it needs BuildKit, this machine has none (no buildx), so the real `docker build` of task 3.4 and any
developer's local legacy build would break, and D3's own rule is that both CI's and CD's builders must be shown to honour
it. Enforcement is by evidence (`evidence/probe.txt` D0.5, rerun on the final Dockerfile by `evidence/docker-build.txt`),
and a regression (an sbt bump whose assembly needs a fetch) surfaces as an unretried failure at step 11, as today. The
assembly RUN does use the winning attempt's repository list: the update script records it and runs assembly under it
(`docker-sbt-update.sh assembly`), since the cache is keyed by URL. Original text, kept for the record:
Everything assembly needs is resolved inside the retried, bounded step.
If D0.5 names a fetch (for example the compiler bridge), the retried step pre-resolves it too (for example by also
running the task that resolves the bridge, or a compile of a throwaway empty source set in the dependency layer:
executor's choice, proven by D0.5's no-network rerun), so no download is left for step 11. Then the assembly `RUN`
uses `RUN --network=none`, which both proves and enforces it, provided BOTH builders that build this Dockerfile
honour it: CI's `docker-image` job and CD's `cd-backend.yml` build (around line 46). Check both (CD by reading its
build invocation and builder, not by running CD). If either cannot honour it, do not use it; record D0.5's
no-network evidence instead and say the enforcement is by evidence only. Only if pre-resolution proves impossible
does assembly itself run through D2's script, with its attempts counted in D4.

**D4a. Base-image pulls get a bound (skeptic-design-1 #3).** In the CI `docker-image` job, add a step before the
build that pre-pulls both base images (`mirror.gcr.io/library/eclipse-temurin:21-jdk-jammy` and `:21-jre-alpine`,
read from the Dockerfile's `FROM` lines rather than duplicated by hand if practical) with a bounded number of
attempts, backoff, and a per-pull bound (`timeout`), plus a step-level `timeout-minutes`. D0.10 confirms the build
then uses the local images with no registry contact. CD (`cd-backend.yml`) is a non-goal: its base pulls stay bounded
only by its job timeout, stated in design.md as an accepted gap since CD is not where the observed failures happen
and touching CD is out of scope; the Dockerfile-level bounds (D2, D3) apply to CD unchanged.

**D4a revision (D0.10).** BuildKit's local-first use of a pre-pulled base image could not be probed here (no buildx;
the legacy builder was shown to use local images with no registry contact). So the pre-pull is not the only bound: the
`docker build` step also carries its own step-level `timeout-minutes` (D4), which bounds a stalled `load metadata` or
pull whatever BuildKit does. The pre-pull is a script, `scripts/docker-prepull-base-images.sh` (reads the two `FROM`
images from the Dockerfile and `BASE_REGISTRY`; 3 attempts, `timeout --kill-after` 45 s per pull, backoff 5 s then
10 s), with its own small self-test.

**D4 numbers (fills in D4 below).** Measured (evidence/probe.txt D0.9, CI logs): healthy update 37.9 / 45.7 / 42.8 s,
assembly 108 / 143 / 135 s, install 3.6 s, export about 10 s, base pulls about 5 s. Bounds chosen: update 3 attempts x
180 s (3.9x the worst healthy Central-first 45.7 s; 2x the slowest measured mirror-only cold resolution, about 90 s: 28.9 s, 61 s, 72 s and 93.6 s wall including a checksum pass, the path that rescues a jar 429; skeptic-final-1 CR 2), backoff 10 s + 20 s, sun.net connect 15 s and read 30 s;
pre-pull 3 x 45 s + 5 s + 10 s per image (9x the healthy pull). Worst case, all sequential and every bound hit, each
`timeout` counting its 5 s `--kill-after` grace (a bounded attempt lasts bound + 5 s): pre-pull 2 x (3 x 50 + 15) = 330 s;
build step = install 186 + update (3 x 185 + 30 = 585) + assembly allowance 180 (measured max 143, CPU-bound, no
network) + copies and export allowance 30 = 981 s; job set-up/report/clean-up allowance 40 s. Total 330 + 981 + 40 =
1351 s. With the required 60 s of headroom: 1411 s, so `timeout-minutes` goes 8 -> 24 (1440 s, headroom 89 s); the
pre-pull step is 6 min (360 s over its 330 s) and the build step 17 min (1020 s over its 981 s). Both step clamps run to
1380 s, which with the 40 s set-up allowance (1420 s) still fits inside the job's 1440 s. A healthy run is unchanged at
about 220 s. (History: the first arithmetic omitted the grace, 1126 s / 20 min, evaluation-1 CR-1; the 120 s bound gave
1171 s / 21 min and was raised to 180 s because every measured mirror-only resolution was 61-94 s, under 2x, skeptic-final-1 CR 2.)

**D4. Worst-case budget, stated.** Write the arithmetic in design.md and a comment at the job's `timeout-minutes`:
base-image pre-pull (D4a's bound), install (186 s today), resolution
(N x per-attempt bound + backoff sum), assembly (measured, no network), plus the measured remainder. The worst case
must leave at least 60 s of headroom. If it does not fit in 8 minutes, raise `timeout-minutes` to the smallest value
that does and say why (HEL-2130 edited `ci.yml` on main: merge main before touching it). A raise is preferred to
squeezing bounds so tight that a healthy-but-slow fetch fails.

**D5. Backoff self-test.** `scripts/docker-sbt-update.selftest.sh`, network-free, using a stub sbt (a script that
fails k times then succeeds, or always fails) and a stub sleep that records its argument: asserts success after
retry, failure after N attempts with the attempt messages, the exact backoff delays requested (the delay values are
the "untested backoff path" HEL-2138 left), the per-attempt bound is applied (a stub that hangs is cut off, and its
child process does not survive), the list switch (the stub sbt records which repositories file each attempt was
given: Central-first on attempt 1, mirror-only on attempt 2, Central-first on attempt 3), the assembly mode using the
winning list, and the launcher-jar assertion. Mutants also include "list switch removed". It takes the script under test as an optional argument so mutants (retry removed, backoff
removed, wrong backoff growth, per-attempt bound removed) are each shown to go red (`evidence/mutations.txt`). Wired
as `npm run selftest:docker-sbt-update` and one CI step beside `selftest:docker-install-sbt`; pre-commit parity per
the repo's `check-precommit-ci-parity` convention, whatever it requires (follow how HEL-2138 wired its selftest). If
D4 retunes `docker-install-sbt.sh`'s bounds, the backoff assertion there is added to its self-test too.

**D6. 429 simulation, red first.** A local fake repository (a small Node script under `scripts/` or the change's
evidence harness; Node, not Python) that answers `429` for requests matching a configurable path pattern
(`sbt-2.0.9.pom` and, for a stronger run, every path) for the first K requests or always, and otherwise proxies to the
real `repo1.maven.org`. The simulation runs the builder step inside the builder base image with `--network host`.
- **The simulated production repository list (skeptic-design-1 #4).** Main's step resolves through the launcher's
  default list: `local`, Maven Central (`repo1.maven.org`) and `repo.scala-sbt.org` (D0.1 records the exact default
  list of the pinned 2.0.9 launcher). Run 49267966845 attempt 1 shows `repo.scala-sbt.org` answering with Central's own
  429 (`... 429 for URL: https://repo1.maven.org/maven2/org/scala-sbt/sbt/2.0.9/sbt-2.0.9.pom) while downloading
  https://repo.scala-sbt.org/...`), i.e. it fronts Central. So the simulation replaces BOTH entries with the fake
  (two fake paths, both 429ing), and nothing else; `repo.scala-sbt.org` is not left real. The only addition to main's
  literal step is `SBT_OPTS` carrying `-Dsbt.repository.config=<sim file>`, the override flag D0.1 names, and
  whatever D0.7 needs to reach the fake (the same in red and green).
- **Red (committed before any implementation code):** main's literal step (`sbt --server -batch update`) against the
  simulated list, fake answering 429 for `sbt-2.0.9.pom`. It must fail with coursier's `429` / `could not retrieve
  sbt 2.0.9`, raw output committed as `evidence/red-429.txt`.
- **Green, metadata 429 (D1):** the new step with D1's committed repositories file, transformed only by replacing the
  Maven Central URL with the fake that always 429s; it must succeed via the mirror (`evidence/green-429-mirror.txt`).
- **Green, jar 429 after metadata (D1 + D2 order switch):** the fake proxies Central for every `.pom` but answers 429
  for every `.jar`, mirror present; it must succeed, and the output must show attempt 1 failing and a mirror-only
  attempt 2 succeeding (`evidence/green-429-jar.txt`). Before the fix, the same simulation is recorded failing too.
- **Green, retry only (D2):** the fake answers `429` for the first K requests then proxies, mirror removed from the
  file, so only D2 can save it; it must succeed, and the output must contain D2's `attempt 1/N failed` line and the
  backoff (so coursier's own internal retries absorbing the burst does not count) (`evidence/green-429-retry.txt`).
- The mirror's checksum files are checked for EVERY artifact the resolution fetches (from coursier's cache listing),
  not one sample (`evidence/mirror-checksums.txt`).
- A real, unmodified `docker build` of the branch (nice -n 19, one at a time) succeeds (`evidence/docker-build.txt`),
  and the real CI docker-image job passes on the PR.
Every fake server and container started is stopped by exact PID / container id; images built are removed by exact id.

**D7. Dev note.** Add a short section (in `docs/deployment.md` or a new `docs/backend-image.md`, executor's choice,
linked from the other) on building and booting the image locally: `docker build`, `docker run --network host`, the
`--add-host <host's hostname>:127.0.0.1` the JVM needs (HEL-2138 evaluation-1 observed `UnknownHostException` without
it), placeholder `GOOGLE_CLIENT_ID=placeholder`/`GOOGLE_CLIENT_SECRET=placeholder`, a local `DATABASE_URL`, `PORT`,
and `curl localhost:<port>/health`. Placeholders only: never read `infra/.env.deploy` or any `.env` to write it.

## Risks / Trade-offs

- [The mirror is another network dependency] → it is only tried after Central fails, and D2 still bounds the whole
  step; a mirror outage cannot fail a build Central would have passed.
- [The mirror lags Central for a brand-new artifact] → Central stays first; on an sbt bump, D1's file needs no
  change, and a lag only matters during a coincident Central 429.
- [coursier does not fall through on 429] → D0.2 decides it before implementation; the design is revised, not
  silently substituted.
- [JVM timeout properties do not reach coursier] → D0.3; the per-attempt wall bound in D2 still bounds the step, and
  the spec's "a download stalls" scenario is revised to match (spec and design together, never design alone).
- [Retries extend a genuinely broken build] → bounded by D4's arithmetic and still inside the job timeout.
- [Heavy local verification] → docker builds one at a time under `nice -n 19`; no buildkit job or container left
  running; only images this lane built are removed, by exact id.
- [Probe hygiene / secrets] → no bind mount of `backend/` or the repo root; no `.env` read, copied or printed.

## Gate-Chain Implications Checklist

Not applicable unless the executor touches `.husky/**` or a script `.husky/pre-commit` invokes. If D5's pre-commit
parity requires adding the self-test there, answer in this section before Delivery: What does it execute? / What
environment does it inherit, and from where? / Does it write anything outside its own sandbox? / Does it behave
differently from a linked worktree than from a main checkout? / What happens on its first run?
