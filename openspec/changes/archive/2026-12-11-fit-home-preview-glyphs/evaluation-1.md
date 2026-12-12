## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `cd6ac1c23de144b52cc644618d6efe3b5864f71b` against base `9d832e1b78c4778400920566f6b2b88469d37f66`
(resolved live with resolve-review-base.sh). Commits: 608198398 (red guard), 186c134a7 (single-class fix), cd6ac1c23
(per-axis refinement, design.md D5).

### Phase 1: Spec Review — FAIL

- AC 1 (390 px: every glyph inside its block, hidden or scaled, design.md says which): PASS. Hide-when-too-small (D1),
  per-axis thresholds (D5). Measured by me in the running app (below).
- AC 2 (desktop sizes unchanged): PASS on the reading in D2/D5. The glyph is never resized (16 px everywhere), and the
  1280 px preview is byte-identical before and after (my own run, below). The 1101-1215 px band where a wide-y glyph on
  a 2-row block is hidden while fitting by under 0.2 px is disclosed in D2/D5 and must be disclosed in the PR.
- AC 3 (running app, both themes, 390 and 1280, red first): PASS. Red is committed first (608198398) and I reproduced
  it independently (below).
- specs/home-page/spec.md: matches the implementation (per-axis 9.5 / 11 px rule; both scenarios hold in my run).
- Tasks: all ticked and implemented.
- Scope: sizing only. `IconThumbnail.tsx` adds modifier classes and exports `TYPE_ICONS` for the pin test; glyph
  selection is untouched, so the HEL-2082 split holds.
- CONSTRAINTS in workflow-state.md: empty. Driver constraints followed in this review.
- **Issue: planning artifacts do not match the final behaviour.** `proposal.md` still describes the superseded
  single-class design:
  - `proposal.md:10`: "11 px for the four wide-ink glyphs, in both dimensions". Final behaviour: the 11 px applies per
    axis, only on the axis where the glyph's ink is 1..23. ScrollText is wide-x only and is drawn on a 9.97 px-tall
    3-row block.
  - `proposal.md:14`: "wide glyphs up to about 1215 px (1230)". Per D5 this band now applies only to wide-y glyphs
    (Sparkles, FileText, ClipboardList). ScrollText follows the narrow band.
  - `evidence/red-before-fix.txt:27-29` and `evidence/green-after-fix.txt` describe the single-class cycle ("the spec
    still hides it there (11 px threshold in both dimensions"; "3-row left ... no glyph drawn (wide-ink ScrollText)").
    That is no longer true of the spec or the code, and neither file says it has been superseded.
- `openspec validate --strict` reports ten tasks.md warnings ("Task 2.1 is under group 1 ..."), because the
  "### Tests" / "### Frontend" / "### Per-axis refinement" headings are not numbered `## N.` groups. Non-strict
  validation and `npm run check:openspec` pass. Fixing this is cheap and is listed with the CRs.

### Phase 2: Code Review — FAIL (one dead-code item; all gates green)

Gates, run by me in WORKTREE_PATH after `nice -n 19 npm ci`:
- `npm run lint`: pass (0 warnings).
- `npm run format:check`: pass.
- `npm run typecheck`: pass.
- `npm test` (3 workers): root 130 suites / 1339 tests and frontend 1171 suites / 11952 tests, all passed.
- `npm --prefix frontend run build`: pass.
- No backend files changed, so no sbt run.

Review:
- CONTRIBUTING file size: every touched file is at or under 255 lines (spec 229, glance.css 255 from 230,
  IconThumbnail.tsx 100, IconThumbnail.test.tsx 126, HomePage.css.test.ts 141). Nothing passes ~400.
- DESIGN mechanical rules: no new colours, spacing or type values. 9.5px and 11px are container-query thresholds,
  which cannot take `var()`. The CSS comment derives both from ICON_SIZE.md, the ink bands and `--thumb-inset`. Glyph
  size stays on `ICON_SIZE.md`.
- Ink bands, checked independently: I rendered the 12 drawn glyphs from the installed lucide-react 1.86.0 to static
  SVG and read their geometry.
  - Narrow on both axes: Table, ChartColumn, LayoutGrid, ChartGantt and Image are 3..21, so ink is 2..22. Hash is x
    4..20 / y 3..21. AlignLeft is y 5..19. Minus is 5..19 / 12.
  - ScrollText: centreline x 2..22, ink 1..23 (wide-x). Centreline y 3..21 including the arc, ink 2..22 (narrow).
  - Sparkles: the star, the circle at (4,20) r2, the 20,2..6 line and the 18..22,4 line put the centreline at 2..22 on
    both axes, so it is wide-x and wide-y.
  - FileText and ClipboardList: x 4..20 (narrow), y 2..22, so ink 1..23 (wide-y).
  - This matches `WIDE_X_GLYPHS` / `WIDE_Y_GLYPHS` and evidence/ink-bands-lucide-1.86.0.txt.
- Mechanism: a named `container: home-iblock / size` on the fill. The fill's size comes from `inset` against its
  positioned parent, so containment does not change its box. The three `@container` rules are minimal and correct.
- Tests:
  - The jest pin fails when a new glyph is unclassified.
  - The CSS-text pin locks all three thresholds and forbids scaling on `.home-thumb__icon`.
  - The e2e guard measures stroke-inclusive ink and is fast: 4 tests in 14.0 s.
- **Dead code:** `e2e/hel2080-home-glyph-fit.spec.ts:205-211` defines `find(rows, side, glyph?)`. The `glyph`
  parameter is never passed, so its `b.glyph === glyph || b.glyph === null` clause is unreachable. `find` is called
  only once (line 225), and that call duplicates `mTwoMarkdown` (line 213).
- Comment nit (non-blocking): `IconThumbnail.tsx` says "(the rest span 2..22)". Several glyphs are narrower: Minus,
  AlignLeft's y axis, Hash's x axis. "2..22 or less" would be exact.

### Phase 3: UI Review — PASS

Servers: started by me with start-servers.sh on 7512/10419 against lane DB helio_hel2080 (DATABASE_URL in the same
command), stopped with stop-servers.sh (STOPPED ports=7512,10419). The worktree is clean at the reviewed HEAD.

Red evidence reproduced independently:
- I temporarily checked out main's `IconThumbnail.tsx` and `HomePage.glance.css`, ran the guard, then restored both
  with `git checkout HEAD --` (git status clean afterwards).
- Result: 2 failed (390 light and dark: "2-row left block (fill 70.50 x 5.31): ink top", expected >= 192.99, received
  190.99), 2 passed (1280).
- Old-code measurements at 390:
  - 2-row ScrollText spills 2.01 px top and bottom.
  - 3-row insight (Sparkles) spills 0.35 px top and bottom. The executor's evidence did not state this second spill.
  - 3-row metric and markdown are 0.32 px inside.
- Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2080/evidence/.concertino/scratch/HEL-2080/eval1/before/measure-390-light.json`.

Guard on the fixed code: 4/4 passed in 14.0 s.

1280 desktop unchanged, compared by content (cmp, not mtime):
- before/after `measure-1280-{light,dark}.json`: identical.
- before/after `preview-1280-{light,dark}.png`: byte-identical.
- Refs: `.../eval1/before/preview-1280-light.png`, `.../eval1/after/preview-1280-light.png`,
  `.../eval1/before/preview-1280-dark.png`, `.../eval1/after/preview-1280-dark.png`, under
  `/home/matt/Development/helio/.concertino/runs/HEL-2080/evidence/.concertino/scratch/HEL-2080/eval1/`.

Existing home e2e specs (all 13 `e2e/*home*.spec.ts`, 2 workers): 176 passed, 0 failed, 0 flaky (10.8 min).

Shared MCP browser:
- It was on about:blank with no dialog. I used only port 7512 and left it on about:blank.
- My own seed added a 4-row text panel (FileText, wide-y) to the D4 shape: 6 blocks, within the cap of 6.
- 390 light and 390 dark (dark by real reload):
  - 2-row markdown: hidden.
  - 3-row metric: drawn, 16 px, 0.32 px margins.
  - 3-row markdown (ScrollText, wide-x only): drawn, 16 px, 0.32 px.
  - 3-row insight: hidden.
  - 4-row text (wide-y, fill 14.63): drawn, 1.98 px.
  - 8-row table: drawn, 11.96 px.
- 1280 dark and light: all six drawn at 16 px. Smallest margin 1.33 px (2-row ScrollText, fill 124 x 12).
- Breakpoint sweep: smallest margins 7.83 px at 1100, 0.32 px at 1150 (2-row ScrollText drawn at fill 9.97, as D5
  intends) and 3.9 px at 768. No drawn glyph spills at any width.
- Console: 0 errors, 0 warnings.
- Screenshot refs: `.../eval1/mcp-390-light.png`, `.../eval1/mcp-390-dark.png`, `.../eval1/mcp-1280-light.png`
  (same durable directory).
- I deleted my throwaway user by exact id with buildUserDeleteSql (count 0 afterwards).
- Accessibility: the glyphs are decorative (`aria-hidden="true"`), and hiding them changes no accessible name.

### Overall: FAIL

### Change Requests
1. `openspec/changes/fit-home-preview-glyphs/proposal.md:9-14`: rewrite "What Changes" to match the final behaviour.
   It should say 9.5 px fill on both axes for every glyph, plus 11 px only on the axis where the glyph's ink spans
   1..23: width for ScrollText and Sparkles, height for Sparkles, FileText and ClipboardList. The desktop margin band up
   to about 1215 px (1230) applies only to the wide-y glyphs on 2-row blocks, and ScrollText follows the narrow band.
   Remove "the four wide-ink glyphs, in both dimensions".
2. `evidence/red-before-fix.txt:27-29` and `evidence/green-after-fix.txt`: add a one-line "superseded by design.md
   D5; see per-axis-red-then-green.txt" header or note to each. Their single-class statements ("11 px threshold in both
   dimensions", "3-row left ... no glyph drawn") contradict the shipped spec. Optionally, add the 0.35 px insight-block
   spill on the old code to the red evidence.
3. `e2e/hel2080-home-glyph-fit.spec.ts:205-211,225`: delete the `find` helper. Its `glyph` parameter is never passed.
   Replace line 225 with an assertion on `mTwoMarkdown.glyph` (or drop it, since the loop at line 226 already asserts
   every block keeps its glyph).
4. `tasks.md`: number the three `###` sub-headings as `## 2. Tests`, `## 3. Frontend` and `## 4. Per-axis refinement`
   (or renumber the tasks) so `openspec validate --strict` reports no group warnings.

### Non-blocking Suggestions
- `IconThumbnail.tsx` comment: "the rest span 2..22" should be "2..22 or less".
- The jest pin checks that the per-axis sets are consistent with the test's own lists, not with lucide's geometry, so a
  lucide upgrade that moves a glyph's ink would not fail jest; only the e2e covers the seeded glyphs. Consider a short
  comment naming ink-bands-lucide-1.86.0.txt as what to re-run on a lucide bump.
- The PR body must disclose the desktop margin band (wide-y glyphs on 2-row blocks hidden at about 1101-1215 px,
  1230 with a scrollbar, while fitting by under 0.2 px), as D2/D5 promise.
