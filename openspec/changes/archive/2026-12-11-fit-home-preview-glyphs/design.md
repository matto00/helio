## Context

`IconThumbnail.tsx` draws one absolutely positioned `.home-iblock` per block (its "slot"), sized in percent of the
preview, with a `.home-iblock__fill` inset 2 px (`--thumb-inset`) and a lucide glyph at `ICON_SIZE.md` (16 px) centred
in it. `iconBlocks.ts` decides `showIcon` in grid units only (width share >= 0.25, >= 2 rows of the up-to-14-row
preview). The preview is a 16:7 box (`.home-thumb`, `HomePage.opening.css`, `overflow:hidden` at its outer edge only).

Geometry computed from the CSS (design-gate skeptic rounds 1-3; the executor confirms it in the running app). For the
4-column shelf (1101 px and up, `HomePage.timeline.css:278`): thumb = (W - 56 - 48 - 48) / 4 - 26, height = thumb x
7/16, and in a 14-row preview a 2-row fill = height / 7 - 4 (slot = fill + 4).

- 1280 px: thumb 256 x 112, rows 8 px, 2-row slot 16 px, fill 12.0 px (about 11.8 px with a classic 15 px scrollbar).
- 1101 px: 2-row fill about 9.2 px (slot 13.2); it reaches 9.5 px at about 1120 px (1135 with a scrollbar) and 11 px at about 1215 px
  (about 1230 px with a scrollbar).
- 390 px (2 columns): thumb about 149 x 65, rows about 4.66 px. Fills: 2-row 5.3, 3-row 9.97, 4-row 14.6 px.

Ink, measured from lucide-react 1.75.0's icon nodes (strokes 2 of 24 units, 1.33 px at 16 px):
- **Narrow ink (2..22, 13.33 px):** Table, Hash, ChartColumn, LayoutGrid, ChartGantt (Output kinds table, metric,
  chart, collection, timeline), Image, AlignLeft (markdown panel), Minus.
- **Wide ink (1..23, 14.67 px):** ScrollText (markdown Output), Sparkles (insight Output), FileText (text panel),
  ClipboardList (form panel).

Today a narrow glyph fits its 2-row slot from about 1109 px up and a wide one from about 1195 px up. At 390 every 2-row
glyph overruns its 9.3 px slot by 2-2.7 px per side, into the gap and the neighbouring block: the reported spill.

## Goals / Non-Goals

**Goals:** no drawn glyph's ink (stroke included) extends past its block (slot), at any width; glyph size 16 px
wherever drawn; a glyph is hidden only where its own ink would overrun its slot; the 1280 px preview (and anything
wider) renders exactly as today.

**Non-Goals:** changing grid-unit eligibility or the icon cap in `iconBlocks.ts`; which glyph a panel gets (HEL-2082).

## Decisions

### D1. Hide when too small, not scale to fit

Chosen: a block whose rendered fill is below its glyph's threshold (D2), in either dimension, draws no glyph.

Why, against DESIGN.md and the codebase:
- Icons use one fixed scale (`shared/ui/iconSize.ts`, HEL-443: 14/16/20 px, "one consistent scale"). Scaling to fit
  would introduce arbitrary sizes down to a few pixels, outside that scale.
- A lucide glyph is a 2 px-stroke 24-unit drawing; at the 5-9 px a thin phone block allows, its strokes merge into a
  smudge that no longer tells table from metric from chart, which was HEL-2048's point.
- The preview already states "an icon only on the blocks big enough to carry one" (`iconBlocks.ts`, the CSS comment,
  the home-page spec's "icon on large blocks"). Hiding extends that rule from grid units to rendered pixels; no new
  visual vocabulary. The soft fill still shows the layout.

Rejected: scale-to-fit (above); `overflow:hidden` on the fill (a cut-off half glyph reads as a rendering bug); a
phone-only media query hiding all glyphs (too coarse, and card width is not viewport width).

Expected outcome at 390 px for a full 14-row preview: 2-row blocks show no glyph; a 3-row block (fill 9.97) shows a
narrow glyph (slot 13.97 vs ink 13.33) and hides a wide one; 4-row and taller show every glyph. This assumes no classic
scrollbar: a 15 px scrollbar shrinks the 3-row fill to about 9.27 px, which hides the narrow glyph too, so 390 px
evidence records the measured fill alongside each outcome.

### D2. Two thresholds, one per ink class

A glyph is hidden only when its own ink would overrun its slot, with a small margin:
- Narrow ink: fill at least 9.5 px (slot 13.5 vs ink 13.33, about 0.08 px clearance per side).
- Wide ink: fill at least 11 px (slot 15 vs ink 14.67, about 0.17 px clearance per side).

Consequences on desktop, stated per class (glyph size unchanged everywhere):
- 1280 px and wider: every fill that carries a glyph today is at least about 11.8 px, above both thresholds, so the
  preview renders exactly as today (margin about 0.8 px with a scrollbar).
- Narrow glyphs on 2-row blocks hide at about 1101-1120 px (1135 with a scrollbar). Below about 1109 px they overrun
  today; between about 1109 and 1120-1135 px they fit today with under 0.1 px clearance and are hidden by the margin.
- Wide glyphs on 2-row blocks hide at about 1101-1215 px (1230 with a scrollbar). Between about 1101 and 1195 px they
  overrun today; between about 1195 and 1215-1230 px they fit today with under 0.2 px clearance and are hidden by the
  margin. This small band is disclosed in the PR as the cost of a stated margin; it touches only the four wide glyphs.

Reading of the AC "Desktop sizes are unchanged": the glyph is never resized, the ticket itself allows "hidden when the
block is too small", and the 1280 px preview the AC asks to prove is unchanged. With per-class thresholds every desktop
change is a glyph whose own ink overruns (or, in the two disclosed margin bands, sits within 0.2 px of) its slot, so
this is the spill fix applied consistently and is self-approved.

Class tagging: `IconThumbnail.tsx` adds a modifier class `home-thumb__icon--wide` to glyphs in a `WIDE_INK_GLYPHS` set
(ScrollText, Sparkles, FileText, ClipboardList). `data-glyph` cannot key this: it is the Output kind or the panel type,
and `markdown` names both a markdown Output (ScrollText, wide) and a markdown panel (AlignLeft, narrow). Tagging is
sizing metadata only; glyph selection is untouched, so the HEL-2082 split holds. A jest test pins the set: for every
glyph in `TYPE_ICONS` and `OUTPUT_KIND_GLYPHS` it derives the ink class from lucide's exported icon data where
importable (each icon module exports `__iconData`), else asserts the hard-coded set with a comment saying why; a glyph
added later without classification fails it.

Both thresholds are tied to `ICON_SIZE.md` (16 px), the ink bands and `--thumb-inset` (2 px); the CSS comment names
them, and a jest CSS-text test in `HomePage.css.test.ts` pins both values.

### D3. Mechanism: a named CSS size container query on the block fill

`.home-iblock__fill` gets `container: home-iblock / size`. Its size comes from `inset` against its absolutely
positioned parent, never from its content, so size containment cannot change its box. Two rules:
`@container home-iblock (width < 9.5px) or (height < 9.5px)` hides every `.home-thumb__icon`, and
`@container home-iblock (width < 11px) or (height < 11px)` hides `.home-thumb__icon--wide`. Named, to match the
codebase's `panel-card` convention, so no future ancestor container can capture the query.

Rejected: a `ResizeObserver` per block (re-renders on resize, needs layout in tests); passing the card's pixel size
into `buildIconBlocks` (duplicates a CSS outcome in JS and drifts).

### D4. Proof is a Playwright measurement, red first

jsdom does no layout, so the guard is a Playwright spec. It seeds a dashboard at least 14 grid rows tall (so the
preview is exactly 14 rows) with: an eligible 2-row block carrying a wide glyph (a markdown Output, ScrollText; not a
markdown panel, which draws narrow AlignLeft), an eligible 3-row block carrying a narrow glyph (e.g. a metric Output,
Hash), a second eligible 3-row block carrying a wide glyph, and a large block. (If the eligibility cap of 6 icons or the
story merge interferes, the executor adjusts the seed and records why.)

The ink box is measured with the stroke included: the union of the glyph's shape geometry boxes (`getBBox`, mapped to
the page through the SVG's screen CTM) expanded by half the rendered stroke width (0.67 px). `getBBox` and
`getBoundingClientRect` on SVG shapes exclude the stroke. For every drawn `.home-thumb__icon` it asserts that ink box
lies inside its `.home-iblock` box and the SVG is 16 px, at 390 and 1280 px in light and dark. At 390 it asserts the
2-row block and the wide-glyph 3-row block draw no glyph and the narrow-glyph 3-row block does; at 1280 it asserts
every block keeps its glyph (desktop unchanged). It is committed failing against the old CSS before the fix. 1280
screenshots of the same preview before and after are compared.

### D5. Execution-cycle refinement: ink class per axis, measured on the installed lucide 1.86.0

The executor found that the worktree installs lucide-react **1.86.0** (package.json and lockfile); the 1.75.0 figures
above came from the main checkout's stale `node_modules`. Re-read from 1.86.0's `__iconData` (centrelines, ink is
+-1 unit for the stroke):
- ScrollText (markdown Output): x 2..22 (wide), y 3..21 (narrow).
- Sparkles (insight Output): x about 2..22 and y about 2..22 (wide both).
- FileText (text panel), ClipboardList (form panel): x 4..20 (narrow), y 2..22 (wide).
- Table, Hash, ChartColumn, LayoutGrid, ChartGantt, Image, AlignLeft, Minus: narrow both (the executor re-confirms each).

A single per-glyph "wide" class over-hides: a 3-row markdown Output block at 390 px (fill 9.97 x ~70 px) fits its
ScrollText today (red evidence: 0.32 px inside) but D2's single class hid it, contrary to D2's own goal "hidden only
where its own ink would overrun". So the class is per axis, superseding the single class of D2/D3:
- `home-thumb__icon--wide-x` for glyphs whose ink is 1..23 horizontally, `home-thumb__icon--wide-y` vertically.
- Rules: `@container home-iblock (width < 9.5px) or (height < 9.5px)` hides every glyph;
  `@container home-iblock (width < 11px)` hides `--wide-x`; `@container home-iblock (height < 11px)` hides `--wide-y`.
- Thresholds and the AC reading of D2 are unchanged; the disclosed wide-glyph desktop band now applies only to wide-y
  glyphs (Sparkles, FileText, ClipboardList) on 2-row blocks, since 2-row blocks bind on height. ScrollText on a 2-row
  desktop block follows the narrow 9.5 px band.
- 390 px outcome for a 14-row preview: 2-row blocks show no glyph; a 3-row block shows a narrow or wide-x glyph
  (ScrollText included) and hides a wide-y glyph; 4-row and taller show every glyph.
- The jest pin asserts the per-axis classification of every glyph in `TYPE_ICONS`/`OUTPUT_KIND_GLYPHS`; the seed's
  wide 3-row block carries a wide-y glyph (insight Output or text panel) and the markdown Output 3-row block shows its
  glyph.

## Risks / Trade-offs

- [A 1280 layout change or a scrollbar wider than ~15 px shrinks a 1280 fill under 11 px] -> the 1280 assertion that
  every block keeps its glyph fails loudly.
- [Narrow glyphs at ~1109-1135 px and wide glyphs at ~1195-1230 px are hidden while fitting today by under 0.2 px]
  -> disclosed (D2, PR); the cost of a stated margin.
- [A new glyph added unclassified] -> the jest set test fails.
- [Container query support] -> Chromium, Safari 16+, Firefox 110+; an unsupporting browser keeps today's behaviour.

## Planner Notes

- Self-approved: hide-when-too-small (D1); per-class thresholds and the AC reading (D2), on the ground that every
  desktop change is a glyph overrunning (or within 0.2 px of) its own slot; the named container query (D3).
- Kept to sizing; glyph selection in `IconThumbnail.tsx` is left for HEL-2082 (the modifier class is metadata).
