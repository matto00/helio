## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 9d832e1b78c4778400920566f6b2b88469d37f66 (planning artifacts are uncommitted in the change dir).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/home-glyph-thin-blocks/HEL-2080`.
- I read ticket.md, proposal.md, design.md, tasks.md and specs/home-page/spec.md, plus the driver constraints file.
- The code facts the design cites are accurate:
  - `IconThumbnail.tsx` draws each `.home-iblock` positioned in percent, with a `.home-iblock__fill` child and `size={ICON_SIZE.md}`.
  - `HomePage.glance.css` sets the fill to `position:absolute; inset: var(--thumb-inset)` with display:flex and centring. `--thumb-inset` is `calc(var(--space-1) / 2)`, which is 2 px.
  - `.home-thumb` (`HomePage.opening.css:314`) has `aspect-ratio: 16 / 7` and `overflow:hidden`.
  - `iconBlocks.ts` has `PREVIEW_MAX_ROWS = 14`, `ICON_MIN_ROWS = 2` and `ICON_MIN_WIDTH_SHARE = 0.25`.
  - `iconSize.ts` defines `ICON_SIZE = {sm:14, md:16, lg:20}`, described as "one consistent scale".
- D1 (hide, not scale) is sound. It is consistent with the fixed icon scale and with the existing "only blocks big enough" rule. Rejecting clipping is right. Rejecting a viewport media query is right, because card width does not equal viewport width.
- D2's mechanism is sound. The fill's size comes from `inset` against its absolutely positioned `.home-iblock` parent, never from its content, so `container-type: size` cannot collapse or change its box. The glyph is a descendant of the fill, so an `@container` rule can reach it. The codebase already uses container queries (`PanelContent.compact.css`, `OutputViewerControlBar.css`, named container `panel-card`).
- **Card width math, computed from the CSS:**
  - At 1280 px, Home has no context list. `contextListSectionFor` returns null for the "other" picker, so the shell is `--rail-width: 56px` plus the content column.
  - Content width: 1280 − 56 = 1224. Subtract `.home-page` padding of 2 × `--space-6` (24 px) to get 1176.
  - `.home-shelf` has 4 columns and 3 gaps of `--space-4` (16 px): (1176 − 48) / 4 = 282 px per card.
  - Subtract card padding of 2 × `--space-3` (12 px) and the 2 × 1 px border: the thumb is 256 px wide.
  - At 16:7 the thumb is 112 px tall.
  - A preview with the full 14 rows has 8 px rows. A 2-row block is 16 px and its fill is 16 − 2 × 2 = **12 px, which is under the 16 px glyph**.
  - In general, a 2-row block's fill is at least 16 px only when the preview shows 11 rows or fewer (224 / rows − 4 ≥ 16).
  - A classic scrollbar (about 15 px) shrinks the thumb to about 252 × 110, which makes this slightly worse.
- **At 390 px**, using the 768 breakpoint padding of 2 × 12 px and the 1100 breakpoint's 2 columns: the card is 175 px, the thumb is 149 × 65 px and a row is about 4.7 px.
  - A 2-row block's fill is about 5.3 px, a 3-row block's about 10 px and a 4-row block's about 14.6 px.
  - So only blocks of 5 or more rows keep a glyph.

### Verdict: REFUTE

The rule and the mechanism are right. But the design leaves the one load-bearing outcome, what happens on desktop, to be "discovered" during execution, and the CSS already determines it. As written (threshold = fill ≥ 16 px), the container query hides the glyph on every eligible 2-row block at 1280 px whenever the preview shows 12–14 rows. That covers every dashboard 14 or more rows tall, which is most of them. This is a visible desktop change.

The ticket's AC "Desktop sizes are unchanged" can be read two ways:
- (a) the glyph size stays 16 px, which hiding satisfies;
- (b) the desktop preview renders as it does today, which this design violates.

The design's Risks entry turns this into a mid-execution escalation. That is a deferred decision that blocks implementation, and it belongs at this gate.

### Change Requests

1. **design.md, Risks, first bullet:** replace the contingent "the executor measures 1280 first; if any desktop glyph would be hidden … raise" with the computed geometry above, and decide the outcome now. Either:
   - (a) keep the fill threshold and state plainly that 2-row blocks in 12–14-row previews lose their glyph at 1280 px. Then the orchestrator must get a ruling, **before execution**, that "Desktop sizes are unchanged" means the glyph size (reading (a) above). Or:
   - (b) choose a different threshold or reference and show by the same arithmetic that 1280 px rendering is unchanged.
   - Note on (b): measuring against the block slot instead of the fill (block ≥ 16 px) only just preserves 1280 with no scrollbar (16 ≥ 16) and fails with a classic scrollbar (about 15.8 px). If (b) is chosen, the design must give a margin argument, not an exact-equality one. Also note that today's 1280 glyphs already overhang the soft fill by 2 px on each side. Keeping them means keeping that overhang, which (b) must justify against the spec's "inside its block's fill" wording.
2. **specs/home-page/spec.md, scenario "Desktop previews unchanged":** make it match the decision in item 1. As written it says 1280 glyphs lie within their fill, which by the math forces 2-row glyphs to disappear at 1280. That contradicts proposal.md's "desktop previews … render exactly as before" for any dashboard that has a 2-row eligible block. Either state that 1280 2-row blocks in a full 14-row preview show no glyph, or change the reference so the scenario holds.
3. **design.md, D1 or Context:** state the expected 390 px outcome (for a full 14-row preview, only blocks of 5 or more rows keep a glyph). This lets the red/green evidence in tasks 1.1/3.1 be checked against a prediction rather than read after the fact, and lets the owner judge whether a phone preview with almost no glyphs is acceptable.
4. **tasks.md 1.2/3.2:** the seeded dashboard must include an eligible 2-row block (width share ≥ 0.25) in a preview of 12 or more rows. Without one, the 1280 before/after comparison cannot reveal the desktop change identified above, and would pass vacuously.

### Non-blocking notes

- Name the container (for example `container: home-iblock / size`) to match the codebase convention (`panel-card`), so a future ancestor container cannot capture the unnamed query.
- `tasks.md` has an empty "Standing Constraints" heading. Either fill it or drop it.
- `HomePage.css.test.ts` exists. A small jest CSS-text guard that the 16 px threshold equals `ICON_SIZE.md` would make the D2 coupling failable, not just commented. This is optional, since the Playwright guard is the real proof.
