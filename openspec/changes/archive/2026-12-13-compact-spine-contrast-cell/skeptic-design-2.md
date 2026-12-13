## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 46ddf154f4ecba1d2628dc8e3ee5536164bf8e95. The planning artifacts are untracked in the change dir.

### What I verified (with evidence)
- Spawn guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/compact-spine-contrast-cell/HEL-2110`.
- I read ticket.md, proposal.md, design.md, tasks.md, specs/state-surface-contrast-guard/spec.md, the round-1 report
  (skeptic-design-1.md) and the live spec `openspec/specs/state-surface-contrast-guard/spec.md`.
- **Round-1 CR1 (wrong width signal) is resolved.** D1 and D3(a) now measure the content box (`clientWidth` minus
  computed horizontal padding) and use a direct compact signal: `.spine-row__select` computed `display === "grid"`.
  I checked the CSS. `PipelineSpine.rowMenu.css:122-129` sets `.spine-row__select { display: grid }` inside
  `@container spine-column (max-width: 226px)`. Outside that block, `PipelineSpine.layout.css:227-230` sets
  `display: flex`. The selected-row rules (rowMenu.css:145-151) change only `grid-template-columns`, and
  `display: contents` (:154) applies to `.spine-row__text`, not to the select. So the signal holds for any row,
  selected or not. It is a sound discriminator.
- **Round-1 CR2 (three-column layout) is resolved.** The design now names `[data-live-layout="column"]` with the
  `clamp(220px, 28cqi, 340px)` track (PipelineSpineLayout.css:131-134) and `THREE_COLUMN_MIN_WIDTH = 960` measured on
  `.spine-body` (useThreeColumnLayout.ts:5,17). It also requires stepping from 769 to 1440 px, recording
  `data-live-layout`, and keeping a margin from the switch. Both facts match the source.
- **Round-1 CR3 (proposal/spec contradiction) is resolved.** The delta now has an ADDED requirement and a MODIFIED
  "The guard measures the redesign's narrow layouts". I compared the MODIFIED block against the live spec
  (lines 91-129). It restates the whole requirement. The only changes are the added compact-spine width and route
  clause, and all five existing scenarios are carried over unchanged. The proposal's Capabilities section now
  matches the delta.
- **Round-1 non-blocking notes are folded in.** D2's 1100 alternative, and its knock-on effects on D4 and tasks
  2.1/3.3, are spelled out. Task 3.4 now names the `compactSpine` flag.
- **The red premise still holds.** The HEL-2099 hunk is at rowMenu.css:225-232, inside the compact block. The hovered
  unselected row's menu backing is `--app-surface-raised` (:215-217), so reverting the hunk gives raised on raised.
  The guard compares a hover against its hovered ancestors (live spec ~:181), so the expected reading is 1.00.
  D3(b) plus the D5 red run cover the risk that the trigger is never stamped.
- **Existing machinery matches the design's description.** The support file is 216 lines. It has `NARROW_WIDTHS`,
  `narrowWidths()`, and the "Refresh sample" M1 assertion at :171-179 that D3(b) mirrors. The part files are
  1100-768 (weight 161) and 390 (weight 99) in `e2e/shard-weights.tsv`.
- **The ticket ACs are all covered.** The cell in both themes is D2/D3 and task 2.1. Red and green are D5 and tasks
  2.2/3.1. Runtime and shard weight are D4 and task 3.3. The driver notes are respected: `gotoAndAwaitAppBoot`, a
  measured width with margins, a revert of only the hunk with nothing committed, the median weight stated, and
  HEL-2112 excluded.
- **No placeholders or contradictions.** Every task has a verification signal.

### Verdict: CONFIRM

### Non-blocking notes
- tasks.md has an empty "## Standing Constraints" heading. Either fill it with the lane constraints or drop it.
- D3(b) leaves open how a missing unselected row gets fixed ("e.g. seed a second step, or a dedicated view"). That is
  acceptable because the red run decides. If the executor seeds a second step, it should confirm that /api request
  volume stays well under 120 per 60 s.
