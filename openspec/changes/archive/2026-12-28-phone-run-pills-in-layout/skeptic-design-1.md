## Skeptic Report — design gate (round 1, skeptic-design-1.md)

### What I verified (with evidence)

I read the artifacts against the live tree at c0708b141, then ran a scratch Playwright probe on the lane's own servers (7740/10647, database
`helio_hel2308`). The probe measured today's page and the same page with D1's CSS injected (`.mobile-actions` static, `flex: none`, padding
4/12/8; `.mobile-body` bottom padding 12px). `/sample` was answered by the test; no billed source was read. Servers are stopped, the three
throwaway users were deleted, and the tree is unchanged apart from this report.

- Log: `/home/matt/Development/helio/.concertino/runs/HEL-2308/evidence/.concertino/scratch/HEL-2308/skeptic-design/probe.log`
- Screenshots in the same folder: `today-Preview-667.png`, `fixed-Preview-667.png`. Probe source: `.concertino/scratch/HEL-2308/skeptic-design/probe.spec.ts`.

"Overlaps" counts (scroll position, pill) pairs, in 4px scroll steps, where the visible part of the last "Read a sample" button meets a pill's 44px
hit area. The source name is the hel2288 spec's long one.

| Tab, size | Today: overlaps | Today: body height | D1: overlaps | D1: body height | D1: positions with the button fully visible |
| --- | --- | --- | --- | --- | --- |
| Preview 390x844 | 50 | 492 | 0 | 440 | 8 |
| Preview 320x568 | 56 | 186 | 0 | 134 | 8 |
| Preview 667x375 | 44 | 76 | 0 | **24** | **0** |
| Steps 390x844 | 0 | 492 | 0 | 440 | 22 |
| Steps 320x568 | 10 | 186 | 0 | 134 | 16 |
| Steps 667x375 | 50 | 76 | 0 | **24** | **0** |

- Root cause (pills positioned over the scroller) is confirmed, and D1 removes every overlap. The direction is right for ordinary phones.
- HEL-1582 AC1 fit at 375x812 still passes under D1 (Output bottom 689.8, bar top 692: 2.2px left).
- 320px as the smallest width is supported by DESIGN.md section 12.
- D4: `read.ts:104` and `outputs.ts:338` are the only two texts that name BigQuery alone as an example of billed per read.
- The spec delta keeps every obligation of the base requirement.

### Stated selection criterion

"This meets "in any scroll position where it can be tapped" by construction: whatever part of the button is not clipped lies above the bar."
Together with: "the body must still scroll and show a full "Read a sample" button there" (320x568 and 667x375).

### Verdict: REFUTE

### Change Requests

1. **D1 fails the design's own condition at 667x375.** D1 says the body "must still scroll and show a full 'Read a sample' button there". Measured on
   a billed pipeline: the body is 24px high, and a 44 to 55px button is never fully visible on either tab. Nothing in the list is usable. The bar
   also overflows the page by 8px (bar bottom 315, page bottom and nav top 307), which breaks the delta's "the action bar SHALL end above the
   navigation's top edge". The 46px "wasn't updated automatically" strip (`SpineStatusStrip`), shown throughout the probe's billed pipeline, is part
   of the cause; the plan does not mention it. Task 3.3 would find this only after implementation, and the Risks text says only "reported".
   Decide now what happens on short screens, with an acceptance signal (minimum body height, or a full button visible, and bar bottom <= nav top)
   and a task. Options to weigh: put the status strip inside the scroller on phones (about 70px of body at 667x375, and more list at 320x568); or
   below a stated height let the page column scroll with a minimum body height. If you instead rule landscape phones out of scope, say so with the
   reason, remove the "must" from D1, and still do not make them worse than today (76px). Include the draft state, where the bar is about 32px
   taller, at 320x568.

2. **D2's claim about the remaining guard is false after D1, and that existing test will go red.** D2 deletes two jest checks because the clearance
   test in `e2e/hel1582-mobile-pipeline-fit-and-touch-fit-and-sheet.spec.ts` "has its own mutation". That mutation is
   `.mobile-body { padding-bottom: 0 }` followed by `expect(assertClear()).rejects.toThrow()`. Under D1 I measured last button bottom 683.8 and bar
   top 692: the 8px condition still holds, so `assertClear` does not throw and the test fails. Plan the replacement: a mutation that still breaks
   clearance (for example the bar made absolute again with no body padding), shown to go red. Add it to tasks.md, and correct that test's comment
   "The bar's ResizeObserver may grow the body's padding".

3. **D3 names one button; the Preview tab has two.** On the phone Preview tab "Read a sample" is in the "Rows after step" region and again in the
   Output section below it (`LiveOutputSampleOffer`; visible in the 390 probe screenshot). The hel2288 test's `button` locator is scoped to the
   region. The Steps tab's source card also has the offer (`SpineSourceCard.tsx:116`; measured), so D3's "If the Steps tab's source card also
   shows the offer" is settled: it does. State that the walk covers every "Read a sample" button on Preview and on Steps, with the non-vacuous checks
   applied to each.

4. **D2's removal list is incomplete.** `scripts/check-tokens.mjs:119` allowlists `--pipeline-mobile-actions-h` and names
   `MobilePipelineActions.tsx` as the file that sets it. Left in place, nothing fails, and the token check would accept a dangling reference to the
   removed property. Add its removal to D2 and task 2.2.

### Non-blocking notes

- AC1 fit keeps only 2.2px of margin at 375x812. The spec is already on the run list; do not raise the top padding above 4px without re-measuring.
- Stale comments to include in task 2.1: `MobilePipelineActions.tsx` header, the `PipelineMobile.layout.css` header, the draft-slot and HEL-1661
  "pending" comments in `PipelineMobile.rows.css`, and the "floating action bar" wording in the hel1582 and hel1685 specs.
- The hard clip above the pills looks acceptable at 390 and 320 in dark. I did not look at light; the final gate must.
- Run hel1685 as planned: it needs menu centres to pass under the bar, and the bar no longer has a z-index. I did not run it under D1.
