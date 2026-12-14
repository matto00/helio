## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD `bd4fff4198f59098fc67044ff08a6b73b879df09`. The change dir is untracked. I read ticket.md,
proposal.md, design.md, tasks.md, specs/dashboard-backgrounds/spec.md, workflow-state.md, skeptic-design-1.md,
skeptic-design-2.md and the driver brief, and checked the revised claims against the code. No servers were started.

### What I verified (with evidence)

**Round-2 CR1 (empty-state region): resolved.**
- `EmptyState.css`: `.ui-empty-state` is a centred flex column (`align-items: center`, `text-align: center`);
  `.ui-empty-state--main` has `justify-content: center`, `min-height: 320px`. The icon, title, description (max-width
  360 px) and CTA are all horizontally centred. At 1280 px a strip 10 px wide at the box's left edge is ink-free before
  and after the fix. D5 also asserts that on `default`.
- The strip runs from top + radius to bottom − radius, so it covers the title's and body's own vertical range. On the
  `to-bottom` worst case it now samples what is behind the text, not a band 100-150 px above it.
- 10 columns by about 300 rows is about 3,000 px, above the stated 2,500 minimum. After the fix the strip is plate
  pixels, so the uniformity assertion (max − min ≤ 2) still proves the fix by construction. Mutation 1 now sees a
  spread of about 80 levels on a 900 px black-to-white `to-bottom`, not the borderline 2.3 levels of the old 8-row band.

**Round-2 CR2 (per-user load): resolved.**
- Cells are now partitioned across users, not repeated. Test A gets `default`, black-to-white and the two strongest
  presets. Test B gets `grain`, `#ff2d6f`, grid-only and colour + grid. Cross-filter is A only, and the banner has 3
  cells. That is at most 4 loads per user.
- On the phone, the pipeline-fed estimate is about 14 setup + 4 PATCH + 4 × 12-13 loads, roughly 70. That is under
  the 90 target and the 120 limit. D5 still says to record the measured count, and that a 429 is a finding.
- The design says the HEL-2093 reset hook is not used.

**Round-2 non-blocking note (grid-only coverage): taken up.**
- The grid cells now apply to the empty state, banner, refresh line and chip row, so removing any one grid branch
  turns a cell red.
- `PanelList.tsx:199` puts `gridStyle` on `.panel-list` whether or not there are panels, and `PanelListEmptyStates` is
  inside it (:323). So the empty board's grid-only cell does carry the selector.
- Muted text on `#ff2d6f` is about 1.8:1 (light) and 1.4:1 (dark), from the token hexes. So the grid-only phone and
  empty-state cells go red on current code by contrast, not only by uniformity.

**Earlier rounds still hold.**
- Round 1:
  - CR1: the phone tests use a pipeline-fed `seedBoard` board and wait for the fact text.
  - CR2: the refresh-line padding override lists both selectors after the plate body. The specificity argument is
    unchanged.
  - CR3: the chip row has a second dashboard with one-letter names, and the active chip is measured against its own
    fill. The refresh-line Range-to-button region is unchanged.
  - CR4: the existing guards are in D5 and task 3.2.
  - CR5: the file split and matrix are given. Desktop is 8 tests and phone 4, about 60-90 s each, with a split by theme
    if a file passes 100 s.
- Round 2: the spec delta's grid-only wording now matches what is asserted.
- The support exports D5 reuses exist:
  - `hel2029-backgrounds.ts`: `seedBoard`, `loginFor`, `openBoard`, `contrast`, `parseCssColor`, `MAX_DELTA`.
  - `hel2103-banner.ts`: `TINT_ALLOWANCE`, `PRESET_CELLS`, `WORST_GRADIENT`, `GRID_ONLY_CELL`, `bannerBand`,
    `patchStats`, `textColors`.
- There is prior art for the empty-board setup: `hel2083-image-readability.spec.ts:121-128` opens an empty dashboard
  and finds `.ui-empty-state`.

**Placeholders and contradictions.** None found that block implementation. One small inconsistency is in the notes
below.

### Verdict: CONFIRM

### Non-blocking notes

- **Refresh-line height reference after partitioning.**
  - D5 says the refresh line's height "equals the default cell's" on the grid-only and colour + grid cells. Under the
    new partition, those two cells are in test B and `default` is in test A, which is a different user and test. So
    test B has no default load to compare against.
  - Pick a reference inside test B. Either compare with the slot's expected height (`calc(var(--text-xs) * 1.6)`,
    resolved through a probe element in the same page), or compare with the `grain`/`#ff2d6f` cells in B, which take
    the (0,2,0) canvas-branch override.
  - Mutation 4 must still go red. The evaluator should check that it does.
- **Task 1.3 sampling on non-vertical presets.**
  - Lilac is `to-right`, Deep sea is `radial`, and Dawn, Meadow and Ember glow are diagonal. On these, the left strip is
    a few levels away from the backdrop at the centred text.
  - The stops are close, so the error is small, but a borderline before-figure (for example 4.4 against 4.5) could
    move.
  - When task 1.3 ranks the presets, also sample next to the title's Range box, or note the drift in `measurements.md`.
- `workflow-state.md` still says `TICKET_TYPE: feature` for a bug ticket. Task 1.3 is the root-cause probe, as rounds 1
  and 2 noted.
