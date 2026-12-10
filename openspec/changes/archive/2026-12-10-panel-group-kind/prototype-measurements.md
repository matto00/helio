# HEL-2028 spike: story composite sizing, measured in the running app

Setup: worktree HEL-2028, ports 7460/10367, lane DB helio_hel2028, Chromium 1 worker, POC flag helio.storyPanels=on.
Seed: image panel (/orbit-mark.svg) + markdown panel, both titled "News Overview", side by side (lg 6+6 of 12 cols, h=5, y=0,
default "stack" arrangement) and a full-width "Below panel" (y=5, h=3). Two dashboards: LONG (14 paragraphs) and SHORT ("A short blurb.").
rowHeight 52, margin 12 => stored box h=5 => 5*52+4*12 = 308 px. Below panel stored top = 320 px (grid-relative).
Breakpoints measured by grid width (viewport minus 352 sidebar): lg viewport 1920 -> grid 1568; md 1500 -> 1148; sm 1250 -> 898.

## Q1 view mode, LONG markdown (stored 308px)
| bp | composite rendered h | stored h*rowHeight box | below top (grid-rel) before -> after | gap composite->below | scroll? |
|----|----|----|----|----|----|
| lg | 1004 px | 308 | 320 -> 1016 | 12 px (= one margin) | none |
| md | 1004 px | 308 | 320 -> 1016 | 12 px | none |
| sm | 1002 px | 308 | 320 -> 1014 | 12 px | none |
Scroll check (every element in composite + ancestors up to grid): card overflow hidden, scrollH==clientH (1002==1002 lg);
inner .markdown-panel overflow:auto scrollH==clientH (450==450) so it does NOT scroll; grid item and grid overflow visible.
Result: no scrollbar anywhere; composite is ~3.3x its stored box, panels below pushed down 696 px.

## Q2 view mode, SHORT markdown (stored 308px)
| bp | composite h | below top before -> after | gap | scroll? |
|----|----|----|----|----|
| lg | 577 | 320 -> 589 | 12 | none (markdown-panel 22/22) |
| md | 576 | 320 -> 588 | 12 | none |
| sm | 575 | 320 -> 587 | 12 | none |
Even with a one-line markdown the composite (577) is TALLER than the stored 308 box, because the stacked image member is
~420px tall (aspect-driven) plus title/footer. So the composite can neither shrink below nor stay within 308 here; no case
of "shrinks and pulls below up" occurred with this content. (The reflow code supports pull-up; not exercised: needs a
composite whose content is < stored box, e.g. short text with no image.)

## Q3 edit mode (lg, grid 1568)
- Item drawn at exactly stored box: h=308, w=1568. Card overflow:hidden, scrollH=clientH=306. Content is CLIPPED: only the
  image member is visible; the markdown member (role text) spans card-rel 508..958 (LONG) or 508..530 (SHORT) i.e. 650 px /
  222 px below the card bottom (306). No scrollbar. Screenshots edit-long-lg-dark.png, edit-short-lg-dark.png.
- Resize (SE handle, +192 px drag): during the gesture the item grows to 500 px (style height:500px) and overlaps the panel
  below by ~180 px (RGL + noCompactor permit overlap mid-gesture; below stays at top 441 abs). On mouse-up it snaps back to 308
  within ~300 ms (series 345.5, 309.5, 308), "Unsaved changes" never appears, NO PATCH. So the POC's composite resize is a no-op
  (collision rejected / expandCompositeItems reverts).
- Drag down 640 px (free space): item translate(0,640px), h stays 308; unsaved=true; Save now PATCH body (lg only):
  {"fields":["layout"],"dashboard":{"layout":{"lg":[
    {below panel x0 y5 w12 h3},
    {markdown x6 y10 w6 h5},
    {image x0 y10 w6 h5}]},"expectedLayoutVersion":4}}
  i.e. the composite is written back as per-MEMBER items (y 0->10, h 5 each); no group id or composite h is persisted.
  A 140px (2-row) drag onto the below panel produced no change/PATCH (collision).
- (Edit screenshots were taken in light theme after the Q5 step set it; filenames say dark.)

## Q4 cost (LONG, lg, per-frame sampling from navigation)
- First paint at stored 308 px; below top 121 (abs). Item height then animates (CSS transition on RGL height) through
  351 -> 392 -> 428 -> 460 -> 486 -> 506 -> 531 -> 539 -> 544 -> 548 -> 550 -> 552 -> 554 (t=1162..1436 ms, step 1: markdown
  member + header measured), then a SECOND jump when the image loads/measures: 633 -> 707 -> 775 -> 832 -> 880 -> 943 ->
  962 -> 997 -> 1000 -> 1003 -> 1004 settled at t=1735 ms. Below panel moves 121 -> 840 -> ... -> 1137 (abs) in the same span.
  Total first-paint-to-settled ~570 ms of animated reflow, two-stage (stored 308 -> ~554 -> 1004). Visible jump/flicker:
  yes, the panels below visibly slide down ~700 px after load on LONG; ~270 px on SHORT.
- ResizeObserver callbacks (all observers on page, via wrapper): 21 (LONG) vs 5 (SHORT) per load; layout item style changes: 3-4
  (itemLog) during the unanimated mutations; settle needs 2 measured heights (content + image load). No feedback loop observed.

## Q5 screenshots (lg, LONG, settled)
- /home/matt/Development/helio/.concertino/scratch/HEL-2028/spike/view-long-lg-dark.png
- /home/matt/Development/helio/.concertino/scratch/HEL-2028/spike/view-long-lg-light.png
Both render the composite fully (title, 420px image, 14 paragraphs, footer "STORY - 2 PANELS"), "Below panel" starts 12 px under.
(Short-content screenshots not taken.)

## Recommendations
(a) View mode: ignore stored h as a constraint; treat it as a MINIMUM only if you want a floor (measured: content was always
    >= box here, so a minimum and "ignored" are indistinguishable; minimum avoids a collapse below the authored size for
    sparse groups). Do not clip or scroll: content-fit height with push-down/pull-up reflow produced zero scrollbars and an
    exact 12 px margin. Accept that stored layout is only a hint for panels below (their rendered y depends on content).
    Pre-measure/reserve to avoid the two-stage jump (image load) or give media a fixed aspect so height is known at first paint.
(b) Edit mode: do not draw the group at the stored box with overflow:hidden (hides members, 650px clipped). Size the group item
    to the same content-fit height (min = stored h) so what you edit is what is viewed, and persist the group's h as the
    user-chosen minimum; resizing must write the group's own h (POC wrote members and silently reverted resizes). Guard overlap:
    RGL lets a growing item overlap mid-gesture, and the POC reverts on release, so either push-down reflow in edit too or
    clamp the resize to free rows.
