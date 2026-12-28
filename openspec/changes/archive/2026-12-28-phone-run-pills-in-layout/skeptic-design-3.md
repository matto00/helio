## Skeptic Report — design gate (round 3, skeptic-design-3.md)

### What I verified (with evidence)

I read the artifacts against the live tree at c0708b141 and rendered D1 + D5 + D6 in the running app (7740/10647, database `helio_hel2308`): D1's
CSS, the strip as first child of `.mobile-body`, and the bar as `row wrap / flex-end / center` with an 8px gap and no slot margin. The draft was a
real one. `/sample` was answered by the test; no billed source was read. Servers are stopped, the throwaway user is gone (0 rows), and the tree
is unchanged apart from this report.

Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2308/evidence/.concertino/scratch/HEL-2308/skeptic-design-3/`
(`probe.log`, `light-Preview-667.png`, `D156-draft-Preview-667.png`, `light-Preview-390.png`, `D156-draft-Steps-320.png`).

"Full" = scroll positions (2px steps) where each "Read a sample" button is fully visible (Steps has 1, Preview has 2).

| Size, state | Body height | Bar height | Full, Steps | Full, Preview | Bar bottom / nav top |
| --- | --- | --- | --- | --- | --- |
| 390x844 | 531 | 52 | 45 | 76, 15 | 776 / 776 |
| 320x568 | 255 | 52 | 93 | 92, 16 | 500 / 500 |
| 667x375 | 62 | 52 | 4 | 3, 9 | 307 / 307 |
| 390x844 draft | 499 | 84 | 61 | 92, 15 | 776 / 776 |
| 320x568 draft | 223 | 84 | 77 | 76, 15 | 500 / 500 |
| 667x375 draft | **62** | **52** | **4** | **3, 9** | 307 / 307 |

- D6's arithmetic is right: at 667 the chip (x 241 to 405) and the pills (413 to 655) share one line and the bar stays 52px. At 320, 375, 390 and
  430 it wraps, chip above pills, right-aligned.
- Overlaps: 0 in every row. The page column does not overflow in any row. The acceptance after D6 holds in all six states.
- The hel1582 enlarged slot still grows the bar at 375 (84 to 108px), as D6 requires.
- D3 stays failable after the fix: at 320x568 at least one button per tab still reaches the pills' level (Steps 24, Preview 114 and 114).
- I looked at 390 and 667 in light and at 320 and 667 in dark, all with a draft. The clip line and the chip beside the pills look consistent.
- The delta and tasks 2.4, 2.5 and 3.3 match D5 and D6. No placeholders. Each acceptance criterion has a task (1.3 and 3.1; 3.3; 2.6).

### Stated selection criterion

"This meets "in any scroll position where it can be tapped" by construction: whatever part of the button is not clipped lies above the bar."
Together with: "every "Read a sample" button is fully visible at some scroll position, no pill hit area meets a visible part of one, and the bar's
bottom is at or above the nav's top" (390x844, 320x568 and 667x375, each with and without a draft).

### Prior change requests

- skeptic-design-1.md #1: "D1 fails the design's own condition at 667x375. ... Decide now what happens on short screens, with an acceptance signal
  (minimum body height, or a full button visible, and bar bottom <= nav top) and a task." — RESOLVED (D5, D6, tasks 2.4, 2.5, 3.3; measured above)
- skeptic-design-1.md #1: "Include the draft state, where the bar is about 32px taller, at 320x568." — RESOLVED (acceptance after D6; 223px)
- skeptic-design-1.md #1: "If you instead rule landscape phones out of scope, say so with the reason, remove the "must" from D1, and still do not make
  them worse than today (76px)." — RESOLVED. It no longer applies: landscape is in scope and its acceptance is met in both states.
- skeptic-design-1.md #2: "D2's claim about the remaining guard is false after D1, and that existing test will go red. ... Plan the replacement: a mutation
  that still breaks clearance ... shown to go red. Add it to tasks.md, and correct that test's comment" — RESOLVED (D2, task 2.2)
- skeptic-design-1.md #3: "State that the walk covers every "Read a sample" button on Preview and on Steps, with the non-vacuous checks applied to each."
  — RESOLVED (D3)
- skeptic-design-1.md #4: "`scripts/check-tokens.mjs:119` allowlists `--pipeline-mobile-actions-h` ... Add its removal to D2 and task 2.2." — RESOLVED
  (D2, task 2.2)
- skeptic-design-2.md #1: "D5's reason for exempting 667x375 with a draft is false, and the state regresses for every pipeline. ... Either adopt this (or an
  equal remedy), extend the "fully visible" acceptance to 667x375 with a draft, and adjust D5, task 2.1 and the delta's "slot above the pills" wording; or
  keep the exemption with the true statement" — RESOLVED by the first route: D6, task 2.5 (a new task in place of a change to 2.1), the acceptance after D6, and the delta's "on their line where
  the width allows and above them otherwise". The false statement is gone from D5. Body 62px measured, not 30.

### Criterion drift

Refinement. "By construction" is unchanged. The full-visibility condition is stricter: the exemption for 667x375 with a draft is removed.

### Verdict: CONFIRM

### Non-blocking notes

- One narrow state still breaks "bar ends above the navigation". `PipelineDraftNotices` (for example "This pipeline changed since you started editing")
  is another fixed row in the column. With my stand-in for that notice (its real classes and text, injected into the page) at 667x375 with a draft, the body
  is at its 24px of padding, the column overflows by 16px, and the pills (bottom 315) go 8px behind the nav (top 307). The pills stay mostly tappable
  and the list is about as unusable there today. It is landscape plus a draft plus a short-lived error, so I do not block on it. Look at it in task 3.3 and state it in the PR; do not
  claim the bar clears the nav in every state.
- 62px at 667x375 leaves 7px over the 55px button. Do not add height to the bar or to the strip.
- At 667x375 the status strip fills the whole body until the user scrolls. It is accepted by D5, but the PR should say it.
- The delta leaves the spec's older wording ("measured clearance" in the Purpose, "floating action bar" in the Steps requirement). Correct it if the format allows.
