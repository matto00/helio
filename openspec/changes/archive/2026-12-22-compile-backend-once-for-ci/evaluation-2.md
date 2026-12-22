## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD: `fea4857694a68225f7d6b1b1abb5a5195ce384b8`. The base, resolved live, is `92412ad1e` (origin/main,
unchanged since cycle 1). The worktree is clean. The cycle-2 commit `fea485769` touches only these files:
- `ci.yml` (a deadline value and comments)
- `MISTAKES.md`
- `design.md` (Executor Notes)
- `evidence/measurement.md`
- 8 new `evidence/probe/*.txt` files
- `evaluation-1.md`

`scripts/ci-backend-compiled.sh`, its selftest, `scripts/ci-sbt.sh`, `package.json` and the weights file are
unchanged. The cycle-1 CI proof equivalence therefore still holds, apart from the deadline value, which is judged below.

### Phase 1: Spec Review — PASS

- CR1 (probe evidence) is fixed. All 8 probe runs are tracked as `.txt` (`git ls-files` shows 8). Line counts are
  87/5/83/85/83/236/11/85, and the compile lines match what I read from the original `.log` files in cycle 1. For
  example, D2 shows 1 + 225 + 97 main and 1489 test-classes, and probe B shows only the meta-build's 1 source.
  measurement.md lines 5, 7 and the table's Log column now cite the `.txt` names. No `probe*.log` reference remains
  (`git grep`).
- The D5 finding now states exactly what was probed, and says that compiler options were not probed.
- The planning artifacts reflect the final bounds: design.md's Executor Notes and measurement.md's "Bounds" section give
  480 s and its arithmetic. They also name the PR's own run (the first run of the final bounds and of the PR prune canary
  in the compile job), which must be green before merge, and the first main run after merge.
- C1 is unaffected: the test-leg deadline stays 840 s, and the proof figures are unchanged.

### Phase 2: Code Review — PASS

Fresh gate runs at fea485769, all exit 0:
- `check:ci-complete-needs` and its `:selftest`
- `check:ci-sbt-guard` (includes the selftest-leg check) and its `:selftest`
- `selftest:ci-backend-compiled`
- `check:openspec`, `check:openspec-version`, and `openspec validate`, which reports the change as valid

In a detached scratch worktree at HEAD (now removed), with root `npm ci`:
- `npm run format:check`: pass
- `npm run lint`: pass
- ci.yml parses as YAML

Deadline arithmetic (480 s):
- In-step deadline: 480 s, against the worst measured cold compile of 313 s, so 53% headroom, over the 25% floor. It
  also clears the ~310-365 s worst case projected from HEL-527's PR legs.
- Step bound: 480 + ~33 s capture/grace (ci-sbt's 25 s capture budget + 5 s grace + ~3 s) = ~513 s, under the 600 s
  (10 min) step bound. That leaves 87 s.
- Job bound: the step bound, not the deadline, enters the sum. 45 s pre-steps + 600 s step + 85 s post-steps = 730 s,
  under 900 s (15 min). Unchanged and correct.
- The hang proof is still valid: the deadline mechanism is the same script, and only the number changed.

Comments:
- ci.yml:285-287 and :351 now state 480 s and 513 s.
- ci.yml:501-503 no longer claims shard 0 carries the prune and saves. It now says they "moved to `backend-compile` in
  HEL-2210".
- No stale 420 s remains, apart from the historical "widened from 420 s" note in measurement.md.

MISTAKES.md:219-225:
- It narrows the claim to the five probed edit kinds and notes that compiler options were not probed.
- It places the files correctly: `.jvmopts` is written by the CI step, the weights are in
  `backend/project/test-suite-weights.tsv`, and the scripts are under the archived change's `evidence/`.

Skipped hooks (CON-185): `fea485769` discloses `git commit -n` with the CON-313 reason. Its content is covered by the gate
runs above.

### Phase 3: UI Review — N/A

No UI-trigger paths changed.

### Overall: PASS

### Non-blocking Suggestions (carried from cycle 1; none blocks)

- PR body:
  - State the ci.yml file-length reading.
  - Name the PR's own run as the first run of the 480 s deadline and of the compile-job prune canary.
  - Name the first main run after merge as the check on the main-only prune and saves.
- The mutation-red evidence for the new selftest and guard was committed with the implementation. Label it as
  mutation-red in the PR.
- Follow-up candidates (MINOR):
  - A static check that every `needs.<job>.outputs` reference has `<job>` in that job's `needs:`.
  - The wall-time spread between legs (412-611 s within one attempt) despite even weights.
