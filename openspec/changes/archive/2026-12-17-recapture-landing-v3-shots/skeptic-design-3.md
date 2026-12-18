## Skeptic Report — design gate (round 3, skeptic-design-3.md)

I reviewed `ticket.md`, `proposal.md`, `design.md`, `tasks.md` and `specs/marketing-landing-page/spec.md` against the
live tree. These files are untracked. HEAD is `4f6e98b312a8ecfc7d91b72570c7c8554dda783c`, the same commit as main. The
spawn-cwd guard returned `READY ambient=/home/matt/Development/helio branch=task/recapture-landing-v3-shots/hel-1591`.

### What I verified (with evidence)

**Round-2 change requests**

1. CR1 (no "dashboard title in the board header") is **addressed**. D4 now checks three things: the URL id, the active
   tab's name, and `h1.app-content__sr-heading`. Task 2.5 matches. I confirmed that the heading exists at
   `App.tsx:190-197`, rendered as `"<heading>: <name>"` on the dashboard view. I also confirmed that the tab name
   sits in `.dashboard-tab__name` (`DashboardTabBar.tsx:69`) and that `aria-selected={active}` is on `role=tab`.
2. CR2 (canvas premise, and the rule for T and F) is **addressed**. D5 step 3 now says the canvas is `plain`, and I
   confirmed this at `appearancePrefs.ts:18` (`DEFAULT_CANVAS = "plain"`). It gives explicit formulas:
   T = max(24, 3 x the p99.9 gutter delta) and F = max(0.05, 3 x the largest gutter-block fraction). Both values and
   their inputs are recorded in the spec header and in the evidence file. Leftover: the BLOCKER sentence still says
   "separate content from dots". That is a wording slip only (see the notes).
3. CR3 (the change dot is now a refusal) is **addressed**. D3 makes `assertDashboard` refuse to save if any
   `.dashboard-tab__dot` exists. The dot renders only when `selectTabHasChanged` is true
   (`DashboardTabBar.tsx:39,68`). Task 2.5 lists the check.
4. CR4 (align the spec delta) is **addressed**. In `spec.md`, the within-1px rule now sits in the capture-run scenario
   (DOM-measured, all twelve captures, inside 1440x720). The committed-test scenario now uses D5's terms: content
   within a rectangle grown by 4 CSS px, and ink in the title band. The failure scenario names the capture (case and
   theme), the rectangle index and the assertion. D5 states the same failure-message contract. The design, the spec
   and the tasks no longer contradict each other.

**Independent checks of the current plan**

- **Pipeline baseline.** `capture.mjs` (131 lines) has three weaknesses: the vacuous
  `innerText().includes(name)` check, measurement in the light pass only, and a count check on the first case only.
  `run.mjs` sets only an `md` layout from `MD_LAYOUT`. D3 and D4 target exactly these weaknesses, so the plan fixes
  real defects and does not invent new ones.
- **D2 geometry.** The current `rects.json` starts at x=264, which is the old 240px sidebar plus 24px of padding. The
  breakpoints are lg 1440 / md 1100 / sm 768 (`panelGridConfig.ts:36-40`). With 24px of padding on each side:
  - The default 248px list gives 1440-56-248-48 = 1088, which is below 1100, so the grid falls to `sm`.
  - The 200px minimum list gives 1136, which keeps `md`.
  - A collapsed list gives about 1336, which is also `md`.
  The width range 200..400 and the collapsed flag are both accepted by `PATCH` preferences
  (`UserPreferencesRoutes.scala:33,51-65`). So D2's order of preference is sound. It will most likely settle on the
  expanded list at 200px, which keeps the full v3 shell visible. D1 measures this first instead of assuming it.
- **D7a.** The `.email-verification-banner__dismiss` button exists (`EmailVerificationBanner.tsx:84`).
- **AC coverage.**
  - AC1 (v3 shell in both themes, pipeline only) maps to D1-D3, D7a and task 2.11.
  - AC2 (rectangles match, checked by a test or a recorded check) maps to D4, the recorded DOM measurement of all
    twelve captures, and D5, the committed pixel test plus the labelled rendering guard.
  - AC3 (OG image) maps to D6.
  - The driver additions map as follows:
    - check that can fail and its count assertion: D4/D5 assertion 1
    - fixture rule: non-goals
    - bytes: D10 / tasks 2.9 and 2.13
    - post-capture surfaces: D7
    - pipeline-fix disclosure: D1 / task 2.2
- **Scope.** No product UI change, no backend change and no schema change, so no contract delta is needed. C1 is
  honoured: D5 reads the committed JPEG pixels, and the `.hot` checks are explicitly labelled as a rendering guard.
- **Hand-waving.** I found no TODO or TBD. Each open measurement (D1, T/F, the board-area margin) has a stated
  decision rule and a BLOCKER fallback instead of "decide later".

### Verdict: CONFIRM

All four round-2 change requests are fixed in substance. The plan is concrete, internally consistent and traceable
to every AC. The issues below are for the executor to handle while implementing. None of them needs another design
round.

### Non-blocking notes

1. **Pin T and F as constants in the spec, not values the spec recomputes at run time from `rects.json`.** Tasks 3.2
   and 3.4 imply constants. Make it explicit: if the spec recomputes T from "gutter pixels" defined by a mutated
   `rects.json`, panel content moves into the "gutter" and raises T. That is partly circular, against the spirit of
   C1. Taking the canvas colour from an asserted-outside gutter block at run time is fine.
2. **Over-size blind spot.** Assertion 4 catches content outside every rectangle, and the title band catches an
   empty rectangle. A rectangle grown outwards, for example by 40px, can still pass. Consider an over-size mutation,
   for example requiring each rectangle's outer 8px ring to be canvas. Otherwise, state in the spec header that D4's
   DOM measurement is the guard against this.
3. Reword D5's BLOCKER line from "content from dots" to "content from JPEG noise", as round-2 CR2 asked.
4. D5 does not say how the spec loads the committed JPEGs (an `fs` read into a data URL, or the dev server's
   `/src/landing/shots/` URL). Prefer `fs` plus a data URL, so the check reads the committed bytes whatever the
   server serves.
