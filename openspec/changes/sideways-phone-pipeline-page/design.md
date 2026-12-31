## Context

The phone pipeline page (at or below 768px wide) is a flex column inside a box with `overflow: hidden`: header, notice, tabs, the
scrolling list (`.mobile-body`, `flex: 1; min-height: 0`), run buttons (`.mobile-actions`). HEL-2308 put the run buttons in that column.

Measured on main 37eb84ab5 with a billed pipeline, a draft and the notice (`evidence/measured-before.txt`; painted pill bottom against
the navigation's top):

| Size | Pill bottom | Navigation top | Hidden | List height | Whole step row or "Read a sample" reachable |
| --- | --- | --- | --- | --- | --- |
| 667x375, notice | 315 | 307 | 8px | 24px | none |
| 667x375, no notice | 299 | 307 | 0 | 62px | yes, at 1 to 4 scroll positions |
| 740x360, notice | 315 | 292 | 23px | 24px | none |
| 568x320, notice | 315 | 252 | all | 24px | none |
| 568x320, no notice | 261 | 252 | 9px | 24px | none |
| 844x390 | desktop layout, not this page |

**Cause.** The rows around the list have fixed heights: top bar 56, header 92, notice 54, tabs 45, buttons 52, navigation 68 = 367 of
375px. `.mobile-body` cannot shrink below its own 24px of padding, so the column is 16px too tall (`pageOverflow 16`) and its last item,
the button bar, ends 16px below the navigation's top; its bottom padding hides 8px of that. At 24px the list shows only padding.

## Goals / Non-Goals

**Goals:** the acceptance criteria at 667x375; not worse without the notice and at other sideways phone sizes.

**Non-Goals:** the desktop layout (844x390 gets it); the run buttons' look, order, place or states; the navigation; other pages.

## Decisions

**D1. On a short landscape phone everything above the buttons scrolls as one area.** `PipelineMobileLayout` wraps the header, the
notices, the tabs and the body in one `<div className="mobile-scroll">`. The button bar and the step sheet stay outside it.

- By default `.mobile-scroll { display: contents; }`: it has no box, so its children stay the page column's flex items exactly as today.
- In `@media (max-width: 768px) and (max-height: 480px) and (orientation: landscape)` it becomes the scroller: a flex column with
  `flex: 1; min-height: 0; overflow-y: auto; position: relative; isolation: isolate`, and `.mobile-scroll > .mobile-body` becomes
  `flex: none; overflow: visible`. There is one scroller in each mode, never two nested ones.
- The area ends at the button bar's top edge, so HEL-2308's rule holds: nothing in it can lie under a button.
- `isolation: isolate` keeps the notice's `z-index` inside the area.

**D2. The notice stays in view: `position: sticky; top: 0` inside that area.** It appears after a press on "Save & run", when the user may
have scrolled down; today it is always visible, and it must stay so. Its tint tokens are translucent, so in this mode each variant paints
its tint over `--app-bg`, and it needs a `z-index` above the tab indicator's 2. All notice variants (default, warning, error) need an
opaque backing. Selectors go through `.mobile-scroll > .draft-notice`, in `PipelineMobile.layout.css`; the desktop notice is untouched.

**D3. Why landscape and 480px.** The smallest upright phone the repo designs for is 320x568. `orientation: landscape` keeps any upright
phone out even when a keyboard shortens the page (HEL-1750 tests 390px wide and short). Phones held sideways are 320 to 440px high; those
wider than 768px get the desktop layout.

**D4. The scroller inventory.** `tableScrollerInventory.ts` lists every scroller. `.mobile-scroll` holds tables in this mode, so it is
listed in `TABLE_SCROLLERS` (it declares `position: relative`). `.mobile-body` stays listed.

**D5. One browser test**, in `e2e/hel1582-mobile-pipeline-fit-and-touch-fit-and-sheet.spec.ts`, next to the test that already checks "the
pills clear the nav" at 375x812. jsdom has no layout, so no cheaper test can see it. Dark theme, 667x375, a draft and the notice
(edit a step, change the same pipeline through the API, press "Save & run"). It asserts: every pill's bottom is at or above the
navigation's top, and there are two pills; a step row can be scrolled so that it lies whole between the notice's bottom and the button
bar's top. Both must be red on today's code, with the raw output saved.

**D6. Upright phones: proof, not a test.** A probe writes, for every element of the page, its box, position mode, colours and z-index, at
320x568, 375x812, 390x844 and 430x932, on the three tabs, in the states idle, draft, and draft with notice (36 files). The files before
and after must be byte-identical (the wrapper itself is left out, it has no box). The probe also reads 844x390. With the prototype the
12 notice-state files were already identical.

Prototype result with draft and notice (`evidence/measured-prototype.txt`): at 667x375 the pills end at 299, the scroll area is 199px and
every step row and "Read a sample" button is whole at some position; the same holds at 568x320 (144px) and 740x360 (184px).

Alternatives:

| Option | Why not |
| --- | --- |
| Only tighten paddings | Gains about 26px. A step row is 60px; the list needs about 56px more. |
| Put the status line beside the name, or the notice inside the list | Moves a control or the notice: an owner question. |
| Sticky buttons over a scrolling page | The list would run under the buttons, the fault HEL-2308 removed. |
| Hide the navigation or the header on short screens | Hides controls: an owner question. |

## Risks / Trade-offs

- [The header and the tabs scroll away on a sideways phone] -> they are in their usual place when the page opens and one scroll away
  later. The driver has been told.
- [The list is below the fold at 667x375 with the notice] -> today its 24px show only padding; now it scrolls.
- [Rotating the phone changes the scroller and resets the scroll position] -> accepted.
- [Code that scrolls `.mobile-body`] -> only browser tests do, all at upright sizes; a search of `frontend/src` found no script that does.
- [A long notice, such as a refused Undo that names many panels] -> it stays at the top at its full height, so on the smallest sideways phones
  it can leave less than a whole step row, and at 568x320 the longest text is cut at the button bar. Its button stays reachable. No worse than
  today, where the list then has 24px. Measured by the design review. The area's `scroll-padding-top` fits a one-line notice, so a notice of
  two or more lines can still cover part of a focused row.
- [`PipelineMobile.layout.css` is at 380 lines] -> the new rules go in their own file, `PipelineMobile.sideways.css`, imported by
  `PipelineMobile.css` after the layout file. D2 and D4 mean that file where they name `PipelineMobile.layout.css` for the new rules.
