## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md, .openspec.yaml (skip_specs: true) in
`openspec/changes/fix-hel2029-background-e2e-flakes/` (uncommitted, HEAD 77b392666a68e8da3cab7b43f5ff9cfa4dbda79e).

### What I verified (with evidence)

- **Trace facts 2-5 hold on the downloaded artefacts** (`.concertino/scratch/HEL-2151/ci/`). I parsed each
  `2-trace.trace` with my own script. In all three (`trace-color`, `tr-rep-13-2040`, `tr-rep-8-2118`), the last
  call is `Frame.waitForTimeout` (call@5643 / @22329 / @5090). Each has an `after` event, but the
  `after@call@...` frame-snapshot was never written: the last snapshot is `before@call@<waitForTimeout>`. No
  `Page.screenshot` `before` event exists in the context trace. Screencast frames end 0.28 s, 0.27 s and 0.30 s after
  the `waitForSelector .public-dashboard-canvas` call finished. The design says "~0.3-0.6 s", which is close enough.
- **Pending requests (fact 5)**: `net.js` output matches the design. The `2-trace.network` files have 5, 6 and 10
  `status -1` requests: ECharts dep chunks `parseGeoJson`, `graphic`, `createSeriesData` and
  `customGraphicKeyframeAnimation`, plus `chartTimeDataOptions.ts`. The 2118 trace also has `echarts_components.js`
  and four more `src/` chart modules.
- **Fact 1 timing**: in `test.trace`, the first `before` event is about 13-16 s before the viewer's `waitForTimeout`. The
  test then runs to about 180 s with no further action. This is consistent.
- **Fact 6, in part**: the `a1-49360144797/15_e2e (8).txt` log shows the other worker passing a steady stream of tests
  through the window. The dev server as a whole stayed up.
- **Vite log**: `rep-*/tmp/frontend.log` is 5 lines in every report (banner only). There is no
  optimizer/reload/error line, so the logs give no evidence of a Vite re-optimization.
- **Target code exists as cited**: both specs have `test.setTimeout(180_000)`. Each has a `newContext` → `goto` →
  canvas attribute → `waitForTimeout(800)` → `viewer.screenshot` flow (color-kind:61-73, editor-share:138-154). The
  scroll test is at editor-share:159-209 and prints `HEL2029-PERF`. `openBoard` waits on `.panel-grid-card canvas`
  (support:132). `playwright.config.ts:203` has `trace: "retain-on-failure"`, so tracing is on locally as well as on CI.
- **AC coverage**: AC1 maps to 1.1/1.4/2.1. AC2 maps to D1/D2/D3, with a raised timeout forbidden (C11). AC3 maps to
  D4/3.1-3.4, including the plain baseline on the CI runner and a mutation. AC4 maps to 4.2. There are no placeholders.
  Scope is limited to the two named files plus the shared helper, and the contract-delta path is planned if the cause
  is H1.

### Verdict: REFUTE

The plan is sound overall. Three gaps would let a competent implementer either hang the probe itself or call the
hang fixed without evidence that could show it.

### Change Requests

1. **D1 probe: the classification does not cover the failure shapes the trace points to. Bound every probe step.**
   - Fact 3 says the main thread stopped answering. Fact 5 says the module requests never got a response.
   - A busy renderer main thread does not stop the browser's network stack from recording a response. So the
     pending requests suggest Vite itself held those responses: a server-side, per-request stall. H2 as written
     ("renderer blocked on module loading") is not a mechanism, because module fetches do not block the main thread.
   - `Debugger.pause` on a main thread hung in native code, or wedged, may never return. The probe as specified
     could then hang the same way the test does.
   - Required changes to D1 and task 1.4:
     - (a) Race the CDP `Debugger.pause`/`paused` capture against a timer. "Pause did not return" is its own recorded
       outcome.
     - (b) On a hit, fetch every pending URL from the Node side (`request.get` with a few-second timeout) and record
       whether Vite answers. This separates a dev-server stall from a renderer stall.
     - (c) Record `page.on("crash")` and whether a fresh `page.evaluate` in a new page of the same context answers.
     - (d) Rewrite H2 as "Vite does not deliver these chunks" (server side) as distinct from "renderer hung". Map each
       outcome of (a)-(c) to a hypothesis in the D1 table, so no result is left unclassified.
2. **Prove the fix in the environment that reproduced the hang, with a rate.** Task 4.2's local
   `--repeat-each=10` is not evidence the hang is fixed if the hang never reproduced locally: it would pass before
   the fix too.
   - Add to D5/D6 and tasks 1.4/1.5/2.x: record the pre-fix hit rate (hits / iterations) from the probe, in each
     environment where it reproduced.
   - After the fix, run the same probe with the same iteration count and settings (2 workers, the same throttle rate,
     tracing on) in that same environment, and show zero hits. If the hit only appeared on CI, that means a post-fix
     probe push on the draft PR with its run id in `measurements.md`.
   - Say how many iterations make "zero hits" meaningful against the measured pre-fix rate.
   - If the pre-fix rate is too low to support that claim within budget, escalate rather than ship.
3. **Task 2.4 mutation: specify the stall shape, so the D3 guard is tested against the real failure.**
   - The CI failure is a page that stops answering, with tracing on. Playwright's traced `screenshot` then waits in
     its pre-call snapshot, before the call's own `timeout` applies (no `before` event was recorded). An explicit
     `screenshot({ timeout })` therefore may not bound it.
   - Task 2.4 must induce a main-thread block (for example a fire-and-forget `while (true) {}` started in the viewer
     page), with tracing enabled as configured. It must show the pre-screenshot responsiveness check fails in seconds,
     naming the step.
   - A network delay, or a slow-but-answering page, does not count.
   - D3 should state that the responsiveness check is the load-bearing guard. The screenshot `timeout` is a backstop
     only, unless 2.4 shows it alone bounds the traced hang.

### Non-blocking notes

- Fact 2 needs one more word of precision: `test.trace` does have a `Screenshot` `before` at 481.3 / 574.4. That is
  the editor-page screenshot, taken before the viewer's `newPage`, not the viewer's. Say so in measurements.md so a
  reader running `net.js` is not confused.
- The `?v=` values in `2-trace.network` vary per chunk (18 distinct values in one context). Any H2 argument resting on
  a stale browser hash needs per-chunk comparison against the editor context (`1-trace`), not a single hash.
- D4: the scroll test's long-task observer covers the whole page, including chart work on the seeded board. The plain
  (`NONE`) baseline must seed the identical panel set and row count so the two boards differ only in the canvas.
- D2 H2 remedy ("wait for `.panel-grid-card canvas` before the screenshot") would itself hang, or time out, if the
  chunks are never delivered. It is a valid fix only if the probe shows the stall is a race and not a permanent
  non-delivery.
