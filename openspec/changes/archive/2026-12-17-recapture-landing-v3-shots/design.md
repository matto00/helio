## Context

`scripts/landing-captures/run.mjs` (HEL-1562) registers a throwaway `@example.test` user, builds six dashboards through
the repo's own MCP server and REST API, sets each to the same 10-column `md` layout (`lib/config.mjs` `MD_LAYOUT`), and
`capture.mjs` screenshots each at 1440x720 (2x) in light and dark. It measures `.panel-grid-card` rectangles in the
light pass only, requires the six cases to agree within 1px, and writes `frontend/src/landing/rects.json`. The reel
(`reel.ts`) places four `.hot` buttons from `rects.json` (`rectStyle.ts`); a clicked or hovered `.hot` takes the focus
ring as its outline (`landing.nav.css`). The build section (`build.ts`) puts `.veil`s on the same rectangles over the
launch pair. `og.jpg` is a 1200x630 centre crop of `uc-launch-light.jpg`.

The committed files predate HEL-1571 (v3 shell, merged 2026-10-13 20:31) and show the old sidebar. The v3 shell
(DESIGN.md §9) is a 56px rail, a context list (default 248px, persisted per user server-side, collapsible) and a tab
bar on the dashboard view. The grid's `md` breakpoint needs a container of at least 1100px
(`panelGridConfig.ts`); 1440 - 56 - 248 is 1136 before page padding, so the boards can fall to `sm` (6 columns), and
`MD_LAYOUT` then no longer applies.

## Goals / Non-Goals

Goals: v3 captures from the checked-in pipeline only; rectangles that match every capture, proven by a check that can
fail; a fresh OG image; byte delta reported. Non-goals: landing copy or style changes, product fixes, new fixture data.

## Decisions

**D1. Measure the shell first, then pick the layout.** Before changing anything, the executor runs the pipeline (or a
probe built from its own steps) on current `main` and records: whether it runs at all, the grid container width at
1440x720, the active breakpoint, and what the tab strip and context list show. That record decides D2. A broken step
is fixed in the pipeline in this PR, and the PR says so.

**D2. Keep one 10-column arrangement by collapsing the context list for the capture user.** If the container is
below 1100px with the list expanded, the pipeline collapses the context list for the throwaway user through the same
server-side preference the app writes (`PATCH /api/users/me/preferences`, `contextListCollapsed` or
`contextListWidth`; never a CSS override or a DOM edit), so the board runs at `md` and `MD_LAYOUT` is kept. Order of
preference, decided by D1's measurement: the list expanded at its default width; else expanded at its 200px minimum if
that keeps the container at 1100px or more; else collapsed. The capture then shows rail + tab bar + board, which is the v3 shell a user gets after
collapsing the list. Rejected: an `sm` layout (six narrow panels, a cramped board, and a second geometry the reel would
also need); a 1600px viewport (changes the reel's 2:1 frame and every `rectStyle` percentage). If the measured
container is at least 1100px with the list expanded, the list stays expanded and this decision is moot.

**D3. A deterministic tab strip.** Open tabs persist server-side in `preferences.dashboardTabs`. Loading a dashboard
by URL opens a new tab; moving to one inside the app replaces the active tab. So, once, before the light pass, the
pipeline loads the six dashboards **by URL** in the `CASES` order and waits until `GET /api/users/me` (or the
preferences response) reports all six ids in `dashboardTabs`. It never writes `dashboardTabs` itself. The dark pass
inherits the same server-side tabs. Before each save, `assertDashboard` asserts the strip holds exactly those six tabs
in that order and that the active tab is the expected one, and refuses to save if any `.dashboard-tab__dot`
(`DashboardTabBar.tsx`, HEL-1575's changed dot) is in the DOM. If a fresh, unedited board shows one, the executor
records why and settles it by letting the app reach its resting state (for example, visiting each tab once), never by
hiding it with CSS.

**D4. Measure in both themes, and refuse an incomplete or wrong page.** `assertDashboard` no longer accepts "the name
appears anywhere on the page" (once six tabs exist, every name is always on the page): it checks the URL id, the
active tab's name, and the visually hidden `h1.app-content__sr-heading` (v3's meta row carries no visible dashboard
title, `DashboardMetaRow.tsx`). `captureAll` measures after every screenshot in light
and dark, not light only. `writeRects` asserts exactly four rectangles for each of the twelve captures before it
compares any of them, refuses any rectangle not wholly inside the 1440x720 viewport, compares all twelve with each
other (within 1px), and names the case, theme and count on failure. The run's stdout and stderr, redirected whole to
`openspec/changes/recapture-landing-v3-shots/evidence/capture-run.txt`, carry the twelve measured sets and D1's shell
facts. This is the primary proof that each rectangle sits on its panel: it is measured from the DOM of the exact page
that is then screenshotted.

**D5. An independent pixel check that can fail (standing constraint C1).** Since HEL-2030 panels in view mode are
flat: transparent background and no border, so there is no card edge to find. The check works from content instead.
A new Playwright spec, `e2e/hel1591-landing-rects.spec.ts`, decodes each of the twelve committed captures in a browser
canvas (no new dependency) and, at the capture's device pixels (2x):
1. Asserts `rects.json` holds exactly four rectangles, before any comparison.
2. Takes the canvas colour as the median of the first 16x16 device-pixel block outside every rectangle (grown 1 CSS
   px) in the board region. (As built: 16x16, not 32x32, because the 18 CSS px gap between panels cannot hold 32x32
   device pixels once the exclusion margin is applied.)
3. Splits the board region into 8x8 device-pixel blocks. As built the region is a FIXED box of the v3 shell, CSS px
   x 240..1440, y 100..668: right of the context list (ends x 229), below the tab bar and meta row (end y 87), above the
   bottom-right zoom control (starts y 672). It is fixed on purpose: a region grown from `rects.json` moves with a wrong
   `rects.json` and then cannot see the content a shifted or shrunk rectangle misses (the first design's 8 px margin
   could not). A block is **ink** when more than F of its pixels differ from the canvas colour by more than T (max
   channel delta). The capture user's canvas is `plain` (`appearancePrefs.ts` default), so gutters hold only JPEG noise
   plus a faint, fixed background step. T = max(24, 3 x the 99.9th-percentile channel delta of all gutter pixels, over
   all twelve captures). F = max(0.05, 3 x the largest gutter-block fraction of pixels above T). Measured on the
   committed captures (re-measured after the cycle-2 recapture, unchanged): p99.9 = 25 (light) and 21 (dark), largest
   delta 27, so **T = 75**; no gutter block holds a pixel above 75, so **F = 0.05**. Both are fixed constants in
   `e2e/support/hel1591LandingInk.ts` with the inputs and formulas in the comment above them, never recomputed at run
   time.
4. Asserts every ink block lies within some rectangle grown by 4 CSS px (gutters are plain canvas), and that each
   rectangle's top 48 CSS px band (the title row) contains at least one ink block (each rectangle has a panel in it).
Mutations, each run and recorded red, naming the assertion that fails: delete one rectangle (assertion 1); shift one
rectangle 30 CSS px right (assertion 4: its panel's left content is now outside every rectangle); shrink one rectangle
by 40 CSS px on every side (assertion 4); and, in scratch only, a copy of one capture with one panel's area filled
with the canvas colour, checked by pointing the spec at that copy (assertion 4, the title band; this shows the check
reads each capture). Failure messages name the capture (case and theme), the rectangle index and the assertion. If T
and F cannot separate content from JPEG noise in both themes, that is a
`BLOCKER` for the orchestrator with the measured numbers, not a looser threshold.
**Measured blind spots (evaluator, cycle 1).** With `rects.json` replaced by main's pre-v3 file, all 12 fail; a rectangle
moved up 30 or down 30 fails 12/12; one moved left 30 fails only 1/12 (a left shift is seen only where a panel has ink
near its right edge); one moved right 15 passes; one grown 40 on every side passes (no card edge exists to find). So the
pixel check catches wrong geometry, missing panels and the old shell, but not small horizontal offsets or an
over-large rectangle. The capture run's own DOM measurement (D4: four rectangles measured from the exact page that is
screenshotted, twelve of them agreeing within 1px) is the primary proof of the rectangle values; the pixel check
guards the committed file against the committed images.
The rendering guard is a SEPARATE spec, `e2e/hel1591-landing-hotspots.spec.ts` (D7b), labelled as one: it reads
`rects.json` on both sides, so it proves the reel places, outlines and exposes what `rects.json` says and not that
`rects.json` matches a capture; only the pixel check ties `rects.json` to the captures.

**D6. OG image.** Unchanged code path: the crop of the new `uc-launch-light.jpg`. Its dimensions stay 1200x630.

**D7. Post-capture surfaces.** The executor records whether any case shows a surface that changed since 2026-10-13
(HEL-2161 sign-in button, HEL-1875 AI-generated notices, HEL-1026 table scrollers, HEL-2043 proposals, HEL-1715
verification banner — handled by D7a). The cases are
dashboards of metric, chart, table and image panels; HEL-1026's table scroller and any AI notice on an AI-produced panel
are the plausible ones. Whatever renders is what ships; nothing is hidden to make a capture prettier.

**D7a. HEL-1715's email-verification banner.** Since 2026-12-16 an unverified password user (the throwaway capture
user) sees a banner in the shell naming its `@example.test` address. A verified user never sees it, and the marketing
page should show the app a verified user has, so it must not appear in any capture. Before each screenshot the
pipeline clicks the banner's own Dismiss button (`.email-verification-banner__dismiss`, dismissed until reload, and
every case is a fresh `page.goto`), then asserts no `.email-verification-banner` is in the DOM, and refuses to save
otherwise. Rejected: writing `email_verified_at` by exact id (a second DB-write path in the pipeline for no visual
gain); hiding it with injected CSS (hides a failure as well as the banner). The banner's layout effect is checked: the
rectangles are measured after the dismissal, so the board's position is the banner-free one.

**D7b. Hotspots must be clickable (driver ruling 2026-12-17, escalation HEL-1591-1797552598338-96d20b).** On current
`main` the reel's `.hot` buttons cannot be clicked: `reel.ts` gives the active `.shot` an inline z-index of 1 (2 during
a transition) and `.hot` (`landing.nav.css`) has none, so the shot image wins the hit test at every hotspot centre. This
PR fixes it as the one product change it makes: `.hot` gets `z-index: 3`. `.hint` is also 3 and comes later in the
DOM, so the bubble still draws above the hotspot. The rendering guard (D5) clicks for real: Playwright's ordinary
`click()` (actionability and hit-testing on), plus an explicit `elementFromPoint` at each hotspot centre that must
return that `.hot`. That guard is run red against the unfixed CSS first, with the runner's output committed. It also
checks, in light and dark and at a phone width, that an open `.hint` is the top element at its own centre, and that
no `.hot` box overlaps the reel's controls (case pills, progress bar).

**D7c. The news board shows two panels with different titles (driver ruling 2026-12-17, escalation
HEL-1591-1797558811108-37f1a6, "retitle-news-replica-panel").** HEL-2028 draws adjacent panels that share a title as ONE
story block, on by default, and no UI turns that off (the only opt-out is a `localStorage` POC flag). The news replica's
photo and summary both carry the fixture title "Meta AI Models", so the default app merges them: the board measures
three items and the shared four-rectangle layout breaks. The first implementation set that flag in the capture
contexts. The ruling rejects it: the captures must show the app as users get it (the ticket's purpose, and D7: nothing
is hidden to make a capture prettier), and a flag no user can set is hidden state. Two news panels with different
titles is an ordinary state a user can make. So `steps/build-replicas.mjs` shows the summary as "The story in brief" (a
pipeline edit; the fixture JSON is untouched), no capture context sets `helio.storyPanels`, and `assertDashboard`
refuses any board with a `.story-card` block or other than four `.panel-grid-card` items. That refusal is recorded red
against the old shared title (`evidence/red-story-block-and-hover-checks.txt`).

**D7d. Resting state.** The Dismiss button (D7a) sits where the top-right panel lands once the banner collapses, so
the click leaves that panel hovered and its action row (refresh, expand, more: `.panel-grid-card__actions`, revealed by
`:hover` and `:focus-within`, opacity transition) showed in every cycle-1 capture. The pipeline now moves the pointer off
the board, waits 1.5 s for the fade-out, and `assertResting` refuses the shot while any panel's action row is not at
opacity 0 or any panel holds focus. Recorded red in the same evidence file. Never hidden with CSS.

**D8. HEL-1588 workaround.** HEL-1588 merged today. `build-replicas.mjs` creating image panels with the caption set
still works and stays; only the README's "Known workarounds" line is updated to say it is no longer needed.

**D9. Run hygiene.** The run takes about 15 minutes, longer than one 600 s tool call: start it in the background with
stdout and stderr redirected whole to the evidence file, poll the file with bounded waits, and stop nothing by pattern.
It runs against the lane's own servers and lane-private DB, with `DATABASE_URL` exported in the same command (the
throwaway-user cleanup reads it). The run deletes its own user by exact id.

**D10. Byte delta.** The PR body states the total bytes of the twelve shots plus `og.jpg` before and after.

## Risks / Trade-offs

- A collapsed context list (D2) shows less of the shell than an expanded one. It is still rail + tabs, which is what the
  acceptance criteria name, and a real state of the app.
- JPEG noise can make the pixel band check flaky; D5 sets the threshold from measured contrast and records it.
- Replica fixtures hold the owner's public-share data (news headlines, Helio ticket titles); they already ship in the
  current captures and are not extended.

## Planner Notes

- Self-approved: D2 (narrow or collapse the list for the capture user, only if measurement shows `md` is lost), D3,
  D7a (dismiss through the banner's own button), D5's choice of a Playwright spec over a jest image decoder (no
  image-decoding dependency exists in the frontend; the browser canvas decodes the JPEG).
- Design gate round 1 (REFUTE) revised D3, D4, D5 and added D7a; standing constraint C1 recorded in tasks.md.
- Design gate round 3 (CONFIRM) notes, adopted: T and F are fixed constants in the spec (derived once from the new
  captures, never recomputed at test time from a possibly mutated `rects.json`); the spec reads the committed JPEGs
  from disk, not through the dev server; an over-size rectangle (grown 40 CSS px) is caught by an outer-ring check
  (the ring just outside each rectangle, inside the board area, must hold no more ink than a gutter) or, if that ring
  overlaps a neighbour, the spec header says the capture run's own 1px measurement (D4) guards that case.
- No migration, no backend change. No file is expected to approach 400 lines; `capture.mjs` is 131.
