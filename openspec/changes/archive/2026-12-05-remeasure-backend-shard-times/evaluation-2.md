## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD e9ec4909a290ee4fdcd178299fef1bea3d93d5d5. The base was re-resolved live as
6240a6653fe36b89fd2c6c1997906a909c322ebd. The cycle-2 delta over 5bee3b67f touches three files:
- `scripts/ci-prune-sbt-cas.selftest.mjs`: 7 lines changed.
- `evidence/red-locale-partial-revert.txt`: new.
- `evaluation-1.md`: committed by the executor.

Every other file is unchanged since cycle 1, so the cycle-1 checks still hold for them: the measurement re-derivation, the partition gate (1003 = 1003 on all 4 shards), the weights reproducibility and the deadline arithmetic.

### Phase 1: Spec Review — PASS
- CR 1 from cycle 1 is addressed as requested. The lap assertion is now `1000 <= lap < 5000`, and the check name and comment were updated to match.
- The red run of the partial-revert mutation is committed as `evidence/red-locale-partial-revert.txt`. It shows `size_before lap 1796494613407 ms` and exit 1.
- There is no scope creep.

### Phase 2: Code Review — PASS
I ran these myself in WORKTREE_PATH:
- **Partial revert** (only `scripts/ci-prune-sbt-cas.sh:28` back to `${EPOCHREALTIME/./}`), run with `PRUNE_SCRIPT=<scratch copy>`: the selftest is RED. It reports `size_before lap 1796495137407 ms` and exits 1. This mutant survived in cycle 1 and is now killed.
- **Full revert** (the base script): RED, `size_before lap 407 ms`, exit 1.
- **Real script**: `npm run selftest:ci-prune-sbt-cas` passes, exit 0. The locale case actually ran here; it was not skipped.
- `npm run check:ci-sbt-guard` exit 0, `npm run check:ci-sbt-guard:selftest` exit 0, and the generator test passes (OK).
- `eslint` and `prettier --check` on the changed files are clean.
- `scripts/ci-prune-sbt-cas.selftest.mjs` is 242 lines, under the ~400 limit.

The 5000 ms upper bound is generous against the 1.2 s shim sleep, so it should not flake on a slow runner.

### Phase 3: UI Review — N/A
No UI-affecting files changed.

### Overall: PASS

### Non-blocking Suggestions (carried from cycle 1, still open)
- The PR body should state that the 98 s / 13.6 % headroom figure covers main runs only. One PR leg took 664 s, which leaves 56 s of headroom against 720 s.
- `.github/workflows/ci.yml:330-331` comment lines are 121 and 131 characters.
- D11 is still owed at Delivery: merge from main, then re-run the missing-weight-row check.
