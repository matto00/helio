## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: df56194ed5fc1c4cf3affc058cd4a11888c44227 (base bd4fff4198f59098fc67044ff08a6b73b879df09, resolved live).
Commits: b87a56d5b (plan + probe + red), df56194ed (implementation + evidence).

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (root cause confirmed by a probe before any change): probe.txt and red-repro.txt were committed in b87a56d5b,
  which contains no implementation file (`git show --stat b87a56d5b`: planning artifacts and evidence only). The
  red shows the CI message sequence exactly, including the 300 s thin-client wait. The mechanism is that the apt
  runner's `download_url` runs `curl --fail --silent` with no timeouts, `acquire_sbt_jar` ignores the result, and
  `cat` of the missing `.sha1` gives the false "shasum mismatch". That mechanism accounts for the
  `cat: ... No such file` line in CI. I did not re-run the 301 s red container. It is the executor's artifact, and
  it agrees with the runner excerpts quoted in probe.txt.
- AC2 (reliable, pinned, checksummed, retried, failure names its cause): `scripts/docker-install-sbt.sh` pins
  2.0.9 and a SHA-256, runs `curl --fail --connect-timeout 15 --max-time 60`, makes 3 attempts with 2 s then
  4 s backoff (worst case 186 s, as in D2), and prints either `download failed (<curl error>)` or
  `checksum mismatch: expected X got Y (N bytes)`, each with the URL.
- AC3 (no unverified download): the tarball is verified before extraction. I checked the pinned runner
  (`sbt/bin/sbt` from the 2.0.9 tarball): it calls `acquire_sbt_jar` only when `bin/sbt-launch.jar` is missing,
  and the tarball ships that jar. `--server` sets `use_sbtn=0`, so sbtn is never fetched either. The D2a
  assertion in the Dockerfile fails the build if `/root/.cache/sbt/boot/sbt-launch` appears. Coursier resolution
  of sbt core and libraries is a non-goal stated in the design.
- AC4 (image builds and runs the backend as before): my own fresh build passed (details in Phase 2). The runtime
  stage is unchanged in the diff, and the jar is the same size as in the executor's build (323179607 bytes).
- Tasks 1.1–4.4 are all checked and match the diff. There is no scope creep: the Dockerfile builder stage, one
  install script and its self-test, one npm script, one CI step, `.dockerignore`. The spec delta is ADDED-only and
  `openspec validate` passes.
- CONSTRAINTS C1–C15 are honored. No env file is read or sent in the context. Each file the PR creates is under
  400 lines (75 and 134). Evidence is committed as .txt. The executor left no stray images or containers: the
  only dangling image from today was mine, and I removed it.

### Phase 2: Code Review — PASS
Issues: none blocking.

I ran these gates myself (none of the changed paths match `frontend/**` or `backend/**`, so I ran the gates
relevant to the changed files):
- `npm run selftest:docker-install-sbt`: 36/36 ok, PASS.
- `npm run check:precommit-ci-parity`: OK. `npm run check:ci-complete-needs`: OK. The new CI step sits in the
  `frontend` job, which `ci-complete` needs.
- `format:check`, `check:openspec`, `check:test-temp-dir-hygiene`, `check:no-credential-leak`,
  `check:repo-integrity`: all rc=0. `openspec validate pin-docker-sbt-launcher --type change`: valid.
- shellcheck is not installed on this host, so it was not run.

Pin, verified independently: I downloaded `sbt-2.0.9.tgz` from the GitHub release. Its `sha256sum` is
351087fb5ad0d8b271f21b4c6f8e4912c8f6dbf81e1d06fe215bb165f14668b3, which matches both the release's published
`.sha256` and `SBT_SHA256` in the script.

Mutations I wrote myself (copies in .concertino/scratch/HEL-2138/eval; none of them is the executor's):
- A: the `continue` after a checksum mismatch is deleted, so the install proceeds on a bad body. RED, 5 failed:
  URL-naming and nothing-installed checks.
- B: `--fail` is dropped from curl. RED, 1 failed.
- C: the post-extract `sbt-launch.jar` presence guard is deleted. Still PASS: this guard is not exercised (see
  Suggestions). The Dockerfile D2a assertion covers the same property at build time, and the self-test asserts
  that the assertion exists, so this is not blocking.

Fresh real build (1 build, `nice -n 19 docker build --no-cache --build-arg BASE_REGISTRY=mirror.gcr.io/library`,
136 s, rc=0):
- Step 4: `sbt 2.0.9 installed to /opt/sbt (sha256 351087fb...)`.
- Step 10: `sbt --server -batch update` succeeded and the D2a check passed.
- Step 12: assembly succeeded.
- No line containing "thin client" or "in the background" anywhere in the log.

Run: `--network host`, lane DB `helio_hel2138`, placeholder GOOGLE_* values, PORT=10477.
- Without `--add-host`, the JVM exits with `UnknownHostException: archlinux`. The cause is local host-network name
  resolution inside the alpine runtime, and that stage is unchanged by this PR, so it is environmental and not a
  regression.
- With `--add-host archlinux:127.0.0.1`, `/health` returned `{"status":"ok"}` after about 6 s. The process runs as
  uid=100(helio), with `Config.User=helio` and `/app` and its jar owned by helio:helio.
- Main.scala:132 `requireEnv("GOOGLE_CLIENT_ID")` makes the GOOGLE_* variables a boot requirement in every
  deployment, so placeholders are the right substitute locally.
- Judgment on AC4: shown. Boot, Flyway migration against a real DB, and `/health` all work on an unchanged runtime
  stage, and the jar has the same byte size as in the executor's build.
- Cleanup: both containers and the image (395efe9229dd) and its builder-stage image (d4c1a6d77764, confirmed
  against the build log) were removed by exact id. Nothing was pushed.

`.dockerignore`: `**/.env`, `**/.env.*`, `**/*.env` with `.env.example` re-included, plus `.concertino/` and
`scripts/concertino/`. This covers `backend/.env`, `infra/.env.deploy` and `scripts/concertino/.concertino.env`,
and the executor's context listing in docker-build.txt shows only the two `.env.example` templates being sent. The
Dockerfile COPYs only `backend/` and the install script, and the build succeeded, so nothing the image needs is
excluded.

Code quality: clear, small script; there are no magic values that lack a comment, and test-only overrides are
documented in the header. Error handling names the cause at the boundary. There is no dead code.

### Phase 3: UI Review — N/A
No trigger paths changed (Dockerfile, scripts, CI, .dockerignore, openspec/changes only).

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- `scripts/docker-install-sbt.selftest.sh`: add a fixture tarball with no `sbt/bin/sbt-launch.jar`, verified with a
  matching checksum, and assert that a non-zero exit names "holds no sbt/bin/sbt-launch.jar". This would make the
  guard at `scripts/docker-install-sbt.sh:70-73` failable by mutation (mutation C above survives today).
- The self-test always overrides `SBT_INSTALL_SHA256`, so it checks only the format of the committed pin, not
  whether the pin is correct. The real `docker-image` CI job is what proves the pin. The script header comment
  could say so explicitly.
- The backoff `sleep` is not asserted. That is acceptable; mention it only if the bounds are ever tightened.
