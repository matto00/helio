## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: 2dc623207a625b8da7cc5eb13473169a186642f4 (code last changed in 0912d9bc0). Base: c0708b141.

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC1 (no part of "Read a sample" under a floating button): met. My own probe hit-tested a grid of points over the visible part of every
  offer with `elementFromPoint`, at 7px scroll steps, on Steps / Preview / Runs, at 390x844, 320x568 and 667x375, idle, with a draft, and
  with a draft plus conflict notice: 0 points taken by a pill or by anything else. Each offer is fully visible at some position in every
  idle and draft state. The bar ends at the nav's top in every state except the one described in Phase 3.
  A real click 2px above the body's bottom edge on a cut-off offer at 320 asked for the sample, and no run request was seen.
- AC2 (a test fails on overlap): met, see Phase 2.
- AC3 (tool texts): met. No third text in `helio-mcp/src` or its README names BigQuery as the example of a billed kind.
- Standing constraints: C1 red output is committed in 4f976519f, before the implementation 0912d9bc0. C2: no flag in a committed
  file; my runs used the lane backend's environment and a routed `/sample`. C3: the test took 8.4 s before and 5 to 7 s now; no new e2e file.
- Task 3.2 names the e2e specs in design.md's risks; the executor's batch left out `hel1661-viewer-run-controls`. I ran it: 2 passed.
- Task 2.1 is ticked with one listed file missed (suggestion 1).

### Phase 2: Code Review — PASS
Gates, read from the runner's logs for code key 5601be3f (one run per code version): lint 0, format 0, frontend build 0, type checks 0,
e2e types 0, tokens 0, `npm test` 142 root suites and 1424 frontend suites passed, 26 affected e2e files 137 passed / 8 skipped.
`helio-mcp test` exit 1 is "Missing script", not a failing test: the root jest run holds the helio-mcp tests. No backend file changed.

- **Can the e2e check fail for the right reason?** Yes. Red on the old page with 114 (Preview) and 10 (Steps) overlaps, and with 106 and 12
  after the bar is made absolute again; the message is the overlap assertion itself. Hiding a pill or the offers turns the count
  assertions red, so it cannot pass on nothing. `atPillLevel > 0` shows that an offer did cross the pills' height.
- **Every button?** Three places render the button inside the tab body: the rows region and the Output section (Preview, 2) and the
  source card (Steps, 1). All are counted and walked.
- **Cheaper test?** No. jsdom has no layout, and the hel1582 clearance test measures only the end of the scroll, which was right on main while
  this bug existed. Extending the existing 390px test, in one theme and at one extra size, is the cheapest one that catches it.
- **The two removed jest checks** tested a custom property that no longer exists. Their fault (the last item not clearing a bar that grows) is
  held by "AC3: scrolled to the end the last item clears the pills" in `e2e/hel1582-mobile-pipeline-fit-and-touch-fit-and-sheet.spec.ts`,
  which enlarges the draft slot, and by `e2e/hel1631-draft-mode-burst-discard-save.spec.ts` with a real draft. The replaced mutation is pinned
  to its assertion's message. The PR text must name both.
- CSS uses tokens only; the dead plumbing and its allowlist entry are gone; the strip has one instance and stays mounted.

### Phase 3: UI Review — PASS
Looked at the running app in both themes at all three sizes, idle, draft, conflict notice and viewer (viewer: no bar, body reaches the nav).
Idle, draft and viewer states have no layout breakage and no horizontal overflow. The only console errors were one 401 and one 404 for
resources, no exceptions; I did not trace which requests they were.

**Draft plus conflict notice at 667x375.** Confirmed: body 24px, bar 16px past the page's end, so the pills lose their last 8 of 40px behind the
nav (16 of 20 sampled points still hit). It is not clearly worse than main. On main the page overflows by 92 to 94px, so only 14 to 16px of the
108px body is above the nav, and the pills cover "Run to update" and part of the Runs tab; now nothing is covered and 24px of the body show.
"Reload the saved pipeline", the action this state asks for, is fully tappable (14 of 14). The state needs a phone on its side,
a draft and a conflicting edit, and Reload ends it. The spec delta's scenario promises the three-size acceptance for a draft without a
notice, and that holds. No small remedy is worth adding here: moving the notice into the scrolling body would let a refused save go unseen
when the list is scrolled down, and removing the body's padding only trades list height for pill height. At 320x568 with the
notice the body keeps 125px and every offer can still be seen whole.

Images and numbers: `/home/matt/Development/helio/.concertino/scratch/HEL-2308/evaluator/` (`probe.log`, `m390.png`, `m320.png`, `m667.png`).

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
1. Stale "floating" wording. `e2e/hel1582-mobile-pipeline-fit-and-touch-touch-floor-and-states.spec.ts:18` is one of the hel1582 specs task 2.1
   lists and still says "the floating run pills". The same phrase is in the header comment of the `PipelineDetailPage.*.test.tsx` files and in
   the test title at `PipelineDetailPage.spine.header.test.tsx:152`. Wording only; fix at least the first in this PR.
2. Live specs still say "floating action bar" (`openspec/specs/pipeline-detail-mobile-layout/spec.md:47`) and "floating run pills"
   (`openspec/specs/pipeline-detail-spine-layout/spec.md:45`). Nothing false is promised there; correct at archive if cheap.
3. For the PR text: a fully visible offer can still stop 5px above a pill (3px above its hit area) at some scroll positions. That meets the
   criterion and is far better than an overlap, but it is not a wide safety gap.
4. For the PR text: the owner asked in HEL-1582 for floating pills; the pills look the same, but content no longer shows beside them.
