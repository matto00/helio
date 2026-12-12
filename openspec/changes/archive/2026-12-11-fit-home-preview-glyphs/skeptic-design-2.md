## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 9d832e1b78c4778400920566f6b2b88469d37f66. The planning artifacts are uncommitted in the change dir.

### What I verified (with evidence)

- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=bug/home-glyph-thin-blocks/HEL-2080`.
- **Inputs read:** I read the driver constraints, ticket.md, skeptic-design-1.md, proposal.md, design.md, tasks.md and specs/home-page/spec.md.
- **Code read:** I read the code under `frontend/src/features/home/`:
  - `IconThumbnail.tsx`
  - `utils/iconBlocks.ts`
  - `utils/outputKindGlyphs.ts`
  - `ui/HomePage.glance.css:180-221`
  - `ui/HomePage.opening.css:6-12, 209-232, 314-320`
  - `ui/HomePage.timeline.css:278-293`
- **Glyph source:** I read the actual lucide-react 1.75.0 icon nodes in `frontend/node_modules/lucide-react/dist/esm/icons/*.mjs` for all 12 glyphs used: Table, Hash, ChartColumn, LayoutGrid, ChartGantt, ScrollText, Sparkles, FileText, AlignLeft, Image, Minus and ClipboardList.

**Round-1 change requests:**
1. **Addressed.** D2 now decides reading (b). It uses an 11 px fill threshold with a margin argument, not an exact-equality one, and it justifies the existing overhang of the fill.
2. **Addressed.** The spec scenario now matches: the 2-row block keeps its glyph at 1280 and the reference is the block, not the fill.
3. **Addressed.** D1 states the 390 outcome: 2-row and 3-row blocks hide, 4-row and taller keep their glyph.
4. **Partly addressed.** The seed now has an eligible 2-row block, but only in a preview of 12 or more rows. See CR 3.
- The round-1 non-blocking notes were also taken up: the container is named, the empty heading is gone, and a jest pin was added.

**Threshold arithmetic, recomputed from the CSS:**

- **Formula.** For a 4-column shelf, the 2-row fill in a 14-row preview is:
  - thumb = (W − 56 − 48 − 48) / 4 − 26
  - h = thumb × 7/16
  - fill = h / 7 − 4
- **At 1280:**
  - Without a scrollbar: thumb 256, h 112, fill 12.0 px.
  - With a 15 px scrollbar: thumb 252.25, h 110.4, fill 11.77 px.
  - Both are at least 11, so the "1280 unchanged" claim holds at 1280 itself.
- **At 390:** 2 columns and 12 px padding give a card of 175, a thumb of 149, h 65.2 and rows of about 4.66 px.
  - Fills: 2-row 5.3, 3-row 9.97, 4-row 14.6 px. This matches D1.
- **Fill vs. slot:** the fill is the slot minus 2 × 2 px, so a fill of at least 11 means a slot of at least 15.

**Lucide ink-band claim: wrong for 4 of the 12 glyphs.**

- **Stroke width.** Lucide strokes are 2 units wide on the 24-unit grid. At 16 px that is 1.33 px, so the ink reaches 1 unit past each path's centreline.
- **Glyphs whose centrelines stay inside 3..21.** Their ink stays inside 2..22, which is 13.33 px at 16 px:
  - Table
  - ChartColumn
  - LayoutGrid
  - ChartGantt
  - Image
  - Hash
  - AlignLeft and Minus, which are narrower still
- **Glyphs whose centrelines reach 2 or 22.** Their ink spans 1..23, which is **14.67 px**:
  - ScrollText (markdown Output): `a2 2 0 1 0-4 0` reaches x=2, and `a2 2 0 0 0 2-2` reaches x=22.
  - Sparkles (insight): the star tips reach about 2 and 22, `M20 2`, `M22 4`, and the circle at cx 4, r 2.
  - FileText (text), vertically: `M6 22`, `v5` from `y=2`.
  - ClipboardList (form), vertically: the rect `y: "2"` and `H6 ... 2 2 0 0 1-2-2` to y=22.
- **The threshold still holds.** A slot of at least 15 px holds ink of 14.67 px with 0.17 px of clearance, not the 0.85 px design.md states.
- **The 1280 overhang is larger than stated.** For these four glyphs the ink overhangs a 12 px fill by 1.33 px per side, not 0.7 px. It still stays inside the 16 px slot.

### Verdict: REFUTE

The mechanism (named size container on the fill) and the 11 px threshold are sound, and the threshold does hold for every glyph. Three defects remain.

The first is the same class of defect round 1 refuted: the design claims reading (b), "desktop unchanged, so no owner ruling is needed". That claim is only true at 1280. A desktop band just below 1280 changes.

### Change Requests

1. **design.md D2 and Goals, proposal.md "What Changes": disclose the desktop band that changes, and decide it.**
   - The 4-column shelf runs from 1101 px up (`HomePage.timeline.css:278`).
   - By the formula above, the 2-row fill of a 14-row preview is under 11 px for every viewport from **1101 to about 1215 px**, or to about 1230 px with a classic scrollbar. At 1101 the fill is about 9.2 px.
   - In that band, every eligible 2-row block of a full preview loses its glyph. That includes common laptop and tablet-landscape widths such as 1152, 1180 and 1200.
   - So "desktop previews ... render exactly as before" (proposal) and reading (b) "no owner ruling is needed" (D2) are false for desktop in general. Only the 1280 sample is unchanged.
   - Defensible resolution: today those glyphs' ink (13.33 to 14.67 px) already meets or overruns their 13.2 to 15 px slots, so they spill today, by the ticket's own definition. Hiding them is the fix applied consistently.
   - State this band, state that it changes and why, and rewrite the "desktop unchanged" claims to "unchanged wherever today's glyph fits its slot (at 1280 and wider)". Or route it to the orchestrator for an AC ruling. Do not leave the blanket claim standing.
2. **design.md Context and D2: correct the ink figures, and define the guard's "ink box" so it includes the stroke.**
   - Replace the claim that every lucide glyph "draws its strokes inside the 2..22 band" with the measured fact: ScrollText, Sparkles, FileText and ClipboardList ink spans 1..23 (14.67 px at 16 px). Fix the 0.85 px clearance to 0.17 px and the 0.7 px desktop overhang to up to 1.33 px.
   - D4 and tasks 2.1 measure "the SVG's rendered path bounds". `getBBox()`, and Chromium's `getBoundingClientRect()` on SVG shapes, return the geometry (fill) box without the stroke. The guard would then under-measure ink by about 0.67 px per side and pass on overruns of that size.
   - Specify the measurement: the union of the path geometry boxes, expanded by half the rendered stroke width (strokeWidth × 16/24 / 2 ≈ 0.67 px). Or assert against the SVG's own 16 px box inset by 1/24 of the size.
   - Require the seed to include at least one 1..23 glyph, for example a markdown or insight Output or a text panel, on the smallest drawn block. Without it the tightest case is never exercised.
3. **tasks.md 1.1 and design.md D4: seed a preview of exactly 14 rows (a dashboard of at least 14 rows), not "at least 12".**
   - With a 12-row preview at 390, the 3-row fill is 65.2 × 3/12 − 4 ≈ 12.3 px, so the 3-row glyph is drawn.
   - That contradicts the spec scenario "Thin story block on a phone" (a 14-row preview where the 3-row block shows no glyph) and D1's prediction.
   - It also makes the 1280 check weaker: a 2-row fill at 12 rows is 14.7 px against 12 px at 14 rows.
   - Two implementers could seed differently and write opposite 3-row assertions.

### Non-blocking notes

- At 390, the 3-row fill (9.97 px) sits only about 1 px under the threshold. A phone wider than about 420 px with 2 columns would show 3-row glyphs. That is fine and consistent, but worth one line in D1 so the evidence is not misread.
- Container query support and size containment on an inset-sized fill are sound, as in round 1.
