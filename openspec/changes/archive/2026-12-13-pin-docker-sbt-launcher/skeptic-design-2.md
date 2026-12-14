## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD bd4fff4198f59098fc67044ff08a6b73b879df09. The planning artifacts are untracked in the worktree.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/docker-sbt-launcher-download/hel-2138`.
- **Premise matches the CI log.** I ran `gh api ... jobs/151383789165/logs` myself:
  - line 449: `Unpacking sbt (2.1.2)` (the apt runner);
  - line 504: `entering thin client - BEEP WHIRR` at 0.520 s;
  - line 508: `sbt server did not start within 300 seconds` at 300.5 s;
  - line 509: `cat: /root/.cache/sbt/boot/sbt-launch/2.1.2/sbt-launch-2.1.2.jar.sha1: No such file or directory`;
  - lines 510-511: the shasum message.

  design.md's Context is accurate.
- **Live tree matches design.md.**
  - The Dockerfile builder installs apt sbt plus `apt-key`, then runs `sbt update` and `sbt assembly`.
  - `.dockerignore` excludes only `backend/.env`.
  - `build.properties` is `sbt.version=2.0.9`.
  - In ci.yml, the `docker-image` job (line 966) has `timeout-minutes: 8` with a 195 s measured build, and it is in `ci-complete.needs` (line 987).
  - `.dockerignore` does not exclude `scripts/`, so a `COPY scripts/docker-install-sbt.sh` into the builder will work.
- **Pinned runner supports D2a, D3 and task 4.3.** I fetched the v2.0.9 `sbt` runner script (998 lines) into scratch and then deleted it.
  - `acquire_sbt_jar` (lines 154-189) is the only writer of `~/.cache/sbt/boot/sbt-launch/...` (line 164). It runs only when `[[ -f "$sbt_jar" ]]` fails (line 574), and `jar_file` is `${sbt_home}/bin/sbt-launch.jar` (line 128). So the D2a assertion, "`/root/.cache/sbt/boot/sbt-launch` absent", is a real, falsifiable signal: the old apt path writes exactly that directory, as CI line 509 shows.
  - `SBT_LAUNCH_REPO` is read only for the launcher URL (line 132). Task 4.3's refusing-URL proof is therefore valid and does not affect sbt core resolution.
  - `--server` ("run sbt server in the foreground, instead of using sbtn", lines 647 and 759) and `-batch` (lines 703 and 765) both exist. With `--server`, `use_sbtn=0`, so the sbtn download (line 194) is not reached either.
- **Round-1 change requests, each checked against the current text:**
  1. Falsifiable "no launcher download" signal: addressed. D2a adds the directory-absence assertion, which must be shown red on the old builder. Task 4.3 adds the `SBT_LAUNCH_REPO=http://127.0.0.1:9` proof. Task 4.1 now says "A quiet build log is not evidence."
  2. Meaningful red: addressed. Task 1.3 names `evidence/red-repro.txt` (the reproduction against the current runner) as the committed red, before any implementation file exists. Task 2.1 says a "command not found" red does not count. Task 3.3 keeps the mutations.
  3. Single source of truth for the pin: addressed. D1 puts the version and SHA-256 as constants in the script, the Dockerfile passes no ARG, and the self-test reads the pin from that script and checks it against build.properties. "Executor decides" is gone from Risks.
- **Round-1 non-blocking notes:** all folded in.
  - D2 gives concrete bounds: connect 15 s, max-time 60 s, 3 attempts, backoff 2 s then 4 s, worst case 186 s. Even on top of the 195 s build, that fits inside the 480 s job timeout.
  - The coursier residual is recorded in Risks.
  - Probe hygiene (no bind mount of `backend/`) is in Risks and task 1.3.
  - The script header must name the version-bump coupling.
- **AC coverage:**
  - AC1 (probe first): tasks 1.1-1.3.
  - AC2 (reliable, retrying, named failure): D1/D2, tasks 3.2 and 4.3.
  - AC3 (nothing unverified): D1/D2 and the spec ("No sbt runner, launcher or checksum SHALL be fetched ... without verification").
  - AC4 (builds and runs as before): tasks 4.1 and 4.2, and runtime-stage changes are listed as non-goals.
  - D5 (`.dockerignore`) goes beyond the ACs but is justified by binding constraint C1.
- **Hygiene.** `openspec validate pin-docker-sbt-launcher --type change` printed "Change 'pin-docker-sbt-launcher' is valid". A grep for TODO, TBD, "later" and "executor decides" across proposal, design, tasks and spec found only the word "later" in the spec scenario "a later attempt succeeds", which is not a placeholder.
- **Contracts.** No API or JSON schema is affected. The spec delta (ADDED, in `ci-production-image-build`) is the right shape, because the existing spec has no sbt-install requirement to modify.

### Verdict: CONFIRM

### Non-blocking notes

- D5's `!**/.env.example` does not re-include `infra/.env.deploy.example`, because `**/.env.*` also matches it. That is harmless (the image needs no template) and consistent with the spec's "exclude ... except templates" wording. Add `!**/.env.*.example` only if a template is ever needed in the context.
- Task 4.2's closing clause ("drop nothing but the lane DB is left for Delivery") is garbled. The intent is clear: remove the container and image, and leave the lane DB in place.
- D2a checks only `/root/.cache/sbt/boot/sbt-launch`. The builder runs as root (no USER in the builder stage), so that path is correct. If a USER is ever added to the builder, the asserted path must follow `$HOME`.
