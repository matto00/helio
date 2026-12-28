## Context

`.mobile-actions` is `position: absolute; bottom: var(--space-2); z-index: 2` inside `.pipeline-detail-page--mobile` (a flex column), over
`.mobile-body` (`flex: 1; overflow-y: auto`). HEL-1582 cleared only the END of the scroll, with `padding-bottom` fed by a ResizeObserver
through `--pipeline-mobile-actions-h`. At every other scroll position a body control can lie under a pill. That is the root cause to confirm
by measurement before the fix (task 1). It is one cause for every body control, not only "Read a sample".

Confirmed by measurement on a joined BigQuery source (`evidence/reproduction-today.txt`): at 390x844 the Output section's button, and at
320x568 both Preview buttons, meet a pill's hit area at some scroll position. The joined source has no offer on the Steps tab. Other
controls that pass under a pill (the `underPills` lists there): step rows, "+ Add transformation step", the Output card's open and menu
buttons, "New output", the source card's edit and actions buttons, and "Previewed step"; in the draft state too. The Runs tab of these
pipelines had no control.

The smallest width the repo designs and tests for is 320 px (DESIGN.md section 12, glass nav labels at 320; `e2e/hel1583-mobile-dashboard`).

## Goals / Non-Goals

**Goals:** no painted or tappable part of a pill over any tappable part of a tab-body control, at any scroll position. The pills keep their
place, look, order and states.

**Non-Goals:** other pages' floating controls (report only); the desktop header; which source kinds are billed; turning a flag on; MCP deploy.

## Decisions

**D1. The bar becomes the last flex item of the page column, after the body.** `position: absolute`, `right`, `bottom` and `z-index` go;
`flex: none` and padding `var(--space-1) var(--mobile-gutter) var(--space-2)` replace them. `.mobile-body` keeps `flex: 1; min-height: 0;
overflow-y: auto` and its scroll box now ends at the bar's top edge, so the browser clips and hit-tests body content above the bar. This
meets "in any scroll position where it can be tapped" by construction: whatever part of the button is not clipped lies above the bar.

- 4px top padding is needed: a pill is painted 40px (`--control-lg`) with a 44px `::after` hit expander, 2px past its box on each side.
- `.mobile-body`'s bottom padding becomes the plain gutter (`--space-3`). At the end of the scroll the last item ends 16px above the pills,
  as today (before: 40 + 8 + 16 = 64px reserved; after: 4 + 40 + 8 in the bar + 12 in the body = 64px).
- The bar gets no border, no background and no shadow of its own. The body is already clipped without a line where the page ends above the
  nav; that clip line moves up by the bar's 52px. HEL-1582 asked for pills instead of a footer bar, and this keeps that look.
- When the bar grows for the draft row (D6), the body shrinks with it, with no measurement.

Alternatives considered:

| Option | Why not |
| --- | --- |
| More space at the end of the scroll | It is there today. It does not help while the row scrolls past. |
| In layout only while a "Read a sample" offer is on the page (`:has()`) | Leaves the same cause under every other control of a billed pipeline, and the bar would change mode when the sample loads. |
| Hide the pills while the offer is near them | Scroll listener or observer for a layout fault; controls that vanish while scrolling. |
| Move Dry run into the header menu on phones | A bigger change of place and one more tap, with Run pipeline still over the list. |

Cost: 52px of the body (more with a draft, see D6) no longer shows content beside the pills. The design gate measured D1 alone: body height
440px at 390x844, 134px at 320x568, but 24px at 667x375 (76px today), where the bar also ran 8px past the nav's top. D5 answers that.

**D2. Remove the measured-height plumbing.** `ACTIONS_HEIGHT_PROPERTY`, the ref, the layout effect and the ResizeObserver in
`MobilePipelineActions.tsx` have no reader after D1, nor has the `--pipeline-mobile-actions-h` allowlist entry in `scripts/check-tokens.mjs`. All of it goes. Their two jest checks go with them: "publishes the bar's measured height" in
`PipelineMobileLayout.floatingRun.test.tsx`, and the property assertion in the viewer case of
`PipelineMobileLayout.viewerRunControls.test.tsx` (that case keeps its "no `.mobile-actions`" assertion). What they guarded, the last item
clearing a bar whose height changes, is still caught by the clearance test in `e2e/hel1582-mobile-pipeline-fit-and-touch-fit-and-sheet.spec.ts`,
which grows the draft slot. That test's built-in mutation (`.mobile-body { padding-bottom: 0 }`) no longer breaks clearance after D1, so
it is replaced by one that does: the bar made absolute again with no body padding. Its comment about the ResizeObserver is corrected. `.mobile-body`'s `isolation: isolate` stays, with its comment corrected if it is no
longer true; other z-order in the page is unchanged.

**D3. One browser check, in the existing 390px test of `e2e/hel2288-billed-samples-on-request.spec.ts`.** Overlap needs real layout, which
jsdom does not have. After that test's fit checks and before it presses the button, it sets 320x568 and, on the Preview tab (two offers: the rows
region and the Output section) and on the Steps tab (the source card's offer), walks `.mobile-body` from top to end in small steps. At each
step, for EVERY "Read a sample" button, it takes the button's rectangle clipped to the body's visible box, and each pill's rectangle grown to
its 44px hit area. It fails when any two intersect. To stay failable it also asserts: the expected number of buttons on each tab; non-empty
pill rectangles; for each button, a step where it is fully visible; and, on each tab, at least one button whose unclipped rectangle reached
the pills' level (otherwise the walk never tested the case). It then restores 390 and the Preview tab before the rest of the test. The width is 320 only: the layout has no breakpoint between
320 and 390, so 390 is measured by hand at reproduction and in review, not kept as a test. Red on today's code first, saved verbatim.

The permanent fixture is the spec's single-source pipeline, because the cause does not depend on a join. The hand reproduction uses a joined
BigQuery source (and Snowflake if the existing fixtures allow it), as the ticket describes, with `/sample` answered by the test. No real
Snowflake or BigQuery call.

**D4. The tool texts.** `list_source_objects` (`helio-mcp/src/tools/read.ts`) and `preview_outputs` (`helio-mcp/src/tools/outputs.ts`) say
"e.g. BigQuery or Snowflake". A search for "bill" and "BigQuery" over `helio-mcp/src` and its README found no third text. No new test: it is
description text, and `billedPerRead` stays the real signal.

**D5. On phones the status strip scrolls with the body.** `SpineStatusStrip` (the "wasn't updated automatically" notice with "Run to update",
and the truncation notice) is a fixed 46px row between the tabs and the body, and a billed pipeline shows it. It moves inside `.mobile-body`
as the first child, before the tab content and outside the tab conditionals, so it stays mounted across tab switches and its live region
still announces. It is still directly under the tabs when the page opens. The strip's own horizontal padding must not add to the body's
gutter, and it needs `var(--space-3)` below it, which it does not have today. The desktop layout is unchanged. Measured by the design gate
with D1 on a billed pipeline: body height 62px at 667x375 and 255px at 320x568. A "Read a sample" button is up to 55px tall, so the bar must
not grow at 667x375.

**D6. The draft row shares the pills' line where it fits.** The bar is a wrapping, end-aligned row (`flex-flow: row wrap; justify-content:
flex-end; align-items: center`, with a gap replacing the slot's bottom margin). The draft chip and the two draft pills need about 414px: they
share one line at 667px (643px inside the bar) and wrap to today's two lines, chip above the pills, at 320 to 430px. Without this, any
pipeline with a draft on a 667x375 phone would fall from a 108px body to about 30px. DOM order (slot, then pills) is unchanged. The bar's
height without a draft stays 52px. The hel1582 clearance test's enlarged slot must still make the bar taller at 375.

Acceptance for D1, D5 and D6 together, on a billed pipeline at 390x844, 320x568 and 667x375, each with and without a draft: every "Read a
sample" button is fully visible at some scroll position, no pill hit area meets a visible part of one, and the bar's bottom is at or above the
nav's top.

Not chosen: a media query for short screens that lets the page column scroll with a minimum body height. It nests two scrollers and adds a
second layout mode to keep correct, for the same gain.

## Risks / Trade-offs

- [Existing e2e tests read `.mobile-actions` geometry] -> run the specs that name it: `hel1582-mobile-pipeline-fit-and-touch-*`, the
  `motion-and-states-sheet-motion-and-probes` part, `hel1631-draft-mode-burst-discard-save`, `hel1685-draft-polish` (its walk counts menu
  buttons whose unclipped centre lies under a pill, which still happens, and requires that the bar wins there), `hel1661-viewer-run-controls`.
- [An owner decision is nearby: HEL-1582 asked for floating pills and no sticky footer] -> the pills keep their place and the bar paints
  nothing. The PR says what changed, and the driver is told, so the owner can object.
- [Short screens lose list height] -> D5, with its acceptance numbers checked in task 3.3.
- [The strip can be scrolled out of sight] -> it is at the top when the page opens and is announced; the run control stays in the bar.
- [HEL-1582's fit at 375x812 has 2.2px left] -> the bar's top padding stays 4px.
