## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `f7f88dda3df82c960b0d989fdb8e97ede8045e77`. The live review base from `resolve-review-base.sh` is
`6779ed8015d6d8b035f75ccfc173416c0de40fb0` (origin/main at review time; the branch has merged it).

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY`.
- **Diff.** `git diff 6779ed801...HEAD`: 43 files. The code changes are `Dockerfile`, `.github/workflows/ci.yml` (docker-image job
  and two selftest steps), `package.json` (two selftest scripts), `scripts/docker-sbt-update.sh` and its selftest, the two
  repository lists, `scripts/docker-prepull-base-images.sh` and its selftest, `scripts/docker-sbt-fake-repo.mjs`,
  `scripts/docker-install-sbt.selftest.sh` (its checks retargeted), and the docs (`backend-image.md`, `README.md`,
  `deployment.md`).
  Since the implementation commit 15a81a713, `git diff --stat 15a81a713 HEAD -- . ':!openspec'` shows that only `ci.yml`
  changed (plus the main merge, which touched frontend files only). So `evidence/docker-build.txt` built the Dockerfile and
  scripts that ship now. I judged a second real docker build unnecessary.
- **HEL-2138's guarantee is intact.** `scripts/docker-install-sbt.sh` is not in the diff (the pin `SBT_SHA256=3510…68b3` and
  the verification logic are unchanged). The launcher-jar assertion moved into `docker-sbt-update.sh:75-78`: it still fails
  the build if `/root/.cache/sbt/boot/sbt-launch` exists. Both the selftest and the `launcher-assertion-removed` mutant
  cover it. Neither repositories file touches the `checksums` setting.
  The new Google mirror is checked with same-origin SHA-1, exactly as Central is today. Probe D0.4 records honestly that a
  missing checksum is accepted, for Central as well as the mirror. `mirror-checksums.txt` recomputes the mirror's sidecar
  checksums for all 1075 artifacts it serves (0 missing, 0 mismatched). No checksum is relaxed, and no runner or launcher
  is downloaded unpinned.
- **Even attempts use the mirror-only list: sound and proven.** Probe D0.6 cases A-E show the jar-level problem:
  - a jar 429 does not fall through to the next repository (`red-429-jar.txt`: fake B received zero requests);
  - a mirror-first list with the old cache kept still fails;
  - a mirror-only list succeeds.
  `green-429-jar.txt` shows `sbt update attempt 1/3 failed (exit 1)` followed by a winning list of
  `docker-sbt-repositories-mirror-only.txt`. The selftest asserts the order Central-first, mirror-only, Central-first, and
  the `list-switch-removed` mutant covers it.
- **`red-429.txt` is a genuine red.** Its step is main's literal RUN text, plus SBT_OPTS pointing at a simulated copy of
  the launcher's default list. D0.1 recorded that default list as five remote entries under `--network none`. Both
  Central-fronting entries go to fakes that answer 429; the other three stay real.
  The run ends with `could not retrieve sbt 2.0.9`, exit 1, the same failure as the CI runs.
  The three green runs (metadata 429 through the mirror, jar 429 through the mirror-only retry, retry only with no mirror)
  each show the mechanism they claim, including the script's own `attempt 1/3 failed` line. `bounded-failure.txt` shows all
  three attempts failing in 35 s and the last attempt's error in the log.
- **The excerpts are honest.** Each elision is marked and counted (`80 further lines elided`, `12 build.sbt compiler
  warning blocks`). The awk collapse in `run-sim.sh` only touches the `build.sbt` warning blocks.
- **The D4 arithmetic holds** (`ci.yml:985-995`):
  - pre-pull: 2 × (3 × 50 + 15) = 330 s;
  - sbt install: 3 × 60 + 6 = 186 s;
  - dependency resolution: 3 × 125 + 30 = 405 s;
  - build total: 186 + 405 + 180 + 30 = 801 s;
  - job total: 330 + 801 + 40 = 1171 s, plus 60 s of headroom is 1231 s, which fits in 21 min (1260 s);
  - the step clamps: 360 + 840 + 40 = 1240 s, also under 1260 s.

  It is unverified whether BuildKit contacts the registry for the base images. If it does, the 14-minute step timeout
  still bounds the build, and so the job ends inside 1260 s either way. What is not proven is that the pre-pull protects
  against a registry 429 under BuildKit. design.md D4a and the prepull script's header both disclose this.
- **Gates I re-ran, all exit 0:**
  - `npm run -s selftest:docker-sbt-update`: PASS;
  - `selftest:docker-prepull-base-images`: PASS;
  - `selftest:docker-install-sbt`: PASS;
  - `npm run -s check:precommit-ci-parity`: OK;
  - `npx prettier --check` over every changed prettier-parsable file (ci.yml, docs, package.json, the fake repo, the change
    .md files, spec.md): "All matched files use Prettier code style!". Prettier has no parser for the Dockerfile.
- **The dev note.** I checked `docs/backend-image.md` against `backend/src/main/scala/com/helio/app/Main.scala`. It
  contains no real secrets (placeholders only). It is not correct (CR 1).

### Verdict: REFUTE

### Change Requests

1. **The dev note's boot command does not boot the image** (AC 4, "the dev docs say how to boot the image locally").
   `Main.scala:132-134` calls `requireEnv` for three variables: `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` **and
   `GOOGLE_REDIRECT_URI`**. When a variable is missing, `requireEnv` (`Main.scala:125-130`) logs `Missing required
   environment variable: …`, terminates the actor system and throws.
   `docs/backend-image.md`'s `docker run` passes only the first two. Its note "`GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET`
   are required at boot … any non-empty placeholder boots the server" is therefore false. Against a reachable database,
   the documented command exits with `Missing required environment variable: GOOGLE_REDIRECT_URI`.
   The repo's existing recipe already passes all three: `docs/verify-backend-logging.sh:72-74` uses
   `-e GOOGLE_REDIRECT_URI=http://localhost:8080/api/auth/google/callback`.
   Required change: add `-e GOOGLE_REDIRECT_URI=http://localhost:8080/api/auth/google/callback` to the command and name all
   three variables in the note.
   Also correct the order claim "with no reachable database the JVM gets past the environment checks, then exits with a
   Flyway connection error". Flyway runs in `Database.initApp` (`Main.scala:~90`), before the env checks at line 132. The
   outcome with no database is a Flyway error, but the environment checks are never reached.
   Ideally, prove the corrected command by booting the image built in `evidence/docker-build.txt`, or state that it was
   not booted.
2. **The even-attempt (mirror-only) wall bound is below the design's own floor on the path that rescues a jar 429.**
   D2 requires each attempt's bound to be at least 2x the measured healthy duration. The 120 s bound was sized only
   against the Central-first path (45.7 s, 2.6x). Every mirror-only cold resolution on record is much slower:
   - 72 s (probe D0.6 case D);
   - 61 s (`green-429-jar.txt` attempt 2);
   - about 85-90 s (`mirror-checksums.txt`: wall 93.6 s for a cold mirror-only update plus a sha1sum loop).

   That is 1.3x to 2x, not at least 2x. If attempt 2 runs past 120 s, attempt 3 is Central-first again. Under a continuing
   Central rate limit, cached Central metadata pins it back to the rate-limited repository (D0.6 case B), so the build
   fails. That is exactly the case this change exists to cover.
   probe.txt D0.9 also calls 72 s "one slow mirror minute", but none of the three mirror-only measurements was fast.
   Required change, either:
   - (a) raise the per-attempt bound to at least 2x the measured mirror-only duration (about 180 s), and recompute D4 and
     the `ci.yml` comment, job timeout and step timeouts; or
   - (b) keep 120 s, and replace the "slow minute" characterisation in design.md D4 numbers and probe.txt D0.9 with the
     measured mirror-only durations, stating the margin and the accepted risk explicitly.

   I recommend (a). The design itself prefers a timeout raise to squeezing bounds (D4: "A raise is preferred to squeezing
   bounds so tight that a healthy-but-slow fetch fails").

### Non-blocking notes

- `docs/backend-image.md` says that on a bridge network you should "keep `--add-host`". In bridge mode `$HOSTNAME` is the
  host's name, not the container's, and Docker already maps the container's own name. Also,
  `DATABASE_URL=jdbc:postgresql://localhost:5432/...` will not reach the host's Postgres from a bridge network. Consider
  saying that.
- `run-sim.sh` applies `nice -n 19` to the `docker start -a` client, not to the container's workload. This is harmless,
  but it is not the throttle it appears to be.
- In green-429-jar, attempt 2 refetches every artifact from the mirror because coursier keys its cache by URL. That is
  why the mirror-only attempt costs a full cold resolution: the same root cause as CR 2.
