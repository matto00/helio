## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `c9f5280956bf676e0d0ad7755300dbc9a94eefdf`. The diff base was resolved live: `6779ed8015d6d8b035f75ccfc173416c0de40fb0`.

### Phase 1: Spec Review — FAIL

Each acceptance criterion is addressed.

- **429 and transient errors are survived.** The mirror fall-through and the retry are proven by three green simulations
  against red runs.
- **Every download has a time bound.** The arithmetic is present, but see CR-1.
- **The backoff is tested.**
- **There is a dev note** (`docs/backend-image.md`).
- **The D2 revision is recorded honestly.** design.md D2 is marked "REVISED after D0.6". probe.txt D0.6 cases A-E show
  the mechanism:
  - C: a mirror-first list still fetches from the fake while the cache is kept.
  - D: a mirror-only list succeeds on the same stale cache.

  The revision went into the same pre-implementation commit (298417ed9) that holds the red evidence, so it was made
  before any code was written. It keeps the checksum guarantee:
  - No `checksums` setting is touched.
  - D0.4 records today's policy, including that a missing checksum is accepted (that was already true).
  - mirror-checksums.txt independently re-hashes all 1075 artifacts fetched from the mirror: 1075 match, 0 missing,
    0 mismatches.

  green-429-jar.txt proves the revision: attempt 1 fails and the winning list is `docker-sbt-repositories-mirror-only.txt`.
- **The red run was committed first.** red-429.txt and red-429-jar.txt are in 298417ed9 and have not changed since.
  Implementation code first appears in 15a81a713. red-429.txt is the complete raw output, with a disclosed header.
  red-429-jar.txt and green-429-jar.txt are labelled EXCERPT, and their elisions are counted and marked. The lines that
  prove the result are kept: the failing attempt line, the winning list and the fake's per-outcome request counts.
- **The spec scenarios hold:**
  - Pom 429: green-429-mirror.
  - Transient: green-429-retry.
  - Keeps failing: bounded-failure, 3 attempts, the last error kept.
  - A download stalls: probe D0.3. Without the `sun.net` properties the run is unbounded (exit 124 at 90 s). With them,
    `SocketTimeoutException` fires in both the launcher and the build phases. The script passes 15 s connect and 30 s
    read, and the mutants prove it.
  - Jar 429 after metadata: green-429-jar.
  - Base images: the pre-pull plus its self-test.
  - Assembly makes no network fetch: probe D0.5 under `--network none`, plus the final docker-build.txt. The supporting
    claim in docker-build.txt is unbacked; see CR-2.
- **Issue: the planning artifacts do not all reflect the final behaviour** (CR-3):
  - proposal.md line "A retry after a failed attempt lists the mirror first, so a jar Central rate-limits ... is fetched
    from the mirror" still describes the refuted mirror-first design.
  - tasks.md 2.1 still reads "Central-first and mirror-first orders over one entry set".
- **No scope creep.** The changes to the docker-install-sbt selftest only follow the assertions into the new script.
- **CONSTRAINTS is empty**, so there is nothing further to check against.

### Phase 2: Code Review — FAIL

I re-ran these myself, fresh:

- `npm run selftest:docker-sbt-update` passed (all checks ok).
- `npm run selftest:docker-prepull-base-images` passed.
- `npm run selftest:docker-install-sbt` passed.
- `npm run check:precommit-ci-parity` was OK.
- `check:openspec`, `check:spec-structure` and `check:repo-integrity` were clean.
- Prettier on the changed md, yml, json and mjs files was clean. ESLint on `scripts/docker-sbt-fake-repo.mjs` was clean.
- I re-ran the mutant harness (`evidence/harness/run-mutants.sh` into scratch): all 13 mutants went red and the control
  stayed green, which matches mutations.txt. Each mutant is a real sed edit with a VACUOUS guard.

No frontend or backend code changed, so the npm frontend and sbt gates were not triggered. I did not run a docker build:
the committed docker-build.txt and the PR's real CI job cover it. No lane leftovers: every recorded fake and hang-child
PID is gone, no hel2142 image is left, and no lane container is running.

The code is clean, small and DRY. It follows `docker-install-sbt.sh`'s override style. `set -uo pipefail` is used with
explicit rc handling. SBT_OPTS does not accumulate across attempts, and that is tested. The state file ties assembly to the
winning list. `.dockerignore` excludes only `scripts/concertino/`, so the new COPYs resolve.

- **Issue (CR-1): the D4 worst case omits the `--kill-after=5` grace.**
  - `scripts/docker-sbt-update.sh:72` and `scripts/docker-prepull-base-images.sh:58` both run
    `timeout --kill-after=5 <bound>`. A bounded attempt can therefore last bound + 5 s.
  - The stated arithmetic counts 45 s per pull and 120 s per update attempt. The true worst case is 6 pulls x 50 s
    + 15 s x 2 = 330 s, and 3 x 125 s + 30 s = 405 s.
  - That gives 330 + (186 + 405 + 180 + 30) + 40 = 1171 s, leaving 29 s of headroom under 1200 s. design.md D4 requires
    at least 60 s.
  - The two step clamps still hold (330 < 360 and 801 < 840). However, they sum to exactly the 20-minute job timeout,
    leaving 0 s for checkout and set-up if both run to their clamps.
  - The arithmetic as written adds up (300 + 786 + 40 = 1126; + 60 = 1186 ≤ 1200, 74 s headroom). It is the inputs that
    are incomplete.

### Phase 3: UI Review — N/A

No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change. No servers were started, as briefed.

### Overall: FAIL

### Change Requests

1. **Correct the D4 worst case to include the kill-after grace.**
   - Restate the worst case in `design.md` (the "D4 numbers" paragraph) and in the `.github/workflows/ci.yml` comment
     at the docker-image `timeout-minutes`. Per pull, use 45 s + 5 s kill-after; per update attempt, use 120 s + 5 s.
     That makes the pre-pull 330 s, the build step 801 s and the total 1171 s.
   - Raise `timeout-minutes` to the smallest value that leaves at least 60 s of headroom: 21 min (1260 s, 89 s
     headroom).
   - Optionally, state why the step clamps (6 + 14 min) leave room for checkout and set-up within the job timeout.
   - The alternative is to tighten a bound so that 20 min still holds, with the arithmetic shown.
   - Keep the selftests green. The "default per-attempt wall bound is 120 s" check is unaffected.
2. **Remove or back the jar-hash claim in `evidence/docker-build.txt`.** The last line claims the jar hash
   `e0b20e07...` "is the same hash the probe's `--network none` assembly produced (probe.txt D0.5)". probe.txt D0.5
   contains no jar hash, and neither does any other committed evidence or the lane scratch. Do one of the following:
   - Remove the sentence.
   - Re-run the probe's `--network none` assembly and add its raw `Jar hash:` line to probe.txt D0.5. This is a heavy
     run: one container, `nice -n 19`, removed by exact id.

   The no-network proof itself (D0.5 `--network none` success) stands without this claim.
3. **Bring the planning artifacts in line with the D0.6 revision:**
   - In `proposal.md` (What Changes, the bullet "A retry after a failed attempt lists the mirror first ..."), say that
     even attempts use a mirror-only list and odd attempts are Central-first.
   - In `tasks.md` 2.1, replace "Central-first and mirror-first orders over one entry set" with "a Central-first list and
     a mirror-only list".
   - Optionally, add a one-line pointer in design.md D1 ("covered by D2's order switch below") to the revised D2 list
     switch.

### Non-blocking Suggestions

- **ci.yml growth.** `.github/workflows/ci.yml` grows from 1026 to 1046 lines. A literal reading of the ~400-line
  grow-rule could cover workflow YAML. Recent merged precedent (HEL-2130 +7 lines, HEL-2138 +3 lines) treats ci.yml as
  outside the source-file budget, so I have not failed on it. The orchestrator should confirm.
- **Pre-pull mutation evidence.** `scripts/docker-prepull-base-images.sh` has a self-test but no mutation evidence (the
  design asked for it only for D5). A short mutant run would show that the self-test's backoff and bound checks can go
  red.
- **Header wording.** The green-429-mirror.txt header says "Raw stdout/stderr ... verbatim". The only edit is
  run-sim.sh's warning-block collapse, and that edit is disclosed, so this is fine.
