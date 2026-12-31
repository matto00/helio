## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 37eb84ab50e8be93d94681fea15e845e9ad264a0 plus the staged planning artifacts.

### What I verified (with evidence)

I read the ticket, proposal, design, tasks, spec delta, `PipelineMobileLayout.tsx`, `PipelineMobile.layout.css`, `PipelineMobile.rows.css`,
`PipelineDraftNotices.tsx/.css`, `MobilePipelineHeader.tsx`, `ActionsMenu.tsx`, the scroller inventory with its guard test, the current capability
spec and the browser specs that use this page. I also wrote and ran my own probe (`.concertino/scratch/HEL-2310/skeptic/skeptic.spec.ts`, output
`design-r1-run.txt`, 1 test passed). It applies the D1/D2 CSS and wrapper to the running page.

- **Fault and cause are real.** Own run, 667x375, draft and stale notice: pills end at 315, navigation starts at 307, list 24px high, no step row
  whole at any position. The fixed heights in D1's arithmetic match the measured boxes.
- **The approach meets both criteria.** Same page with the wrapper and CSS: pills end at 299 with the navigation at 307, scroll area 199px, both step
  rows whole between the notice and the bar at 47 of the scroll positions each, no sideways overflow.
- **Upright phones.** I compared the 12 upright notice-state box files (`before` against `proto`) with `cmp`: all identical, 718 to 775 elements each.
  Control: the 667x375 pair differs. Idle and draft states were not prototyped; task 3.2 covers them on the final code.
- **Without the notice.** From the recorded runs: 568x320 idle and draft already have 9px hidden pills and no reachable row, so the media block, which
  does not depend on the notice, improves that case. 844x390 gets the desktop layout, which this change does not touch.
- **Stacking.** Only one notice renders at a time, so sticky notices cannot pile up. The header menu's trigger has `z-index: 4`, above the notice's 3, but
  the header is always above the notice in the flow and has left the area before the notice sticks. The body has `isolation: isolate`. The menu panel is
  portalled to `<body>`, so the new `isolation` does not trap it: seen open over the run buttons in `menu.png`.
- **Scroller inventory (D4).** The guard's key is file plus selector, and it accepts an overflow declared inside a media block when `position: relative` is
  declared for the same selector. The entry as planned passes; the `.mobile-body` entry stays valid.
- **Existing browser code that scrolls `.mobile-body`** (`hel2288`, `hel1582`, `hel1685`) runs at upright sizes only, as the design says.
- **Scope.** No control or notice is hidden, moved in order or reworded at rest, the run buttons are not touched, and none of HEL-2258's files is in the
  impact list. Every acceptance criterion has a task.
- **Look.** Dark and light, default position and scrolled: the opaque notice over the list reads correctly (`proto/notice-667x375-Steps-scrolled.png`,
  `skeptic/err-light-667-1.png`).

### Stated selection criterion

"**Goals:** the acceptance criteria at 667x375; not worse without the notice and at other sideways phone sizes." Alternatives are rejected for not gaining
enough height ("A step row is 60px; the list needs about 56px more."), for bringing back "the fault HEL-2308 removed", or for being "an owner question".

### Verdict: CONFIRM

### Non-blocking notes

1. **The spec sentence is wider than the design can deliver.** "every step row and every 'Read a sample' button SHALL be fully visible at some scroll
   position" is said for any notice. Measured with a long refused-undo message in the notice (that server message names every blocking alert rule without a
   cap): about 200px of notice at 667x375, or about 145px at 568x320, leaves 0 positions with a whole row, and the part of a notice taller than the area
   can never be scrolled into view (`skeptic/err-light-568-6.png`). It is no worse than today, and the notice's button stayed reachable in all six
   cases I tried, so dismissing it is the way out. Narrow the sentence to what is true, for example "with the 'This pipeline changed' notice", or say the notice is
   sticky only while it leaves room. Do this before the spec delta is archived, and add the limit to the design's risks.
2. The existing requirement "Floating run pills with clearance" says the tab body ends at the action bar's top edge. In the new mode the scroll area does.
   The new requirement overrides it clearly enough, but a half sentence there ("or, on a phone held sideways, the page's scroll area") avoids two
   statements that disagree.
3. The new browser test needs an `@layout` label (`check:test-rules`); D5 does not say so.
4. `PipelineMobile.layout.css` is at 380 lines. With the new block it will be near or over 400, where the lane rules ask for a split in this change.
5. In task 1.1 the row assertion must subtract the notice's height. The planning probe's `targets` counts used only the scroller's top plus a hit test;
   D5's wording ("between the notice's bottom and the button bar's top") is the right one.
