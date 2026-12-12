## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `f561f99902c652cc9e1673c1005d7049b323dc32`. Base `9d832e1b78c4778400920566f6b2b88469d37f66` was resolved
live with resolve-review-base.sh. The new commit is f561f9990, on top of cycle 1's cd6ac1c23. Since cd6ac1c23 the only
frontend change is the doc comment in `IconThumbnail.tsx`; no CSS, logic or test-assertion change.

### Phase 1: Spec Review — PASS

The cycle 1 change requests are resolved:
1. `proposal.md` now states the per-axis rule: 9.5 px on both axes for every glyph, plus 11 px only on the wide axis.
   It names which glyph is wide on which axis. The desktop band is split correctly: narrow glyphs and ScrollText at
   about 1101-1120 px, and wide-y glyphs on 2-row blocks up to about 1215 px. Impact now says "per-axis". This matches
   design.md D5 and specs/home-page/spec.md.
2. `evidence/red-before-fix.txt` and `evidence/green-after-fix.txt` now carry SUPERSEDED-by-D5 notes. The 0.35 px
   insight spill on the old code is recorded in red-before-fix.txt and per-axis-red-then-green.txt.
3. `tasks.md` headings are now `## 2.` / `## 3.` / `## 4.`. `openspec validate fit-home-preview-glyphs --strict`
   reports "valid", and `npm run check:openspec` is clean.

The tickets ACs, task status and scope (sizing only, HEL-2082 split intact) are as in cycle 1.

### Phase 2: Code Review — PASS

- CR 3 is resolved: the dead `find` helper is removed from `e2e/hel2080-home-glyph-fit.spec.ts`. The 1280 branch now
  asserts `mTwoMarkdown.glyph`.
- The two comment suggestions from cycle 1 are applied in `IconThumbnail.tsx`: "2..22 or less", and a note to re-run
  the ink-band measurement on a lucide bump.
- Gates, run by me in WORKTREE_PATH:
  - `npm run lint` (0 warnings), `npm run format:check` and `npm run typecheck` pass.
  - The home jest suites pass: 20 suites, 136 tests. The full suite passed in cycle 1, and since then only a comment
    changed in frontend code.
  - `npm --prefix frontend run build` passes.

### Phase 3: UI Review — PASS

- I started servers with start-servers.sh on 7512/10419 against lane DB helio_hel2080, with DATABASE_URL in the same
  command, then stopped them (STOPPED ports=7512,10419). The worktree is clean.
- I ran `e2e/hel2080-home-glyph-fit.spec.ts` and `e2e/hel2048-home-output-kind-glyph.spec.ts` with 2 workers: 8/8
  passed. That covers 390 and 1280 in light and dark, with stroke-inclusive ink inside each block and every glyph at
  16 px.
- No CSS or rendering code changed since cycle 1, so these cycle 1 results still hold:
  - the red reproduction on main's code;
  - byte-identical 1280 previews before and after;
  - the browser sweep at 390, 768, 1100, 1150 and 1280;
  - zero console errors.

### Overall: PASS

### Non-blocking Suggestions
- The PR body must disclose the 1101-1215 px band (1230 with a scrollbar) where wide-y glyphs on 2-row blocks are hidden
  even though they fit by under 0.2 px (design.md D2/D5).
