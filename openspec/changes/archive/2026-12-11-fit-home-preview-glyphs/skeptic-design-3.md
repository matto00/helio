## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 9d832e1b78c4778400920566f6b2b88469d37f66. The planning artifacts are uncommitted in the change dir.

### What I verified (with evidence)

- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=bug/home-glyph-thin-blocks/HEL-2080`.
- **Inputs read:** driver-constraints.md, ticket.md, skeptic-design-1.md, skeptic-design-2.md, proposal.md, design.md,
  tasks.md, specs/home-page/spec.md.
- **Code re-read:** `IconThumbnail.tsx` (TYPE_ICONS: markdown panel = AlignLeft, text = FileText, form = ClipboardList),
  `outputKindGlyphs.ts` (markdown Output = ScrollText, insight = Sparkles), `iconBlocks.ts:13-16, 82-98`,
  `HomePage.glance.css:180-221`, `HomePage.opening.css:6-12, 209-232, 314-320`, `HomePage.timeline.css:278-300`.
- **Lucide nodes re-read** (lucide-react 1.75.0, `dist/esm/icons/*.mjs`): Hash lines at y 3..21 / x 4..20, Table rect
  3..21, ChartColumn `M3 3v16 ... h16` (3..21), LayoutGrid rects 3..21, ChartGantt `M3 3v16 ... h16`, Image rect 3..21.
  Round caps and joins, stroke 2 units, so their ink is the 2..22 band = **13.33 px** at 16 px. This matches design.md's
  Context.

**Round-1 change requests:** all four were confirmed addressed in round 2. CR4 (seed a 2-row block in a full preview) is
now fully closed by round-2 CR3's fix below.

**Round-2 change requests:**
1. **Disclosed, but the disclosure is factually wrong** (see the REFUTE below). D2, Goals, proposal "What Changes" and
   Risks now name the 1101 to ~1230 px band and narrow "unchanged" to 1280 and wider. That part is addressed.
2. **Addressed.** Context lists the four 1..23 glyphs, 14.67 px ink, 0.17 px clearance and 1.33 px overhang. D4 defines a
   stroke-inclusive ink box (geometry boxes via `getBBox` mapped through the screen CTM, expanded by 0.67 px), which also
   covers lucide's round caps. The seed puts a 1..23 glyph on the 2-row block.
3. **Addressed.** D4 and tasks 1.1 seed a dashboard at least 14 grid rows tall "(so the preview is exactly 14 rows)".
- Round-2 non-blocking note (3-row glyphs on phones wider than ~420 px) is in D1.

**Geometry re-derived** (4-column shelf, 1101 px and up, `thumb = (W - 152) / 4 - 26`, `h = thumb x 7/16`, 2-row slot
`= h / 7`, fill = slot - 4), no scrollbar:

| Width | 2-row slot | 2-row fill | 2..22 glyph (13.33 px) | 1..23 glyph (14.67 px) |
|------:|-----------:|-----------:|------------------------|------------------------|
| 1101  | 13.2 | 9.2  | overruns 0.07 px/side | overruns 0.73 px/side |
| 1109  | 13.33 | 9.33 | fits exactly         | overruns |
| 1152  | 14.0 | 10.0 | fits, 0.33 px/side    | overruns 0.33 px/side |
| 1195  | 14.67 | 10.67 | fits, 0.67 px/side   | fits exactly |
| 1200  | 14.75 | 10.75 | fits, 0.71 px/side   | fits, 0.04 px/side |
| 1216  | 15.0 | 11.0 | (threshold)           | (threshold) |

Other bands checked: 769-1100 (2 columns, rail): 2-row fill is at least ~14.7 px at 769, so no change. Phone 390:
2-row 5.3, 3-row 9.97, 4-row 14.6 px fills, matching D1.

### Verdict: REFUTE

**Is the self-approved reading of "Desktop sizes are unchanged" defensible?** The *reading* itself is: the AC's literal
words are about size, glyph size is untouched everywhere, and the ticket itself names "hidden when the block is too
small" as an allowed outcome. I would not force an owner ruling on the reading alone.

**The self-approval's stated premise is false, though, and the decision rests on it.** D2 says the band's glyphs "already
meet or overrun their 13.2-15 px slots today, so by the ticket's own definition they spill today; hiding them is the same
fix applied consistently, not a regression." Per the table:

- The 2..22 glyphs (8 of 12: Table, Hash, ChartColumn, LayoutGrid, ChartGantt, Image, AlignLeft, Minus) **fit their
  2-row slot today from ~1109 px up**. The 11 px threshold still hides them up to ~1215 px (~1230 with a scrollbar).
- The 1..23 glyphs fit from ~1195 px up and are hidden to ~1215 px.
- Those 8 are the common ones: table, metric and chart Outputs. A 2-row metric KPI tile is the typical thin block.

So at 1152, 1180 and 1200 px, a 2-row metric or table tile **that does not spill today loses its glyph**. That is a
desktop regression of HEL-2048's feature that the spill fix does not need. It is not "the same fix applied
consistently". A self-approval written on the opposite fact is the same class of defect rounds 1 and 2 refuted.

### Change Requests

1. **design.md D2 ("Desktop band that changes"), Risks bullet 2, proposal.md "What Changes": correct the fact and decide
   on the correct fact.** Replace "already meet or overrun ... spill today" with the per-class truth from the table above.
   Then do one of the following:
   - **(a) Remove the over-hiding by design.** Use a two-class threshold so a glyph hides only when its own ink would
     overrun its slot. For example, keep fill >= 11 px for the 1..23 glyphs and use fill >= 9.5 px for the 2..22 glyphs.
     Both give >= 0.08 px clearance; the 2..22 band then changes only at 1101-~1112 px, where those glyphs really do
     overrun. Keying off the existing `data-glyph` attribute (or a modifier class) is sizing-only, so the HEL-2082 split
     holds. Consequences to state and propagate:
     - At 390 px the 3-row fill (9.97) clears 9.5, so a 2..22 glyph on a 3-row block is **drawn** (slot 13.97 vs ink
       13.33). Update D1's prediction, the "Thin story block on a phone" scenario (it must name which glyph class sits
       on the 3-row block), tasks 1.1/2.1's 3-row assertion, and the jest pin (two values).
     - With this option, the remaining band change (wide glyphs only at 1101-~1195, and narrow glyphs only at
       1101-~1112) is a genuine spill fix, and self-approving it is defensible.
   - **(b) Keep the single 11 px threshold and route it to the owner** through the orchestrator's escalation, stating
     plainly: "at 1109-1215 px, 2-row table/metric/chart glyphs that fit today will disappear, for a single uniform
     rule". This is a product tradeoff, not a spill fix, so it is not the orchestrator's to self-approve.

   Either way, Planner Notes must stop describing the band as self-approved on the "they spill today" ground.

### Non-blocking notes

- D4 and tasks 1.1 say "a markdown Output, an insight Output or a text panel". That is correct, but note that a markdown
  *panel* draws AlignLeft (a narrow 2..22 glyph), not ScrollText. Say "markdown Output (ScrollText)" so a seed with a
  markdown panel is not mistaken for the tightest case.
- Under option (a), the seed should carry one glyph of each class on the blocks whose visibility differs by class. This
  lets the guard prove both thresholds. Suggested placement: a 2..22 glyph on the 3-row block and a 1..23 glyph on the
  2-row block.
- Mechanism (named `home-iblock` size container on the inset-sized fill), D1's hide-not-scale rule, the stroke-inclusive
  measurement and the 1280 margin (fill 11.77-12.0 vs 11) remain sound.
