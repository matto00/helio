## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: 2a91f91ca670f4fd7aef9df445abbd2973788965 (diff base 89dc47139, LIVE-resolved via resolve-review-base.sh).
Scope: helio-mcp only (src/tools, apiTypes, README, a seam script) plus the change dir. No frontend/backend/schemas files.

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC1 (move/resize only named panels; unnamed panels and breakpoints untouched; new layoutVersion returned):
  `movePanelsHandler.ts` `buildPatch` copies the stored breakpoint and overwrites only named fields of named items;
  only named breakpoints are put in the PATCH. Covered by handler specs (one PATCH, `lg` only, B/C equal) and the live
  seam ("one PATCH sent, lg only", "B and C untouched", "result carries the new layoutVersion").
- AC2 (no fresh version or full list needed; concurrent edit never silently overwritten): every PATCH carries
  `expectedLayoutVersion` = the base's version, so the backend CAS refuses any write resolved against a stale base.
  On a 409 the retry base is `err.current` (the conflict's dashboard) and `buildPatch` re-applies only the named changes
  to it, so the stale first layout is never re-sent. `changedNamed` compares every named panel's item in every named
  breakpoint between the previous base and the conflict's layout (moved, resized, removed or added) and returns
  `layout_conflict` / `named_panel_changed` before any further PATCH. Bound is `MAX_ATTEMPTS = 3`. Strict mode returns
  `version_mismatch` with no PATCH, or rethrows the 409 (rendered by the existing `layoutConflictResult`, whose
  "not retried" wording is accurate there). I verified this live myself (below): the rival's move of an unnamed panel
  survived the retry, and the rival's move of a named panel was surfaced and stayed stored.
- AC3 (`create_content_panel` w/h, result carries panel + layoutVersion): `placementsHandlers.ts:105-121`; pack 409
  surfaced via `PlaceOutputsPackConflictError` naming the created id. Seam specs cover sized, default-4, unsized
  (exactly one call, unchanged result) and pack-conflict paths.
- AC4 (description pointers, 4096 cap): `place_outputs` and `create_content_panel` name both `auto_layout_dashboard`
  and `move_panels`; `update_dashboard_layout` names `move_panels`. Additions are separate trailing sentences
  (HEL-1958-merge-friendly). Measured at HEAD: move_panels 1550, update_dashboard_layout 1631, place_outputs 1725,
  auto_layout_dashboard 1804, create_content_panel 2007 characters, all under 4096.
  Executor's claim verified TRUE: 9 pre-existing tools already exceed 4096 (add_pipeline_step 25427, propose_pipeline
  8176, apply_combined_proposal 6908, analyze_pipeline_proposal 6747, create_pipeline 6347, update_output 6277,
  add_output 6054, apply_patch_set 5510, apply_pipeline_proposal 4075). This PR grows NONE of them: the diff touches
  description strings only in `placements.ts` (place_outputs, create_content_panel), `writeDeletesLayout.ts`
  (update_dashboard_layout) and the new `movePanels.ts`. Existing description tests and drift guards are green.
- AC5 (file sizes): created/grown source files: movePanelsHandler.ts 257, movePanels.ts 72, placements.ts 126 (+7),
  placementsHandlers.ts 122 (+20), writeDeletesLayout.ts 196 (+4), apiTypes/panels.ts 155, scripts/movePanelsSeam.ts
  226, tests 264/255/217. None near ~400.
- Scope: no creep; HEL 1767 folded in as ticket.md records. No backend/schema contract change needed (reuses the
  existing layout CAS and auto-layout routes). Spec delta's MODIFIED requirement narrows "never retry" accurately.
- CONSTRAINTS in workflow-state.md: `[]` (nothing to honor). Lane constraints file honored by my own run.

### Phase 2: Code Review — PASS
Gates (my own fresh runs in WORKTREE_PATH, outputs in
/home/matt/Development/helio/.concertino/scratch/HEL-1768/eval1/):
- `npm run lint`: exit 0. `npm run format:check`: exit 0. `helio-mcp npm run typecheck`: exit 0.
- Root jest, 3 workers, nice 19: 117 suites / 1181 tests passed (helio-mcp subset 112 suites / 1157 tests, incl.
  movePanelsHandler.test.ts and movePanelsSeam.test.ts). Frontend/backend gates not triggered (no files changed there).

Red-first / mutation evidence:
- red-run.txt is genuine: first run fails at compile (`Cannot find module './movePanelsHandler.js'`), second run shows
  9 failed / 1 passed with `MCP error -32602: Tool move_panels not found` — a real pre-implementation red. Not committed
  separately because the pre-commit typecheck refuses it; acceptable under lane rule C12 with the .txt evidence.
  (Note: the seam test's first assertion changed from `.dashboard.layoutVersion` to `.layoutVersion` after the red run,
  matching the tool returning the dashboard itself; harmless.)
- mutations.txt (M1 same-panel guard off, M2 bound 3->5, M3 unnamed panels dropped, M4 live-panel check removed) is a
  summary; I did not re-execute mutations (read-only role), but each maps to an assertion I read that would fail:
  M1 -> handler "named panel is surfaced, with no further PATCH" (toHaveLength(1)); M2 -> "stops after 3 PATCHes" and
  seam attempts 3; M3 -> `toEqual([..., B, C])`; M4 -> ghost-id tests. A stale-resend mutation (not refreshing `base`)
  would also fail "concurrent move of another panel survives" (expects patches[1].expected 6 and B's new y).

Live seam: I re-ran `helio-mcp/scripts/movePanelsSeam.ts` myself against the lane backend (port 10107, DB
helio_hel1768): RESULT GREEN, all 19 checks, throwaway user deleted by exact id. Output:
/home/matt/Development/helio/.concertino/scratch/HEL-1768/eval1/seam-rerun.txt. Matches the committed
live-seam-transcript.txt. The deterministic race performs the competing PATCH through a second client before
forwarding move_panels' PATCH, so the first PATCH is a real backend 409.

Code quality: clear naming, no magic values (MAX_ATTEMPTS, FIELDS), zod-free handler split from registration
(consistent with layoutHandlers.ts), DRY reuse of `PlaceOutputsPackConflictError`, `guarded`, `jsonResult`,
`LAYOUT_BREAKPOINTS`. No dead code / TODO. Error paths never silent: post-write `verifyWritten` reports a dropped or
altered named item.

### Phase 3: UI Review — N/A
No trigger matched (no frontend/**, ApiRoutes.scala, schemas/** or openspec/specs/** file changed; the spec delta lives
under openspec/changes/).

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- tasks.md 3.2 says "a 4096-char test covering every registered tool"; the implemented test (movePanelsSeam.test.ts
  "layout tool descriptions") covers only the five layout tools because nine pre-existing tools are already over the cap.
  Amend the task text at archive so the artifact matches what shipped.
- The nine pre-existing over-cap descriptions (add_pipeline_step at 25,427 chars is 6x the cap) are a candidate for the
  orchestrator to raise per the follow-up policy; not caused or grown by this PR.
- `create_content_panel` w/h: the backend clamps per kind (e.g. markdown/image minH 5, `PanelPacker.scala:42-43`), so
  `h: 3` stores 5 (the executor hit this in the live seam). The result returns only the panel and version, not the
  stored size. Consider one clause in the description ("sizes are clamped to the kind's readable minimum, as in
  auto_layout_dashboard"); the spec scenario "sizes exactly that panel at 12x3" is true of the request, not the stored
  geometry for markdown.
- README line "currentLayoutVersion, dashboard, nextStep}`" renders at column 0 inside the bullet (Prettier wrap of a
  long inline code span); cosmetic.
- `scripts/movePanelsSeam.ts` uses `Record<string, any>` with an eslint-disable and no stated justification; a
  one-word reason (untyped JSON from a live backend) would satisfy the type-safety rule.
- Design note (not a defect): a retry's live-panel check relies on the same-panel guard plus `verifyWritten`, since the
  409 body carries no `panels`; the comment at movePanelsHandler.ts:202-205 documents this correctly.
