## Standing Constraints

Spec-only change: no code, schema, test or `DESIGN.md` edits. The live specs under `openspec/specs/` change only at archive.

## 1. Red

- [x] 1.1 Before anything else, run `grep -rni drawer openspec/specs` at the branch base; expect 20 lines in 9 capabilities. Save the verbatim output with the Write tool as `openspec/changes/rename-refine-drawer-remaining-specs/evidence/grep-before.txt`

## 2. Spec deltas

- [x] 2.1 Check each block in `specs/*/spec.md` against the live spec: the only differences are the ones in design.md D1 and D2. Record the per-capability diff as `evidence/delta-diff.txt`
- [x] 2.2 `openspec validate rename-refine-drawer-remaining-specs --type change --strict` passes; record the output as `evidence/validate.txt`
- [x] 2.3 Check design.md D3 and D4 against the tree (every kept line and every listed comment exists, none is missing)
- [x] 2.4 Commit through the pre-commit hook (no `-n`)

## 3. Tests

- [x] 3.1 Archive probe: in a detached worktree of HEAD under the main checkout's `.concertino/scratch/HEL-2136/`, run `openspec archive rename-refine-drawer-remaining-specs --yes`; then `grep -rni drawer openspec/specs` finds exactly D3's 13 lines, `git diff --stat` shows only the six spec files plus the moved change, and `openspec validate --specs --strict` is no worse than at the branch base. Record as `evidence/archive-probe.txt` (the grep is the after grep)
- [x] 3.2 Mutation, in the same probe: put "refinement drawer" back into one live spec line and confirm the grep count rises to 14; record it in `evidence/archive-probe.txt`; then remove the probe with `git worktree remove --force`
- [x] 3.3 Commit the evidence through the pre-commit hook (no `-n`)
