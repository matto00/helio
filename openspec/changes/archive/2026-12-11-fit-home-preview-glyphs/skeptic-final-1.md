## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD f561f99902c652cc9e1673c1005d7049b323dc32 against a live-resolved base of 9d832e1b78c4778400920566f6b2b88469d37f66
(`resolve-review-base.sh`). I did not modify any code. I made three CSS mutations and one temporary probe spec, and
restored each one. At the end `git status` shows only the evaluator's untracked `evaluation-2.md`.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed READY, branch `bug/home-glyph-thin-blocks/HEL-2080`.
- **The diff is sizing only.** `IconThumbnail.tsx` adds the `WIDE_X_GLYPHS`/`WIDE_Y_GLYPHS` sets, an `inkClasses()`
  className helper, and exports `TYPE_ICONS`. Glyph selection (`TYPE_ICONS`, `OUTPUT_KIND_GLYPHS`, the `data-glyph`
  choice) is unchanged, so HEL-2082 still has clean ground. In `HomePage.glance.css` the diff adds
  `container: home-iblock / size` on `.home-iblock__fill` and three `@container` rules that set `display: none`. No
  glyph is resized. No backend or schema change.
- **Ink bands checked against the installed lucide.** `frontend/node_modules/lucide-react` is 1.86.0, matching
  package.json `^1.86.0`. I read the `__iconData` for sparkles, scroll-text, file-text, clipboard-list, hash and minus
  myself and worked out the centreline extents by hand:
  - ScrollText: x 2..22, y 3..21 (the semicircle arcs).
  - Sparkles: x 2..22 and y about 2..22 (the r=1 arc apex is at about y 1.997).
  - FileText and ClipboardList: x 4..20, y 2..22.
  - Hash: x 4..20, y 3..21.

  Adding the 2-unit stroke, these match `evidence/ink-bands-lucide-1.86.0.txt` and D5 (wide-x: ScrollText and
  Sparkles; wide-y: Sparkles, FileText and ClipboardList). Every glyph's ink is symmetric about 12, so centring it in
  the fill centres it in the slot.
- **Gates, re-run myself:**
  - jest on `IconThumbnail.test.tsx` and `HomePage.css.test.ts`: 18/18 passed.
  - `npm run lint` (0 warnings) and `npm run typecheck`: clean.
  - Prettier check on the 5 changed source files: clean.
  - `openspec validate fit-home-preview-glyphs --strict`: valid.
  - `e2e/hel2080-home-glyph-fit.spec.ts` plus `e2e/hel2048-home-output-kind-glyph.spec.ts`, 2 workers, lane DB
    `helio_hel2080` exported in the same command: 8/8 passed.
  - File lengths: 255, 101 and 222 lines, all under 400.
- **AC1, 390 px in both themes, every glyph inside its block, hide not scale.** The guard's measurement JSON at 390:
  - The 2-row block (fill 70.50 x 5.31) draws no glyph.
  - The 3-row insight block (fill 70.50 x 9.97, wide-y) draws no glyph.
  - The 3-row metric and 3-row markdown (ScrollText, wide-x only) blocks draw their glyphs at 16 px, 0.32 px inside the
    slot top and bottom.
  - The table glyph on the 8-row block is well inside.

  A 4x device-scale probe confirmed `display:none` on the two hidden SVGs, and the drawn ones hit-test to their own
  paths. design.md D1 explains why the glyphs are hidden rather than scaled: the fixed ICON_SIZE scale, and strokes
  turning to smudge at 5-9 px. I looked at upscaled screenshots in light and dark, and they match this.
- **AC2, desktop unchanged.** I swapped `HomePage.glance.css` back to the base version and re-ran the guard's 1280
  cases. The 1280 preview PNGs (light and dark) are **byte-identical** (sha256) to the HEAD run:
  - light: `ede2d7ec…`
  - dark: `4c937be1…`

  This is content evidence and does not rely on mtimes.
- **AC3, red first, and the guard can fail.** I ran three mutations against the running app:
  - (a) Base CSS: the 390 light and dark cases fail with `2-row left block (fill 70.50 x 5.31): ink top`, and the 1280
    cases pass.
  - (b) Wide-y threshold loosened from 11px to 9.9px: the 390 cases fail with `3-row right block ... ink top`, because
    the insight glyph overruns.
  - (c) The wide-x query switched from width to height (the old single-class over-hide): the 390 cases fail with
    `3-row markdown Output (wide-x only): glyph kept`.

  So the guard catches both spill and over-hiding. Every mutation was restored, and the guard was green again afterwards.
- **Disclosed narrow-desktop band, measured in the running app** (no classic scrollbar in headless Chromium). Each line
  gives the 2-row fill height and the result for the 2-row ScrollText:

  | Width (px) | 2-row fill (px) | 2-row ScrollText |
  |---|---|---|
  | 1100 | 25.00 (3-column shelf) | shown |
  | 1101 | 9.20 | hidden |
  | 1119 | 9.48 | hidden |
  | 1122 | 9.53 | shown |
  | 1213 | 10.95 | shown |
  | 1218 | 11.03 | shown |

  The 9.5 px crossing is at about 1120 px and the 11 px crossing (the wide-y threshold) at about 1215 px. This matches
  design.md D2/D5 and proposal.md: narrow glyphs and ScrollText hidden at about 1101-1120 px, wide-y glyphs on 2-row
  blocks up to about 1215 px, with the scrollbar figures (1135/1230) given separately. The disclosure is accurate.
- **Spec delta:** the ADDED requirement and both scenarios match the implemented per-axis rule and the guard's seed.
- **DESIGN.md / CONTRIBUTING.md fit:**
  - No colour, spacing or type literals are added.
  - The two px thresholds are geometric constants derived from `ICON_SIZE.md` and `--thumb-inset`, and the CSS comment
    names that derivation. A container query cannot take `var()`.
  - The container is named, following the `panel-card` convention.
  - The look is the same in light and dark.

### Anomaly I re-ran instead of acting on

My first look at the 390 screenshots showed no ScrollText on the 3-row markdown block, even though an earlier JSON said
it was drawn. The cause: the guard overwrites `e2e-evidence/` on every run, and the last run before I looked was
mutation (c), which hides that glyph on purpose. After a clean re-run the guard's own screenshots and a device-scale
probe both show the glyph. Nothing is wrong with the work.

### Verdict: CONFIRM

### Non-blocking notes
- At 390 px, a drawn glyph on a 3-row block (fill 9.97 px) visibly crosses its tinted pill's edges by about 1.7 px
  into the 2 px inset gap. It is still inside its slot, as the design defines a block. This matches what desktop
  already does (the 2-row ScrollText at 1280 crosses its 12 px pill by 0.67 px, unchanged). If the owner ever wants
  "inside the visible tint", that is a separate ticket and would change desktop.
- The `IconThumbnail.tsx` doc comment cites
  `openspec/changes/fit-home-preview-glyphs/evidence/ink-bands-lucide-1.86.0.txt`. That path moves when the change is
  archived. Consider pointing it at the archive path, or at design.md D5, when archiving.
- The jest pin hard-codes the per-axis sets (D2 allowed this fallback, and the comment explains why). It catches an
  unclassified new glyph but not a lucide bump that moves a glyph's ink. The comment says so.
