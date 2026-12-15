## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `f7f88dda3df82c960b0d989fdb8e97ede8045e77`. The diff base was resolved live: `6779ed8015d6d8b035f75ccfc173416c0de40fb0`.
Cycle 2 delta: `c9f528095..f7f88dda3`.

### Phase 1: Spec Review — PASS

Issues: none.

- **CR-3 is resolved.** `proposal.md` now says odd attempts are Central-first and even attempts are mirror-only, and
  explains why (probe D0.6). It says assembly is network-free under `--network none` (probe D0.5) and runs under the
  winning list. `tasks.md` 2.1 reads "a Central-first list and a mirror-only list". The design.md D1 pointer now refers
  to D2's revised list switch.
- **Everything else from cycle 1 still holds:**
  - The acceptance criteria are met.
  - The D2 revision is honestly recorded and proven.
  - The checksum guarantee is unchanged, and all 1075 mirror artifacts were re-hashed.
  - The red runs were committed before any implementation (298417ed9).
  - The spec scenarios hold.
  - No file the PR creates exceeds about 400 lines.
- **ci.yml length.** The orchestrator ruled on it: ci.yml was already 1026 lines before this PR, so it belongs to the
  existing backlog, and the cycle-2 growth is comment-only. I accept that ruling.

### Phase 2: Code Review — PASS

Issues: none.

- **CR-1 is resolved.** The ci.yml comment and design.md "D4 numbers" now count the 5 s `--kill-after` grace. I
  re-checked the arithmetic:
  - Pre-pull: 2 x (3 x 50 + 15) = 330 s.
  - Build: 186 + (3 x 125 + 30 = 405) + 180 + 30 = 801 s.
  - Total: 330 + 801 + 40 = 1171 s. With the 60 s headroom that is 1231 s, so the timeout is 21 min (1260 s, 89 s
    headroom).
  - The step clamps still hold: 360 s over 330 s and 840 s over 801 s. The clamps plus set-up come to
    1200 + 40 = 1240 s, which is within 1260 s.
  - `timeout-minutes: 21` is set.
- **CR-2 is resolved.** The unbacked jar-hash sentence is gone from `evidence/docker-build.txt`. The header's note about
  origin/main was also reworded to be accurate. No other evidence content changed.
- **New pre-pull mutation evidence** (`evidence/mutations-prepull.txt` and `harness/run-mutants-prepull.sh`). The 7
  mutants are real sed edits, and each has a guard that fails the run if the edit changes nothing. When I re-ran the
  harness, every mutant went red and the control stayed green, matching the committed output.
- **Gates I re-ran fresh:**
  - `selftest:docker-sbt-update`, `selftest:docker-prepull-base-images` and `selftest:docker-install-sbt` all exit 0.
  - `check:precommit-ci-parity` and `check:openspec` exit 0.
  - The sbt-update mutant harness: every mutant went red and the control stayed green.
  - Prettier is clean on ci.yml and the change's markdown.
  - The worktree is clean.
- I did not run a docker build. No code changed in cycle 2, and the real CI docker-image job will run on the PR.

### Phase 3: UI Review — N/A

No UI-trigger files changed, and no servers were started.

### Overall: PASS

### Non-blocking Suggestions

- **Stale handoff file.** `files-modified.md` line 10 still says "job timeout 8 -> 20 min". It should say 21. It is only
  the executor's handoff file and is not shipped behaviour.
- **Real CI job.** The real CI `docker-image` job on the PR is still the outstanding live proof. Per lane constraint
  C11, a sbt download or checksum failure there is a finding, not a flake.
