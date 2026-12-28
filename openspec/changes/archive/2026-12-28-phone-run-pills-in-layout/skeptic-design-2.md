## Skeptic Report — design gate (round 2, skeptic-design-2.md)

### What I verified (with evidence)

I read the artifacts against the live tree at c0708b141 and measured D1 + D5 in the running app (7740/10647, database `helio_hel2308`). The probe
measured today's page, then injected D1's CSS and moved `.spine-strip` to be the first child of `.mobile-body` with no side padding of its own.
The draft was a real one (limit step edited in the sheet). `/sample` was answered by the test; no billed source was read. Servers are stopped, the
throwaway user is deleted (0 rows left), and the tree is unchanged apart from this report.

Evidence folder: `/home/matt/Development/helio/.concertino/runs/HEL-2308/evidence/.concertino/scratch/HEL-2308/skeptic-design-2/`
(`probe.log`, `D1+D5-draft-Preview-667.png`, `today-draft-Preview-667.png`, `D1+D5-draft-Steps-320.png`).

Body height, and scroll positions (2px steps) where a "Read a sample" button is fully visible (Steps: 1 button; Preview: 2 buttons):

| Size, state | Today: body | D1+D5: body | Full, Steps | Full, Preview | Bar bottom / nav top |
| --- | --- | --- | --- | --- | --- |
| 390x844 | 492 | 531 | 45 | 76, 15 | 776 / 776 |
| 320x568 | 186 | 255 | 93 | 92, 16 | 500 / 500 |
| 667x375 | 76 | 62 | 4 | 3, 9 | 307 / 307 |
| 390x844 draft | 492 | 499 | 61 | 92, 15 | 776 / 776 |
| 320x568 draft | 186 | 223 | 77 | 76, 15 | 500 / 500 |
| 667x375 draft | 108 | **30** | **0** | **0, 0** | 307 / 307 |

- Overlaps under D1+D5: 0 in every row. Today: 20 to 114 at 320x568 and at 667x375 on both tabs, 100 at 390x844 on Preview.
- D3 is sound: at 320x568, 1 button on Steps and 2 on Preview, each reaches the pills' level, each is fully visible somewhere, and each overlaps today
  (so the check will be red first on both tabs).
- D5's acceptance numbers hold everywhere it demands a fully visible button.
- D2: `git grep` finds no reader of the height property outside the files D2, task 2.1 and task 2.3 name. D4 unchanged and correct.
- The strip at the top of the body looks right at 390 and 320 in dark. Light was not looked at.

### Stated selection criterion

"This meets "in any scroll position where it can be tapped" by construction: whatever part of the button is not clipped lies above the bar."
Together with D5: "every "Read a sample" button is fully visible at some scroll position, and the bar's bottom is at or above the nav's top"
(667x375 with a draft exempted).

### Prior change requests

- skeptic-design-1.md #1: "D1 fails the design's own condition at 667x375. ... Decide now what happens on short screens, with an acceptance signal
  (minimum body height, or a full button visible, and bar bottom <= nav top) and a task." — RESOLVED (D5, tasks 2.4 and 3.3; measured above)
- skeptic-design-1.md #1: "Include the draft state, where the bar is about 32px taller, at 320x568." — RESOLVED (D5 acceptance; 223px measured)
- skeptic-design-1.md #1: "If you instead rule landscape phones out of scope, say so with the reason, remove the "must" from D1, and still do not make
  them worse than today (76px)." — UNRESOLVED for 667x375 with a draft. D5 exempts that state on the ground that "this is not worse". Measured, it is
  worse; see change request 1.
- skeptic-design-1.md #2: "D2's claim about the remaining guard is false after D1, and that existing test will go red. ... Plan the replacement: a mutation
  that still breaks clearance ... shown to go red. Add it to tasks.md, and correct that test's comment" — RESOLVED (D2, task 2.2)
- skeptic-design-1.md #3: "State that the walk covers every "Read a sample" button on Preview and on Steps, with the non-vacuous checks applied to each."
  — RESOLVED (D3; the level check is per tab, not per button, which is enough)
- skeptic-design-1.md #4: "`scripts/check-tokens.mjs:119` allowlists `--pipeline-mobile-actions-h` ... Add its removal to D2 and task 2.2." — RESOLVED
  (D2, task 2.2)

### Criterion drift

Refinement. "By construction" is unchanged. D1's "must show a full button" at the short sizes became D5's explicit list of sizes, with one state exempted.
The reason for the exemption is what fails below.

### Verdict: REFUTE

### Change Requests

1. **D5's reason for exempting 667x375 with a draft is false, and the state regresses for every pipeline.** D5 says "Today the pills there cover the whole
   height of the 76px body, so this is not worse", and "the body is about 38px".
   - Measured: the body falls from 108px to 30px (today's page column overflows a little with a draft, hence 108). The pills cover the height but
     not the width: they span x 413 to 655 of 667. Today the user sees and can tap the step chooser and the left 60% of the list; after the change
     there is a 30px slit (compare `today-draft-Preview-667.png` with `D1+D5-draft-Preview-667.png`).
   - It is not limited to billed pipelines. Once the strip is in the scroller, the free height is the same for any pipeline, so an ordinary draft on a
     landscape phone, reachable today with no flag, gets the same 30px.
   - It does not need a redesign. The draft pill (164px) and the two pills (242px) plus an 8px gap are 414px, and the bar's inner width is 643px at 667.
     If the bar lays them out as a wrapping, end-aligned row (`flex-flow: row wrap; justify-content: flex-end; align-items: center`, gap instead
     of the slot's bottom margin), they share one line at 667 and still wrap to two at 390 and 320 (366 and 296px inner). By arithmetic the bar
     stays 52px and the body 62px, which is the no-draft row above, where every button is fully visible. Check the wrapped order (slot above the
     pills) and that the hel1582 clearance test's enlarged slot still makes the bar taller at 375.

   Either adopt this (or an equal remedy), extend the "fully visible" acceptance to 667x375 with a draft, and adjust D5, task 2.1 and the delta's
   "slot above the pills" wording; or keep the exemption with the true statement: body 108px to 30px, on all pipelines, list barely usable, and why
   that is accepted. The second route is a visible regression, so the driver must be told in those words.

### Non-blocking notes

- Correct D5's estimates to the measured values: 62px at 667x375 (not about 70), 255px at 320x568.
- 62px at 667x375 leaves 7px over the 55px button. Do not add height to the bar. A phone browser that shows its own toolbar in landscape has less
  than 375px; report what you see there in task 3.3.
- The strip needs a bottom gap to the tab content; its own CSS has none (`padding: var(--space-2) var(--space-4) 0`). I used 12px.
- The delta leaves older wording in place: the spec's Purpose ("floating run pills with measured clearance") and "above the floating action bar" in the
  Steps requirement. Correct them if the delta format allows.
