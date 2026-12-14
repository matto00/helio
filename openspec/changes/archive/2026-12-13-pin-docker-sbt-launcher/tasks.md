## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file (incl. scripts/concertino/.concertino.env); no env-dumping commands (env, printenv, set, export -p, /proc/*/environ). A docker build context must never include an env file: fix .dockerignore (task 3) before the first full-context build, or build from a `git worktree add --detach` checkout with no env files.
- [C2] Quoted heredocs only (<<'EOF'). Separate Write/Edit calls for every file edit, tasks.md checkboxes included; no python/perl/sed in-place edits.
- [C3] No pkill/pgrep/killall; exact PIDs only. Stop anything you start (fixture servers, loops, containers) by exact PID/id before handing back. Remove every docker image/container you build by exact id. Never push images.
- [C4] nice -n 19 on docker builds and heavy commands; real `docker build` of the backend image at most a few times, counted in evidence.
- [C5] Bash timeout 600000; never a background run past the tool timeout; no open-ended wait loops.
- [C12] Red first: record AND COMMIT the red run (as .txt, under openspec/changes/pin-docker-sbt-launcher/evidence/) before implementation code; mutations prove each guard failable.
- [C13] Scratch and tool output only in /home/matt/Development/helio/.concertino/scratch/HEL-2138/ (never /tmp, never inside the worktree). TMPDIR for git-hook runs: /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-2138.
- [C14] Fix-in-PR: any file this PR creates or grows past ~400 lines is split in this PR; lint/scan findings fixed here.
- [C15] No prod, release, tags, secrets, repo settings, deploys, concertino sync. No claude.ai session link in commits.

## 1. Probe the root cause (before any change)

- [x] 1.1 In a throwaway `eclipse-temurin:21-jdk-jammy` container (nice -n 19, removed by exact id), install sbt exactly as the current Dockerfile does and read the installed runner script (`/usr/share/sbt/bin/sbt` or equivalent): record the function that downloads `sbt-launch-<v>.jar` and its `.sha1`, its curl/wget flags (timeouts?), how it verifies, and how the thin client's 300 s server wait interacts with it. Save excerpts to evidence/probe.txt.
- [x] 1.2 Fetch `https://repo1.maven.org/maven2/org/scala-sbt/sbt-launch/2.1.2/sbt-launch-2.1.2.jar` and `.sha1` the way the script does; record status, size, and whether the published sha1 matches. Record in evidence/probe.txt.
- [x] 1.3 Reproduce the failure mode deterministically (e.g. `--network none`, or a stub curl that hangs/returns empty/HTML) with the current runner running `sbt update` on the repo's backend/project files; capture the exact message and timing (does it match CI's `No such file or directory` + `shasum mismatch`?). Record verbatim; state the confirmed root cause (or a refuted hypothesis) in evidence/probe.txt and update design.md Context if it differs. Copy only `backend/project/build.properties`, `plugins.sbt`, `project/*.scala` and `backend/build.sbt` into scratch for this; never bind-mount `backend/`. **This reproduction against the CURRENT runner is the committed red:** save it as evidence/red-repro.txt and commit it (with probe.txt) before any implementation file exists.

## 2. Self-test first

- [x] 2.1 Write the install-script self-test (design D4) covering good/empty/HTML/truncated/mismatch/transient/persistent-failure cases and a check that the script's pinned version equals `sbt.version` in build.properties (pin read from the script itself, design D1). A red that fails only because the script does not exist ("command not found") does NOT count as red evidence; the meaningful reds are task 1.3's red-repro.txt and task 3.3's mutations.

## 3. Implementation

- [x] 3.1 Harden `.dockerignore` (design D5); verify with a context listing (e.g. a throwaway `docker build` of a tiny Dockerfile that `find`s the context, or `docker build --no-cache` output) that no `.env*` file is sent.
- [x] 3.2 Write the install script (design D1/D2): pinned version + pinned SHA-256, bounded connect/max timeouts, bounded retries with backoff, named failure (URL + transport error, or expected/actual SHA-256 and byte count). Verify the self-test goes green.
- [x] 3.3 Prove the self-test is failable: run it against mutated copies of the script (checksum comparison removed; retry removed; timeout removed if testable) kept in scratch; each must go red. Save output as evidence/mutations.txt.
- [x] 3.4 Change the Dockerfile builder stage to use the script and run sbt in the foreground (design D3; verify the flag against the pinned runner). Runtime stage untouched.
- [x] 3.5 Wire the self-test as an npm script and a CI step next to the other selftests; satisfy `check:precommit-ci-parity` and `check:ci-complete-needs` as they require. Verify those checks pass.

## 4. Verification

- [x] 4.1 Real `nice -n 19 docker build --build-arg BASE_REGISTRY=mirror.gcr.io/library -t helio-backend:hel2138 .` from the worktree; save the log to scratch and an excerpt to evidence/docker-build.txt showing the Dockerfile's D2a assertion (`/root/.cache/sbt/boot/sbt-launch` absent after `sbt update`) passing and the final stage succeeding. Also show that same assertion fails against the current apt-based builder (e.g. `docker build --target builder` of a scratch copy of main's Dockerfile with the assertion line added, or run the check in the 1.3 probe container after a successful old-path `sbt update`), so the signal is proven falsifiable. A quiet build log is not evidence. Count builds.
- [x] 4.2 Run the built image against the lane-private DB (createdb helio_hel2138; DATABASE_URL in the same command) and show `/health` returns OK, plus `docker history`/ownership as in the ci-production-image-build spec; stop and remove the container and image by exact id; leave the lane DB in place (the orchestrator drops it at Delivery).
- [x] 4.3 Reproduce task 1.3's failure condition against the NEW build path (e.g. network blocked for the sbt fetch only, or stub URL) and show the named, bounded failure (URL + transport error or expected/actual SHA-256, within D2's bounds) where the old path stalled 300 s and printed `shasum mismatch`; additionally run `sbt update` on the new install with `SBT_LAUNCH_REPO` pointed at a refusing URL (`http://127.0.0.1:9`) and show it still succeeds (launcher never fetched); if the pinned runner also uses that variable for sbt core resolution, substitute an equivalent proof and say why. This is the green counterpart of red-repro.txt. Save as evidence/after.txt.
- [x] 4.4 Run the repo's pre-commit gates via a normal commit; `openspec validate pin-docker-sbt-launcher --type change` passes.
