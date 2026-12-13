## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 2fdc5486cfa20872ae9c6f23c19ba20d0480016a (base 112445887288de4e2ef3f4d7ae35e851ed9a0336, resolved live).
Commits: 6b01530af (red guard + evidence, no CSS), 2fdc5486c (CSS fix + docs + green/mutation evidence).

### Phase 1: Spec Review — FAIL

- AC1 (underline only as wide as the visible text): PASS. `AuditEventTable.css:132-135` adds `width: fit-content;
  max-width: 100%` to `.audit-event-table__id`. Measured in the running app: every UUID id box == text width (216 px)
  at 1280 and 390 px, light and dark; hovered UUID's box right edge == text right edge (608.89/608.89 at 1280,
  364.88/364.88 dark 390, 316.88/316.88 light 390), border `--app-border-strong` (rgba(33,29,25,0.2) light,
  rgba(242,239,233,0.18) dark).
- AC2 (ellipsis + focus reveal at 390/1280, both themes, running app): PASS, checked by me (see Phase 3).
- AC3 (DESIGN.md note describes the hover underline): PASS. DESIGN.md:861-867 describes the reserved transparent
  border, `--app-border-strong`, the reason (row wash), `fit-content`/`max-width: 100%` and the capped long id. Accurate
  against the CSS.
- AC4 (HEL-2075 archive task 3.5 note): PASS. One sub-bullet under 3.5 in
  `openspec/changes/archive/2026-12-11-audit-table-stable-widths/tasks.md:28`; checkbox and wording of 3.5 unchanged;
  statement (wash dropped, 1.00:1, 3.6 replaced it with the border) matches 3.6 and the CSS comment.
- Spec delta (`specs/audit-events-ui/spec.md`) adds the hover-underline sentence and scenario; matches the behaviour.
- Scope: no creep. No backend/schema change. CONSTRAINTS list is empty.
- ISSUE (artifact accuracy, task 1.1/2.3 ticked but not done as written): `evidence/before-measurement.txt:11` states
  "Screenshots: /home/matt/Development/helio/.concertino/scratch/HEL-2100/ (evidence runs write widths-*/id-* pngs via
  evidencePath)". At review start that directory held only `driver-constraints.md`: no executor screenshot was ever
  saved there (the executor self-reported this). The spec's `evidencePath` writes to the worktree's gitignored
  `e2e-evidence/HEL-2075/`, which `cleanup.sh --phase4` destroys and which my own spec runs have since overwritten.
  `evidence/after-measurement.txt:12` similarly cites those worktree-local pngs. Committed evidence must not claim an
  artifact location that never held it.

### Phase 2: Code Review — PASS

Gates (my own fresh runs in WORKTREE_PATH after `npm ci`): `npm run lint` exit 0, `npm run format:check` exit 0,
`npm run typecheck` exit 0, `npm --prefix frontend run build` exit 0, `npm test` (root 133 suites / 1373 tests,
frontend 1195 suites / 12179 tests) all passed, including `AuditEventTable.test.tsx`.

- Red-first: the spec file is byte-identical between 6b01530af and 2fdc5486c (`git diff 6b01530af 2fdc5486c -- e2e`
  is empty) and 6b01530af touches no CSS, so the committed red run was on the old CSS. The red-run .txt is a
  hand-written summary (the dark run was grep-filtered, the light output truncated; both disclosed), so I did not rely
  on it alone. Independent reproduction in the running app (1280 px, light), applying the pre-fix rule
  (`width:auto; max-width:none`) via an in-page style override: every UUID box 254.39 px vs text 216 px, overshoot
  38.39 px (the helper's 1 px tolerance fails, so the new assertion is red on the old CSS). Mutation (`max-width:none`
  only): long id box 660 vs cell content 254, so the new "a long id is capped at its cell and keeps its ellipsis"
  assertion fails. Shipped CSS: overshoot 0, long id box 254.39 vs content 254 (within 1 px). Red-first and the
  mutation are proven. Running `prettier --write` on the spec before the red commit is formatting only; fine.
- Spec green, my runs: `e2e/hel2075-audit-table-stable-widths.spec.ts` 2 passed light (20.4 s) and 2 passed dark
  (17.1 s); logged re-based headroom probe "smallest 36-character id slack at 390 px: 36" (>= 32).
- Re-based headroom probe (`hel2075...spec.ts:341-355`): moves from the span's clientWidth to the td's content width,
  same threshold; it measures the same quantity the span used to stand in for. Not weakened.
- HEL-866 guards that visit /settings (`state-surface-contrast-guard-routes-dense.spec.ts`,
  `state-surface-contrast-guard-overlays-chrome.spec.ts`, both grep-confirmed): 12 passed, 0 new exemptions.
- File sizes: spec 357 lines, CSS 154 lines; no touched file grew past ~400 lines (DESIGN.md is the pre-existing
  long doc, +6 lines).
- CONTRIBUTING / DESIGN mechanical rules: tokens only, no literals added; comment present. Helper is a typed function,
  no `any`; soft-expect messages are specific. No dead code.

### Phase 3: UI Review — PASS

Running app on DEV_PORT 7532 / BACKEND 10439, lane DB helio_hel2100, a throwaway user with five UUID rows plus the
110-character id (deleted afterwards by exact id via `buildUserDeleteSql`). No dialog open; no console errors or
warnings (0 of 14 messages).

| Viewport / theme | UUID box minus text | Long id unfocused | Long id keyboard-focused |
| --- | --- | --- | --- |
| 1280 light | 0 (all 6) | sw 660 > cw 254, ellipsis | sw 254 == cw 254, wraps, h 40, focus ring |
| 1280 dark | 0 (all 6) | sw 660 > cw 254 | sw 254 == cw 254, h 40 |
| 390 dark | 0, no UUID truncated | sw 660 > cw 252, h 14 | sw 252 == cw 252, h 40 |
| 390 light | 0, no UUID truncated | sw 660 > cw 252, ellipsis | sw 252 == cw 252, h 40, title = 110 chars |

Focus was reached by keyboard (Shift+Tab, Tab; `:focus-visible` true). Screenshots (main checkout scratch):
/home/matt/Development/helio/.concertino/scratch/HEL-2100/eval-1280-light-uuid-hover.png,
eval-1280-dark-uuid-hover.png, eval-390-light-uuid-hover.png, eval-390-dark-uuid-hover.png,
eval-1280-light-long-unfocused.png, eval-1280-light-long-focused.png, eval-1280-dark-long-focused.png,
eval-390-light-long-unfocused.png, eval-390-light-long-focused.png, eval-390-dark-long-focused.png.

### Overall: FAIL

### Change Requests
1. `openspec/changes/audit-id-hover-underline-width/evidence/before-measurement.txt:11` — replace the "Screenshots:
   .../scratch/HEL-2100/ ..." line with an accurate statement: no screenshots were saved to the scratch directory
   before the fix; the spec's evidencePath pngs were written to the worktree's gitignored `e2e-evidence/HEL-2075/`
   and are not retained. Make `evidence/after-measurement.txt:12` say the same (worktree-local, gitignored, not
   retained), and either cite the evaluator's screenshots listed above as the retained visual evidence or say none
   are retained. Do not tick a task for an artifact that does not exist: amend tasks 1.1 and 2.3 in `tasks.md` to
   say where the numbers came from and that the screenshots were not saved to scratch (or save them there now and
   say so). Text-only change; no code or spec change needed.

### Non-blocking Suggestions
- `evidence/red-run-underline-width.txt` says "47 entries" / "47+ entries" while `before-measurement.txt` says 48
  UUID spans and my green runs logged 49; the red file is a summary, not raw output. Consider noting that the counts
  are paraphrased.
- DESIGN.md:861-867 could also say the text steps up to `--app-text` on hover (as the CSS comment does), for
  completeness.
