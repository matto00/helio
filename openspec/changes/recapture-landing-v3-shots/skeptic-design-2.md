## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed `ticket.md`, `proposal.md`, `design.md`, `tasks.md` and `specs/marketing-landing-page/spec.md` (all
untracked; HEAD = `4f6e98b312a8ecfc7d91b72570c7c8554dda783c`, which equals main) against the live tree. Spawn-cwd guard
returned `READY ambient=/home/matt/Development/helio branch=task/recapture-landing-v3-shots/hel-1591`.

### What I verified (with evidence)

**Round-1 change requests: how each was handled**

1. CR1 (a check that can fail on flat panels) is **addressed**. D5 now checks content ink, with gutters that must be
   canvas and a title band that must contain ink. The geometry is given in device pixels. The mutations name the
   assertion each one fails: delete goes to 1, shift 30 and shrink 40 go to 4. I checked the shift and the shrink against
   the CSS. `.panel-grid-card` padding is `clamp(var(--space-3), 2vw, var(--space-5))`, which is 20px at 1440
   (`PanelGrid.layout.css`). The gutter is 12px (`panelGridConfig.ts` `GRID_GUTTER_PX`). So the title's first glyph sits
   about 20px inside the true edge. A 30px shift grown by 4 starts at +26, and a 40px shrink grown by 4 starts at +36.
   Either way the glyph falls outside every grown rectangle, and assertion 4 fires. The `.hot` assertions are now
   labelled a rendering guard. The "just report numbers" escape is gone and a BLOCKER takes its place. Four panels per
   capture is covered twice: by D4's DOM measurement of all twelve captures, and by D5 4b, which requires ink in each
   title band.
   The overflow risk also checks out. `ImagePanel.css:19,32` sets `overflow: hidden`, so the news capture's injected
   `blur(26px)` cannot bleed into a gutter.
2. CR2 (tab mechanism) is **mostly addressed**. The facts are now stated. The six dashboards are loaded by URL in
   CASES order, and the pre-save assertion checks for six tabs, their order and the active tab. I checked the order.
   `hydrateTabs.ts` `planHydration` sends a deep link through `openTabActivate`, which inserts after the saved active
   tab, so sequential loads produce CASES order. Revisiting an open tab only activates it. `dashboardTabs` comes back
   on every user-returning auth response (`schemas/auth/user-preferences.schema.json`), so the "wait until /me reports
   six ids" step is possible.
   The change dot is still only "investigated". No assertion was added (see CR 3).
3. CR3 (`assertDashboard`) is **addressed in intent, but rests on a false premise** (see CR 1). The vacuous
   `innerText().includes(name)` check is replaced, and a check that every rectangle is inside 1440x720 is added. The new
   check, however, names "the dashboard title in the board header", and v3 has no such element.
4. CR4 (HEL-1715 banner) is **addressed**. `EmailVerificationBanner.tsx:34-37` keeps `dismissed` in component
   `useState`, so dismissal lasts until a remount. `capture.mjs` does a fresh `page.goto` for every case. The
   `.email-verification-banner__dismiss` button renders in every state, including `unavailable` (lines 82-88). D7a
   measures after dismissing, so the measured rectangles are free of the banner.
5. CR5 (a real red) is **addressed**. Task 3.3 now runs against a mutated `rects.json` and commits the output verbatim
   as `.txt`.

**Independent checks of the current plan**

- D2 still holds. `UserPreferencesRoutes.scala:33` accepts `contextListWidth`, `contextListCollapsed` and
  `dashboardTabs`. Breakpoints are lg 1440, md 1100 and sm 768, so a collapsed list (1440 - 56) renders at md.
- Pipeline runs settle before the pre-open. `enhance.mjs:47-55` pauses the only schedule (Signups, set in
  `build-launch.mjs:106`). So once the builds finish, nothing should produce data that would set a `dataUpdatedAt`
  dot. That keeps the dot risk low, though it is not zero.
- **D4's "dashboard title in the board header" does not exist.** `DashboardMetaRow.tsx:45-50` says the row "carries
  no title and no dashboard name (the tab, the context list and ⌘K carry identity)". The only per-route heading is the
  visually hidden `<h1 class="app-content__sr-heading">` (`App.tsx:190-197`), which reads `"<heading>: <name>"`.
- **D5's "dot grid" premise is false for the capture user.** `theme/appearancePrefs.ts:18` sets
  `DEFAULT_CANVAS = "plain"`. Dots are opt-in (`App.canvas.css:10`, `data-canvas="dots"`), and the pipeline never sets
  `canvas`. So the gutter has no dot ink, and "F at least 3 times the largest measured dot fraction" gives F of about
  0. "T from the same measurement" then does not say how T is chosen. With F at 0, any single JPEG-noise pixel above T
  makes a block count as ink. Whether the check passes on correct assets therefore depends on a T rule that the design
  leaves open.
- **The spec delta still describes the round-1 check, and it contradicts D5.** `spec.md` "Rectangles match every
  capture" says the check fails unless each panel "lies within 1px of the matching `rects.json` rectangle". "Rectangle
  check fails on a wrong file" says the check "names the case, theme and panel". `spec.md` was last modified at 15:50,
  before the round-1 revision of `design.md` at 15:56.
  D5, the only committed, re-runnable check, cannot show 1px. It works in 8x8 device-pixel blocks (4 CSS px) with a
  4 CSS px grow. Its failure messages are also not specified. The 1px comparison happens only in D4, at capture time,
  and it compares the captures with each other, not with a committed file later.
  An evaluator testing the archived scenario against D5 will find that the scenario is not met.
- Scope is unchanged and matches the ACs. AC1 maps to D1-D3, D7a and task 2.11. AC2 maps to D4 and D5. AC3 maps to D6.
  The driver additions map to D10 (bytes), D7 (surfaces, now including HEL-1715), D8 (HEL-1588) and the fixture rule.
  No API or schema delta is needed.
- Fit for the reel: the pills exist (`reel.ts:24-31`), `.hot` carries `aria-expanded` (`reel.ts:45,75`), and the
  outline rule is `landing.nav.css:322`. The rendering guard is implementable as written.

### Verdict: REFUTE

The plan is close. CR 1 and CR 2 rest on facts that are wrong about the live tree, and the spec delta promises a check
that the design does not build. All three are text-only fixes to the artifacts.

### Change Requests

1. **D4 / task 2.5: stop using the "dashboard title in the board header".** v3 has no such element
   (`DashboardMetaRow.tsx:49`). Use the URL id plus the active tab's name (`.dashboard-tab--active .dashboard-tab__name`
   or `[role=tab][aria-selected=true]`). Optionally also check the visually hidden
   `h1.app-content__sr-heading` text, which ends in `: <name>`. Update task 2.5 to match.
2. **D5 step 3 / task 3.2: correct the canvas premise and pin the T and F rule.** The capture user's canvas is
   `plain` (`appearancePrefs.ts:18`), so there are no dots. State how T and F are derived from the gutter measurement.
   For example: T is the maximum channel delta, at a high percentile, of all gutter pixels across the twelve captures,
   plus a stated margin. F gets a stated floor, such as at least 1 pixel above T in a 64-pixel block, or a fraction.
   Record the measured percentile and the margin.
   Keep the BLOCKER clause, and re-word it from "content from dots" to "content from JPEG noise".
3. **D3 / `assertDashboard`: make the change dot a refusal, not a note.** Before saving, assert there are zero
   `.dashboard-tab__dot` elements (`DashboardTabBar.tsx:68`), and refuse the capture otherwise. Keep the investigation
   for the case where it fires. This is the round-1 CR2 option, and it costs one line. Without it, a dot on one tab
   in some captures relies on someone noticing a few pixels in a 2880px image (task 2.11).
4. **`specs/marketing-landing-page/spec.md`: align the requirement and scenarios with D4 plus D5.**
   - Within 1px: say the DOM-measured rectangles of all twelve captures agree within 1px when `rects.json` is written
     (the capture run, D4).
   - Committed check: say it checks each `rects.json` rectangle against the pixels of every committed capture, at the
     tolerance D5 states.
   - Named failures: either D5's failure message names the case, theme and panel (then add that to D5 step 4), or the
     scenario is reworded.

### Non-blocking notes

- D5 step 3's board area is the union of the rectangles grown by 24 CSS px. Measure it once against D1's shell facts.
  If the collapsed-list content padding is under 24px, the rail's border or the meta row can fall inside the area. The
  correct assets would then fail assertion 4 for a reason unrelated to the rectangles. If that happens, set the growth
  from the measured page padding and record why. Do not loosen T or F.
- Assertion 1 is a count of `rects.json` entries and makes "delete one rectangle" a trivial red. The meaningful reds
  are shift and shrink, plus 4b on a capture with a missing panel. Consider also recording that last case, a capture
  with one panel region painted canvas, as a red, since it is the one that shows the check looks at each capture.
- `capture.mjs` (131 lines) and `run.mjs` (136) leave room for D3, D4 and D7a well under 400 lines.
