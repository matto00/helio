## Standing Constraints

Spec-only change: no code, schema or test edits; the live spec under `openspec/specs/` changes only at archive.

## 1. Red

- [x] 1.1 Record the red run: `grep -n -i drawer openspec/specs/refinement-chat-surface/spec.md` on the branch base finds 5 lines (10, 23, 37, 55, 67); save its output with the Write tool as `openspec/changes/rename-refine-drawer-spec-titles/evidence/red-grep.txt` and commit it

## 2. Spec delta

- [x] 2.1 Check the delta in `specs/refinement-chat-surface/spec.md` against the live spec: every copied body and WHEN/THEN is byte-identical except the five intended wording changes (record the `git diff --no-index` of copied blocks as `evidence/delta-diff.txt`)
- [x] 2.2 `openspec validate rename-refine-drawer-spec-titles --type change --strict` passes (record output as `evidence/validate.txt`)
- [x] 2.3 Design-gate note: replace "side panel" with "side sheet" in the MODIFIED block's two negations (avoids overloading Helio's "panel"), update design.md D3 to match, and re-run 2.1/2.2

## 3. Tests

- [x] 3.1 Archive probe (the change is committed first, so HEAD contains it): in a detached worktree of HEAD under the main checkout's `.concertino/scratch/HEL-2066/`, run `openspec archive rename-refine-drawer-spec-titles --yes`; it succeeds and `grep -n -i drawer` on the resulting live spec finds nothing; record both as `evidence/archive-probe.txt`; remove that worktree with `git worktree remove`
- [x] 3.2 Mutation: in the same probe, restore one retitled scenario name to "drawer" inside an ADDED block and confirm the grep finds it (proves the green grep can fail); record in `evidence/archive-probe.txt`
- [x] 3.3 Commit through the pre-commit hook (no `-n`)
