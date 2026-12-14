## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: c49379e3776f9efee9c3601da9bb55b9e3f2d1bf. Base (resolved live with resolve-review-base.sh): 00b548cf42f442aa72bfa4b4750152c0b582b062.
origin/main (dfe26be63) is one commit ahead of the base. That commit does not touch `openspec/specs/refinement-chat-surface` or `openspec/changes`.

The diff is 12 files, all under `openspec/changes/rename-refine-drawer-spec-titles/`, with no code, schema or test file.

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (the live spec says "dialog" in those titles): met at archive. I ran the archive myself on HEAD and the result has "dialog" in the requirement title and in both scenario titles.
- AC2 (no "drawer" in the capability): met. After my archive probe, `grep -n -i drawer openspec/specs/refinement-chat-surface/spec.md` exits 1. The two negations now say "side sheet", so they still assert that no side surface opens.
- Planning used the premise-validation count of three stale headers plus two negations, not the ticket's "two titles". This is recorded as self-approved in design.md under Planner Notes, and it stays within AC2. Nothing was silently reinterpreted.
- Tasks 1.1 to 3.3 are all marked done and match the commits.
- Scope: only this capability. Other capabilities that mention "drawer" are listed as out of scope in the non-goals.
- Behaviour is preserved. I compared the base spec with the post-archive spec line by line, ignoring order. The only differences are the 5 intended wording changes and the two cosmetic requirement-title rewords needed for REMOVED+ADDED ("existing" dropped; "is written" became "SHALL be written"). Every WHEN/THEN line and every body is byte-identical, and the Purpose section is unchanged.
- workflow-state.md lists no constraints (`CONSTRAINTS: []`).

### Phase 2: Code Review — PASS
Issues: none blocking.

No `frontend/**` or `backend/**` file changed, so none of the listed npm or sbt gates apply. I ran these checks myself:
- Red grep at the base: `git grep -n -i drawer 00b548cf4 -- openspec/specs/refinement-chat-surface/spec.md` finds 5 hits, at lines 10, 23, 37, 55 and 67. This matches evidence/red-grep.txt.
- `openspec validate rename-refine-drawer-spec-titles --type change --strict` (openspec 1.10.0) printed "Change ... is valid" and exited 0.
- Archive probe: I created a detached worktree at c49379e37 under `.concertino/scratch/HEL-2066/eval-probe` and ran `openspec archive ... --yes`. It exited 0 with "+ 2 added, ~ 1 modified, - 2 removed, → 1 renamed". The drawer grep then exits 1. The result has 5 requirements and 9 scenarios, the same as the base, so nothing was lost. I removed the worktree with `git worktree remove --force` (it was dirty from the archive), and `git worktree list` no longer shows it.
- `npx prettier --check` passed on the change dir and on the post-archive spec plus the archived dir.
- `npm run check:openspec` in the worktree reports "openspec/ is clean".

### Phase 3: UI Review — N/A
No trigger path changed: no `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` file. The live spec changes only at archive. I started no servers.

### Overall: PASS

### Non-blocking Suggestions
- evidence/archive-probe.txt says "none lost: 6 requirements, 7 scenarios". The header list in the same file shows 5 requirements and 9 scenarios, and my probe confirms 5 and 9, the same as the base. The conclusion ("none lost") is true but the numbers are wrong. Correct them to "5 requirements, 9 scenarios" so the archived evidence does not misstate itself.
- evidence/archive-probe.txt records a probe of ffe233909, not HEAD. The later commit only adds that evidence file, and my probe of HEAD c49379e37 matches it.
- For Delivery: running `scripts/check-openspec-hygiene.mjs` on the post-archive probe tree flags `archive/2026-12-13-rename-refine-drawer-spec-titles/files-modified.md` as an executor handoff that must not persist. Delete files-modified.md before or after archiving, or the pre-commit hook will fail the archive commit.
