## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `0d52f33772081214f36e2326f0efa610794526c5`. The live review base from `resolve-review-base.sh` is
`6779ed8015d6d8b035f75ccfc173416c0de40fb0` (exit 0). The branch has 5 commits on top of it. The diff touches 44 files:
2184 lines added and 12 removed.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=... branch=task/docker-sbt-boot-fetch-429/HEL-2142`.
- **skeptic-final-1 CR 1 (the dev note) is fixed.**
  - `docs/backend-image.md:38-46` now passes `GOOGLE_REDIRECT_URI=http://localhost:8080/api/auth/google/callback`.
  - The note names all three variables that `requireEnv` reads, which matches `Main.scala:132-134`.
  - The ordering claim is corrected: Flyway runs first, so the environment checks are never reached when there is no
    database.
  - The bridge-network advice (my round-1 non-blocking note) is also corrected.
  - `evidence/boot-proof.txt` records a real build (`73f1c4df4706`) and a boot with the documented variables. The only
    difference from the note is a lane-private DB, with the user in the JDBC URL, and the note itself discloses that
    difference.
  - In that boot, `/health` returned 200 `{"status":"ok"}` and the log shows `Helio backend listening on ...:8080`. The
    container, image and DB were each removed by exact id or name.
  - I did not re-boot the image. The evidence is specific and internally consistent, and no app code changed.
- **skeptic-final-1 CR 2 (the per-attempt bound) is fixed with option (a).**
  - `scripts/docker-sbt-update.sh:33` now defaults to `SBT_UPDATE_ATTEMPT_BOUND:-180`. The selftest asserts 180 s, and the
    `default-attempt-bound-changed` mutant (180 changed to 900) goes red.
  - 180 s is 2x the slowest measured mirror-only cold resolution. That resolution took about 90 s; the 93.6 s figure
    includes a sha1sum pass.
  - design.md D4 numbers and probe.txt D0.6 and D0.9 now list the measured mirror-only durations (28.9, 61, 72 and
    93.6 s). The "slow minute" wording is gone.
- **The D4 arithmetic is correct, including the kill-after graces (recomputed by hand from the scripts).**
  - Pre-pull, from `docker-prepull-base-images.sh`: bound 45 s, kill-after 5 s, 3 attempts, backoff 5 s then 10 s. Per
    image that is 3 × 50 + 15 = 165 s, so 330 s for 2 images. The step timeout is 6 min (360 s).
  - sbt install, from `docker-install-sbt.sh:49`: curl `--max-time` includes the connect time, giving 3 × 60 + 2 + 4 =
    186 s.
  - Dependency resolution: 3 × (180 + 5) + 10 + 20 = 585 s.
  - Build: 186 + 585 + 180 (assembly allowance) + 30 = 981 s. The step timeout is 17 min (1020 s).
  - Job: 330 + 981 + 40 = 1351 s. With 60 s of headroom that is 1411 s, which fits in 1440 s (`timeout-minutes: 24`)
    with 89 s to spare.
  - The step clamps also fit: 360 + 1020 + 40 = 1420 s, under 1440 s.
  - The `ci.yml:985-995` comment matches every number above.
- **HEL-2138's guarantee is intact.**
  - `git diff 6779ed801...HEAD --stat -- scripts/docker-install-sbt.sh` is empty, so the pin and the SHA-256 logic are
    untouched.
  - The launcher-jar assertion now lives in `docker-sbt-update.sh:75-78`. It is covered by the selftest and by the
    `launcher-assertion-removed` mutant.
  - Neither repositories file sets `checksums`. A grep of the added lines for `checksums`, `insecure` and `-k`/`--insecure`
    found nothing in code; every hit was in prose stating that nothing is relaxed.
  - The mirror uses HTTPS with same-origin SHA-1, the same as Central. `mirror-checksums.txt` re-hashed all 1075 artifacts.
- **The 429 simulations are honest.** I re-read the round-1 analysis against the current evidence files. In this round
  only `green-429-jar.txt` changed: one line, the bound label. The red run (main's literal RUN text) ends with
  `could not retrieve sbt 2.0.9`, exit 1. Each green run shows the mechanism it claims.
- **Gates I re-ran myself, all exit 0:**
  - `npm run -s selftest:docker-sbt-update`: PASS.
  - `npm run -s selftest:docker-prepull-base-images`: PASS.
  - `npm run -s selftest:docker-install-sbt`: PASS.
  - `npm run -s check:precommit-ci-parity`: OK.
  - `npx prettier --check` on every changed md/yml/json/mjs file: "All matched files use Prettier code style!".
- **I re-ran both mutation harnesses myself**, with output in the main checkout's `.concertino/scratch/HEL-2142/`:
  - `run-mutants.sh`: the control stayed green and all 13 mutants went red, including the backoff-removed,
    backoff-not-doubling, attempt-bound-removed, kill-not-group-wide and list-switch-removed mutants.
  - `run-mutants-prepull.sh`: the control stayed green and all 7 mutants went red.
  - The backoff path (AC 3) is therefore tested, and those tests fail when the code is mutated.
- **The selftests are wired into CI.** `ci.yml:198-202` adds `selftest:docker-sbt-update` and
  `selftest:docker-prepull-base-images` next to `selftest:docker-install-sbt`.
- **File lengths.** No file this PR creates is over 180 lines (the update selftest is the longest). `ci.yml` was 1026
  lines at base (`git show 6779ed801:.github/workflows/ci.yml | wc -l`) and is 1049 now. That is the existing backlog the
  orchestrator ruled on. No other touched file passes about 400 lines (`deployment.md` is 364).
- **No docker build by me.** Since the round-1 review, the only code changes are one default value (120 to 180) and the
  matching ci.yml timeouts. `boot-proof.txt` built this branch's Dockerfile. The real CI docker-image job runs on the PR.

### Acceptance criteria trace

1. **A 429 or transient error no longer fails the job.** `docker-sbt-update.sh` gives 3 bounded attempts with a list
   switch, and the Central-first list falls through to the mirror on a metadata 429. Evidence: `red-429.txt` compared with
   `green-429-mirror.txt`, `green-429-jar.txt` and `green-429-retry.txt`.
2. **Every download has a time bound, and the worst case fits with stated headroom.** Pre-pull, install and resolution
   each have a bound, and the build step has a step clamp. Assembly makes no network request (D0.5). The worst case
   leaves 89 s of headroom; the arithmetic is above.
3. **The backoff is tested.** Selftest checks: "backoff doubles: 10 20 40 80 over 5 attempts" and "default backoff base is
   10 s". The two backoff mutants go red.
4. **The dev docs say how to boot the image locally.** `docs/backend-image.md` is linked from `docs/README.md` and
   `docs/deployment.md`, and a real boot proved its command.

### Verdict: CONFIRM

### Non-blocking notes

- `evidence/docker-build.txt` predates the 180 s change. It is still valid, because only a default value changed, and
  `boot-proof.txt` is a newer build of this branch.
- The mirror-only cold-resolution durations were measured on this machine, not on a CI runner. The 2x margin is against
  local numbers; CI's healthy Central-first runs (37.9-45.7 s) were similar to local ones.
- One prose line in `docs/backend-image.md` (the `DATABASE_URL ... PORT` bullet) is much longer than its neighbours.
  Prettier accepts it (prose-wrap preserve); cosmetic only.
