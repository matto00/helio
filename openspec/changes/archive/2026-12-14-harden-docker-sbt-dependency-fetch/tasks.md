## 1. Probe and red reproduction (before any implementation code)

- [x] 1.1 Run the D0 probe, items 1-10 (repository selection for launcher and build, coursier fall-through on metadata 429 and refusal, jar-level fall-through and the order-switch fix, download timeout mechanism, checksum policy, assembly network use incl. the compiler bridge, local fake repository acceptance, no JVM surviving a timed-out attempt, healthy update duration, base images used locally after a pre-pull); record `evidence/probe.txt`. Revise design.md (and the spec if a scenario changes) first if any D0 finding contradicts D1-D4a.
- [x] 1.2 Write the fake repository (D6) and run the red simulation of main's literal step against the exact simulated production list (both Central and repo.scala-sbt.org replaced by the fake); commit `evidence/red-429.txt` (raw stdout) before implementation code. Also record the jar-429 simulation failing on main's step.

## 2. Implementation

- [x] 2.1 Commit the sbt repositories file(s) (D1, a Central-first list and a mirror-only list).
- [x] 2.2 Add the bounded retry script (per-attempt `timeout --kill-after` with a floor from D0.9, backoff, download timeouts, order switch) (D2); switch the Dockerfile's resolution step to it, keeping the launcher-jar assertion.
- [x] 2.3 Pre-resolve everything assembly needs inside the retried step and make assembly `RUN --network=none` if both CI's and CD's builders honour it (D3), or record why not. (Recorded why not: D0.5 shows assembly needs no pre-resolve and runs under `--network none`; `RUN --network=none` needs BuildKit, which could not be exercised locally; see design.md D3.)
- [x] 2.4 Add the bounded, retried base-image pre-pull step to the CI docker-image job (D4a); merge origin/main before touching `ci.yml`.
- [x] 2.5 Write the D4 worst-case arithmetic (design.md and a comment at the job timeout); raise `timeout-minutes` only if required.

## 3. Tests and proof

- [x] 3.1 Add the network-free self-test (D5) with backoff-delay, per-attempt bound, child-kill and order-switch assertions; wire the npm script and CI step (and pre-commit parity if the repo requires it).
- [x] 3.2 Run each D5 mutant and show it red; commit `evidence/mutations.txt`.
- [x] 3.3 Run the three green simulations (metadata 429 via mirror, jar 429 via order switch, retry only) and commit their raw output; check the mirror's checksum files for every fetched artifact (`evidence/mirror-checksums.txt`).
- [x] 3.4 One real `docker build` of the branch under `nice -n 19`; commit `evidence/docker-build.txt`; remove the image by exact id.

## 4. Docs

- [x] 4.1 Add the dev note on booting the image locally (D7), placeholders only.
