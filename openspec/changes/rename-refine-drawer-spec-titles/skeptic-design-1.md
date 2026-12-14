## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 00b548cf42f442aa72bfa4b4750152c0b582b062 (change dir untracked on top of it).

### What I verified (with evidence)

- **Spawn-cwd guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/rename-refine-drawer-scenario-titles/HEL-2066`.
- **Premise (5 stale sites, not 2)**: `cat -n openspec/specs/refinement-chat-surface/spec.md` shows "drawer" at line 10 (requirement title), 23 and 37 (scenario titles), 55 and 67 (HEL-2032 negations). The design's line citations are correct, and AC2 ("finds nothing") covers all five, so D1 and D3 are in scope.
- **Copied bodies are byte-identical apart from the intended edits**: `diff` of live lines 54-83 against the delta's MODIFIED block shows only `side drawer` -> `side panel` (2 lines). `diff` of live lines 19-40 against the ADDED blocks shows only the two scenario-title changes plus the two requirement-title changes. No WHEN/THEN drift.
- **Strict validate**: `openspec validate rename-refine-drawer-spec-titles --type change --strict` -> `Change 'rename-refine-drawer-spec-titles' is valid`, exit 0 (openspec 1.10.0).
- **D2 archive probe (independently re-run)**: in a detached worktree of HEAD under `.concertino/scratch/HEL-2066/skeptic-probe` with the change dir copied in, `openspec archive ... --yes` -> `+ 2 added, ~ 1 modified, - 2 removed, → 1 renamed ... archived as '2026-12-13-rename-refine-drawer-spec-titles'`. `grep -n -i drawer` on the resulting live spec -> no matches. `openspec validate refinement-chat-surface --type spec --strict` -> valid. Resulting header list: all six requirements and seven scenarios present (none lost), renamed and re-added ones at the end as D4 says.
- **D2 premise that a plain MODIFIED retitle fails**: reproduced with a probe change MODIFYING "Nothing is written until..." with the retitled scenario: strict validate errors `MODIFIED ... omits scenario(s) the current spec still has: "Closing the drawer or the review page ..."` and archive `Aborted. No files were changed.` So REMOVED+ADDED is necessary, not gratuitous. (I did not re-probe the RENAMED+MODIFIED and same-title REMOVED+ADDED variants; the chosen path works regardless.) Probe worktree removed with `git worktree remove`; `git worktree list | grep -c skeptic-probe` -> 0.
- **D3 "side panel"**: `grep -i "side panel"` across `frontend/src`, `e2e`, `openspec/specs` finds no UI or spec concept by that name (one unrelated hook comment), so it collides with no existing surface. The e2e guard (`e2e/hel2032-refine-in-ask-dialog.spec.ts:96`, `.refinement-drawer` count 0) asserts DOM, not spec text, so it is unaffected. Keeping the negation (rather than deleting it) preserves HEL-2032's assertion; that is the right call.
- **Scope**: no code/schema/test changes; other capabilities' "drawer" explicitly a non-goal, consistent with the ticket ("in that capability").

### Verdict: CONFIRM

### Non-blocking notes

- D3 wording: "panel" is Helio's core domain noun (dashboard panels; the same requirement says "Ask about this panel" and "panel ask sheet"). "No side panel SHALL open" reads fine to a UI reader but overloads the term. "No side sheet" or "No edge-anchored side surface" would avoid the collision. Implementer's choice; either satisfies AC2.
- tasks.md 3.1: a detached worktree of HEAD contains the change only once it is committed, but the commit is task 3.3. Either commit before the probe or copy the change dir in (as I did), and say which in `archive-probe.txt`.
- tasks.md has an empty `## Standing Constraints` heading; fill or drop it.
