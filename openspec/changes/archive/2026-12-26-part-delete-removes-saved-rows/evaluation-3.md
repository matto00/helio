## Evaluation Report — EVAL_CYCLES=1 (evaluation-3.md)

Reviewed commit: `a6f8af4deeb54bfc63a98e2883c125ba865a0469`, against `3e0b46921` (origin/main at the end of the review too).
Raw output of my runs: `/home/matt/Development/helio/.concertino/scratch/HEL-2272/eval3/` (outside the worktree).

The change request of the final gate is met. Since `1336285a8`, which passed in evaluation-2, only four backend test files and files in
this change directory differ. "No product code" is correct.

### Phase 1: Spec Review — PASS

- `specs/pipeline-draft-save/spec.md` now names the accepted window: an Undo while a run is going. It agrees with `design.md`
  (line 82): `materialized: true`, no rows, until the next run, and no old rows. `openspec validate --strict` passes.
- C1 is honoured: the row count is still checked first, and `secondWaited` is still checked and was not weakened. C2 is honoured.
- `changed-files.md` lists the harness change.

Issues: none.

### Phase 2: Code Review — PASS

The harness fix:

- `awaitLockWaitOf` takes an optional `parkedAt`. With it, a session counts only when it has an ungranted advisory lock with exactly the
  harness's two keys. The `pipeline_runs` status update that caused the flake waits on a transaction, so it can no longer match.
- All three places that wait for a park pass it: `writeFirst` and `deleteFirst` in `PartDeleteRaceSupport`, and `interleave` in
  `PipelineDeleteLateWriteRaceSpec`. The keys match the ones each harness locks.
- The other callers, `ReplaceContentsLayoutRaceSpec` and `OutputDeleteRacesPanelCreateSpec` (two calls each), do not pass it. For them the
  query selects the same sessions as before.
- The wait of the second side still accepts any lock wait. That is right: it blocks on row locks, not on the park.

Runs:

| Check | Result |
| --- | --- |
| Recorded evidence, `race-harness-30-runs.txt` | 30 runs, each exit 0 with 24 passed; each run started its own database |
| Recorded mutation, `race-harness-weak-lock-mutation.txt` (weak lock at the delete sites) | 11 of 24 cases red: 5 left-over rows, 5 foreign key failures, 1 kept Output without rows |
| My loop: both late-write race specs and the two other callers | 24 runs, each 38 passed; every second run was limited to two CPU threads to change the timing |
| My run of 41 suites: the `LockRaceSupport` users and the other lock, race and snapshot specs | 456 passed, 0 failed |
| lint, typecheck, format:check | exit 0 |
| schemas, scala-quality, openspec, spec-structure, migration-versions, tokens, credential, temp-dir, repo-integrity, jest-shards, e2e-types, api-url-guard, eslint-ts-rules | exit 0 |

- The flake showed in about one run of seven. At that rate my 24 clean runs alone have a chance of about 2.5%; with the 30 recorded
  runs it is about 0.02%.
- U+FFFF is now in `Awkward`, and `NodeSnapshotBatchStatementSpec` passes with it.
- I did not repeat `testFull`, `npm test` or the frontend build. They passed on `1336285a8`, and nothing they cover changed except the
  four test files, which I ran.

Issues: none.

### Phase 3: UI Review — N/A

The diff since `1336285a8` has no file in `frontend/`, `schemas/`, `openspec/specs/` or the backend main code. The UI result of
evaluation-2 still holds, so I did not start the app.

### Overall: PASS

### Non-blocking Suggestions

- Still open, for the PR text: give the split of the 31 red cases (25 rows left behind, 5 foreign key failures, 1 guard), and do not say
  that a user can delete a source that feeds one of several roots.
