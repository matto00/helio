## Standing Constraints

- [C1] The rectangle check must compare rects.json against the committed captures' pixels; a check that reads rects.json on both sides is a rendering guard, not proof.

- [C2] The hotspot guard clicks for real (hit-tested, elementFromPoint at the centre returns the .hot); never a dispatched click.

### Backend

- [x] 1.1 None (no backend, schema or migration change)

### Frontend (pipeline and assets)

- [x] 2.1 Start lane servers on the lane-private DB; probe the v3 shell at 1440x720: container width, breakpoint, tabs, list (D1)
- [x] 2.2 Fix any pipeline step broken on current main, and note each fix for the PR (D1)
- [x] 2.3 Set the context list for the capture user through the preferences API per D2's order of preference
- [x] 2.4 Open the six dashboards by URL in CASES order once, wait for all six in dashboardTabs (D3)
- [x] 2.5 assertDashboard: URL id, active tab name, sr-heading, six tabs in order, no `.dashboard-tab__dot` (D3, D4)
- [x] 2.6 Dismiss the verification banner with its own button before each shot; refuse to save if it remains (D7a)
- [x] 2.7 Measure every capture in both themes; four rectangles each, inside 1440x720, before comparing all twelve (D4)
- [x] 2.8 Update the README: run time, v3 shell state, banner handling, the HEL-1588 line (D7a, D8)
- [x] 2.9 Record the old asset byte total (twelve shots + og.jpg) before the run (D10)
- [x] 2.10 Run the pipeline in the background, output redirected whole to the change's evidence/capture-run.txt (D9)
- [x] 2.11 View every new capture and og.jpg; record which post-capture surfaces appear (D7); confirm rail + tabs in all
- [x] 2.11a Give `.hot` z-index 3 in landing.nav.css, only after the real-click guard's red is committed (D7b)
- [x] 2.12 Update `cases.ts` hints only if the panel order in `rects.json` changed (it did not: same four-panel order)
- [x] 2.13 Record the new byte total and the delta (D10)

### Tests

- [x] 3.1 Write `e2e/hel1591-landing-rects.spec.ts`: pixel ink check per capture (the rendering guard is `e2e/hel1591-landing-hotspots.spec.ts`) (D5)
- [x] 3.2 Measure gutter JPEG noise in every capture; derive and record T and F by D5 step 3's formulas
- [x] 3.3 Red: run the spec against a mutated rects.json and commit the verbatim output as .txt before the recapture
- [x] 3.3a Red: real-click guard against the unfixed CSS; commit runner output as .txt (D7b)
- [x] 3.3b Hint above hotspot and no hotspot over reel controls: light, dark, phone width (D7b)
- [x] 3.4 Mutations: delete one rect; shift one 30px; shrink one 40px; scratch capture with a panel painted out; record

- [x] 3.5 Run it green against the new assets; run `e2e/hel1562-landing-page.spec.ts` and the landing jest tests green
- [x] 3.6 Lint, typecheck, format check on changed files; stop servers by exact PID (orchestrator drops the lane DB)

### Cycle 2 (evaluation-1 change requests, rulings D7c and D7d)

- [x] 4.1 Remove the `helio.storyPanels` opt-out from the capture contexts; retitle the news summary in the replica step (D7c)
- [x] 4.2 Refuse any `.story-card` block or other than four panels; red against the shared title, committed as .txt (D7c)
- [x] 4.3 Root-cause the hover controls (pointer left on the Dismiss spot over the top-right panel), park the pointer, wait for the fade, assert resting; red recorded (D7d)
- [x] 4.4 design.md D5 to match the code (fixed region, 16x16, T=75, blind spots), D7c, D7d; proposal.md Impact; README
- [x] 4.5 Re-run the full pipeline; pixel, hotspot and hel1562 specs green; T and F re-measured and unchanged; byte delta against the original assets
- [x] 4.6 Every pre-commit hook step run by hand; servers stopped; throwaway users confirmed deleted
