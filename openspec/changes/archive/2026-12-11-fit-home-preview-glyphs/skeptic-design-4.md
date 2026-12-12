## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD 9d832e1b78c4778400920566f6b2b88469d37f66. The planning artifacts are uncommitted in the change dir.

### What I verified (with evidence)

- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=bug/home-glyph-thin-blocks/HEL-2080`.
- **Inputs read:** driver-constraints.md, ticket.md, proposal.md, design.md, tasks.md, specs/home-page/spec.md, and
  skeptic-design-1/2/3.md.
- **Code read:** `frontend/src/features/home/ui/IconThumbnail.tsx`, `utils/outputKindGlyphs.ts`, `utils/iconBlocks.ts`,
  `ui/HomePage.glance.css:180-221`, `ui/HomePage.timeline.css:276-310`, `ui/HomePage.opening.css` (shelf and page rules),
  `panels/ui/grid/story/storedGroups.ts:61-64`, `storyGroups.ts:84-130`, `storyPrefs.ts:13-19`,
  `lucide-react/dist/esm/icons/scroll-text.mjs`, `playwright.config.ts:195-215`.

**The `data-glyph` claim is correct.** `IconThumbnail.tsx` sets `data-glyph={kind ?? block.type}`. A markdown Output has
kind `"markdown"` and draws `OUTPUT_KIND_GLYPHS.markdown = ScrollText` (wide ink). A markdown panel has type `"markdown"`
and draws `TYPE_ICONS.markdown = AlignLeft` (narrow ink). Both render `data-glyph="markdown"`, so that attribute cannot
key the ink class. A modifier class is needed. It is sizing metadata and leaves glyph selection alone, so the HEL-2082
split holds.

**Prior change requests:**
- **Round 1, CRs 1-4:** confirmed addressed in rounds 2 and 3. They stay addressed: the 1280 reasoning, the
  spec-scenario match, the 390 prediction, and the seed of a full 14-row preview with a 2-row block.
- **Round 2, CRs 1-3:**
  - CR1 (the desktop band) is now disclosed per class.
  - CR2 (ink figures and stroke-inclusive measurement) is addressed: Context lists 14.67 px against 13.33 px ink, and D4
    defines `getBBox` through the screen CTM plus 0.67 px.
  - CR3 (exactly 14 rows) is addressed.
- **Round 3, CR1:** addressed by option (a), two thresholds. These follow from it:
  - D1's 390 prediction now draws a narrow glyph on the 3-row block.
  - The spec scenario names each block's glyph class.
  - Tasks 1.1 and 2.1 assert per-block visibility.
  - The jest pin covers both values.
  - Planner Notes self-approve on "own ink overruns, or is within a stated margin", no longer on "they spill today".
- **Round 3, non-blocking notes:** both taken. The seed says "markdown Output (ScrollText), not a markdown panel", and
  there is one glyph of each class on blocks whose visibility depends on class.

**Arithmetic, recomputed.** For the 4-column shelf, thumb = (W − 152) / 4 − 26 and 2-row fill = thumb / 16 − 4.

| Width | Thumb | 2-row slot | 2-row fill | Note |
|------:|------:|-----------:|-----------:|------|
| 1101 | 211.25 | 13.20 | 9.20 | |
| 1109.3 | 213.33 | 13.33 | 9.33 | Narrow ink fits exactly |
| **1120** | **216** | **13.50** | **9.50** | Narrow threshold |
| 1194.7 | 234.67 | 14.67 | 10.67 | Wide ink fits exactly |
| 1216 | 240 | 15.00 | 11.00 | Wide threshold (1231 with a 15 px scrollbar) |
| 1280 | 256 | 16.00 | 12.00 | 11.77 with a scrollbar; at least 11, so unchanged |

At 390 (2 columns, 12 px padding, 16 px gap) the card is 175 and the thumb is 149 × 65.2, so a row is 4.66 px:

| Block | Fill | Narrow glyph (9.5) | Wide glyph (11) |
|-------|-----:|--------------------|-----------------|
| 2-row | 5.31 | hidden | hidden |
| 3-row | 9.97 | drawn (slot 13.97 vs ink 13.33) | hidden |
| 4-row | 14.6 | drawn | drawn |

These match D1, the spec scenario and the "390 outcomes". At 1280 a 3-row fill is 20 px, so "every block keeps its
glyph at 1280" holds for the seed. The clearances in D2 are right: 0.083 px per side at 9.5 and 0.167 px per side at 11.

**One wrong figure (non-blocking, see notes).** Context says the narrow 9.5 px fill is reached "at about 1112 px". D2 and
the proposal say narrow glyphs "hide only at about 1101-1112 px, where their ink overruns the slot today". By the formula
above, 9.5 px is reached at **1120 px** (about 1135 px with a scrollbar). Narrow ink overruns only up to **1109.3 px**.
So narrow glyphs are hidden across 1101-1120 px, and in the 1109-1120 band they fit today with under 0.08 px clearance.
That band is the same kind of margin band the design already discloses and self-approves for the wide class (1195-1230).
The decision is unchanged and the 1280 AC is untouched. It is a misstatement of a band of about 11 px, not a false
premise that drives the decision, as it was in round 3.

**Seed feasibility against `iconBlocks.ts`:**
- **Icon cap.** The seed has 4 eligible blocks. `ICON_CAP` is 6, and only more than 6 triggers `ICON_KEEP`, so no glyph
  is dropped.
- **Eligibility.** A block needs `w/columns ≥ 0.25` (with at least 12 columns, w ≥ 3) and h ≥ 2. Four w = 3 columns in a
  12-column lg layout fit, for example 2-row A, 3-row B, 3-row C and a 14-row D.
- **Story merge.** `computeStoryGroups` merges only adjacent panels whose normalized titles are the same and
  non-default. Distinct titles avoid any merge. The design's "adjust the seed and record why" hedge covers it.
- **Preview height.** A dashboard of exactly 14 rows avoids the `--cut` fade. A taller one adds the bottom mask, which is
  harmless to the geometry.

**Mechanism and DESIGN.md fit:**
- The named `home-iblock / size` container sits on an inset-sized absolute fill. Containment cannot change its box.
  Named containers have precedent in the codebase (`panel-card`, `panel-grid-guide`).
- Hiding instead of scaling keeps the one icon scale in `iconSize.ts`.
- The rule extends the existing "icon only on blocks big enough" rule. It adds no new tokens and no new visual
  vocabulary.
- Light and dark parity is unaffected, since the rule only toggles visibility.

**`__iconData` claim:** verified. lucide-react 1.75.0's ESM icon module exports `__iconData`
(`export { __iconData, ScrollText as default }`). The jest pin's "derive where importable, else hard-coded with a reason"
fallback is acceptable either way, because both pin the set over `TYPE_ICONS` and `OUTPUT_KIND_GLYPHS`.

### Verdict: CONFIRM

Every numbered change request from rounds 1-3 is addressed in substance. The two-threshold design is sound:
- A glyph hides only where its own ink overruns its slot, or sits within a disclosed sub-0.2 px margin of overrunning.
- 1280 px and wider are unchanged, with a margin of about 0.8 px.
- The 390 outcome is predicted and assertable.
- The modifier-class keying is necessary, for the `data-glyph` collision verified above.

### Non-blocking notes

1. **Correct the narrow band during execution.** In design.md Context and D2, and in proposal.md "What Changes", change
   "about 1112 px" to **about 1120 px (about 1135 px with a scrollbar)**. Also state that narrow glyphs overrun today only
   below about 1109 px, and that 1109-1120 px is a margin band like the wide class's. The PR disclosure must carry the
   corrected figures. The final-gate skeptic should check this.
2. **390 assumes no classic scrollbar.** Headless Playwright hides scrollbars by default, and phones use overlay
   scrollbars. In a headed shared MCP browser, a 15 px classic scrollbar at 390 drops the 3-row fill to about 9.27 px,
   which hides the narrow glyph. Red or green evidence captured there could then contradict D1 for that reason alone.
   Record the measured fill alongside any screenshot.
3. **The 3:1 reference in D1 is loose.** DESIGN.md's 3:1 glyph floor is a contrast rule for the nav bar, not a legibility
   rule for size. D1's legibility argument stands without it, so it is fine to drop or soften that reference.
