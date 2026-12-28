## Evaluation Report — EVAL_CYCLES=1 (evaluation-4.md)

Reviewed commit: `705a89ead0963d769479f91c159d2933b70f0ba7`, against `3e0b46921` (origin/main at the end of the review too).
Raw output of my runs: `/home/matt/Development/helio/.concertino/scratch/HEL-2272/eval4/` (outside the worktree).

### Phase 1: Spec Review — PASS

- **The squash changed no code.** `a6f8af4de` and `bf6ffdca4` differ only in three files of the change directory (`changed-files.md` and
  the two last gate reports).
- **The archive changed no code.** `2ab2cd6b2` only renames the change directory and adds the three spec deltas to `openspec/specs/`.
- **Since `a6f8af4de`, two code files differ:** `NodeSnapshotOverwriteOps.scala` and `PartDeleteSnapshotRowsSpec.scala`, both in the fix.
- `design.md` and `changed-files.md` describe the fix. C1 and C2 are honoured.

Issues: none.

### Phase 2: Code Review — PASS

**The fix.** With neither a step nor a root id, `replaceForOutputs` finds no Output, so it takes the existing "nothing to write" path:
no delete, no insert, no `andThen`. It fixes the defect that the check reported and adds no exemption to the check.

**No production caller can reach the case:**

- The only two callers are the run's write chain and the Output backfill. `NodeSnapshotWriterGuardSpec` keeps it that way.
- The run chain takes its ids from a `NodeKey`, which is a step or a root. An Output with neither is skipped before that.
- The backfill gets both ids from a stored or just inserted Output (`OutputService.triggerBackfill`, its only entry). V98's check
  constraint `outputs_root_id_matches_node_step_id` requires exactly one of the two, and the insert resolves the root before it returns.
- So the fix also cannot silently stop a real backfill.

**Runs:**

| Check | Result |
| --- | --- |
| New test on the code before the fix (`2ab2cd6b2`, throwaway worktree, removed) | red: rows of (root1, root2) were (1, 0), not (2, 2); the other 8 cases passed. Same as the recorded red run |
| `check:node-root-encoding` before the fix | exit 1, one violation, line 53 of `NodeSnapshotOverwriteOps.scala` |
| 185 backend suites: every spec that names the snapshot repository, the backfill or `OutputService`, and the run, Output, snapshot, draft-save and late-write specs | 1,887 passed, 0 failed, 2 canceled (opt-in measurements) |
| Every npm step of CI's `frontend` job except the installs, 77 steps | all pass; see the note |

Note: `check:openspec:selftest` failed in the first pass because of my setup, not the change. I had put TMPDIR inside the main checkout,
and three of its cases need a directory outside any git repository. With TMPDIR outside, it passes 21 of 21.

I did not repeat `testFull` or `npm test`. The full backend run was on `1336285a8`. No frontend file changed since then, and the
backend change is one branch that only the suites above can reach.

Issues: none.

### Phase 3: UI Review — N/A

No file in `frontend/` or `schemas/` changed since `a6f8af4de`. The `openspec/specs/` change is text. The changed branch cannot be reached
from the app, so the UI result of evaluation-2 still holds and I did not start the app.

### Overall: PASS

### Non-blocking Suggestions

- The PR text says "Only four backend test files and files under `openspec/` changed after" the full backend run. That is no longer true:
  `NodeSnapshotOverwriteOps.scala` changed too. Correct it, or point to CI's run on the new head.
