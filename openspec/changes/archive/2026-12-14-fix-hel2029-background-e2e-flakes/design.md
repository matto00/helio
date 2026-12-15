## Context

See proposal.md (Why). Ticket: ticket.md. The family is ten spec files (`e2e/hel2029-backgrounds-*.spec.ts`); this
change touches the two named files and their shared helper `e2e/support/hel2029-backgrounds.ts`.

### What the Planning phase already established from CI (orchestrator, 2026-12-14)

The e2e job uploads `playwright-report-shard-N` on failure (`test-results/` incl. `trace.zip`, plus
`/tmp/backend.log`, `/tmp/frontend.log`) and `playwright-json-shard-N` always. All four failing attempt-1 runs were
downloaded to the main checkout's `.concertino/scratch/HEL-2151/ci/` (logs `a1-<run>/`, reports `rep-*`, unzipped
traces `trace-color/`, `tr-rep-13-2040/`, `tr-rep-8-2118/`, a perf trace inside `rep-9-perf/`):

| Run (attempt 1) | Job | Test | Outcome |
|---|---|---|---|
| main 49360144797 | e2e (8) | color-kind dark 1280 | screenshot hang, 3.0 m |
| PR #1494 49347747702 | e2e (13) | color-kind light 390 | screenshot hang, 3.0 m |
| PR #1472 49174517218 | e2e (8) | editor-share texture-grain 390 | screenshot hang, 3.0 m |
| main 49346372660 | e2e (9) | editor-share:159 scroll | maxMs 93 (2 long tasks), 15.6 s |

Trace facts, identical in all three hang traces (context trace `2-trace.trace` = the share viewer's second
`browser.newContext`):

1. Every action up to and including the viewer's `waitForTimeout(800)` completes; the whole test reaches that point
   in ~17 s (passing siblings take 17-26 s). The time is not a slow step, it is one call that never returns.
2. The viewer's `Page.screenshot` never appears in the context trace at all (no `before` event): the call is stuck
   in Playwright's pre-call step, which for a traced call captures a DOM snapshot in the page.
3. The `after@` snapshot of the preceding `waitForTimeout` is referenced but never written: the page stopped answering
   snapshot evaluation during that 800 ms wait, i.e. the share viewer's renderer/main thread became unresponsive
   about 0.5-1 s after `load`.
4. Screencast frames stop ~0.3-0.6 s after the share host gets its canvas attribute; the last frame shows chart panels
   still as skeletons (the chart has not mounted).
5. The viewer's network log ends with the same pending (`status -1`) requests in all three: the Vite dep chunks of
   ECharts (`parseGeoJson-*`, `graphic-*`, `createSeriesData-*`, `customGraphicKeyframeAnimation-*`, sometimes
   `echarts_components.js`) and `src/features/panels/ui/chartTimeDataOptions.ts`. They were requested and never
   delivered over the remaining ~160 s.
6. In the same windows the other Playwright worker on that runner kept passing tests against the same Vite and
   backend, so the dev server as a whole was not down.

Precision on fact 2: `test.trace` does contain a `Screenshot` `before` (481.3 / 574.4 s); that is the EDITOR page's
screenshot, taken before the viewer's `newPage`, not the viewer's. `frontend.log` in every report is the Vite banner
only (no optimizer/reload/error line). The `?v=` hashes differ per chunk (18 distinct values in one context), so any
stale-hash argument needs a per-chunk comparison against the editor context's `1-trace.network`.

So "why does a seconds-long test reach 3 minutes": the share viewer page stops answering Playwright right as its chart
panel lazy-loads ECharts; the next traced call (`screenshot`) waits in its pre-call snapshot, before its own timeout
applies (`timeout: 0` anyway); the test timeout fires and closes the context, which is reported as `target closed`.
The root cause is NOT yet established. A busy renderer main thread does not stop the network stack from recording a
response, so the never-answered module requests (fact 5) and the unanswered snapshot (fact 3) may be one cause or two.
Hypotheses, all consistent with facts 1-6:

- (H1) **Renderer main thread hung or busy in app code** (a synchronous loop / runaway work during chart mount or
  canvas-adapted styling): product defect.
- (H2) **Vite does not deliver these chunks** (server-side, per-request stall in the dev server/optimizer), so the
  page never finishes loading its chart modules; a separate mechanism then makes snapshot evaluation stall.
- (H3) **Renderer wedged outside JS** (native/compositor/GPU, or a crashed-but-not-reported renderer).
- (H4) **Tracing-specific**: reproduces with tracing on, not with tracing off.

The CPU model of each failing runner is in the job's system-info step / `e2e-runner-shard-N` artifact; it has not yet
been tabulated.

## Goals / Non-Goals

Goals: the probe-confirmed root cause of the hang (Iron Law `systematic-debugging`), a fix at that cause, fast loud
failure if the hang ever recurs, a scroll check decided by CI-runner data, and AC-4 proof.

Non-Goals: the other eight hel2029 spec files (touch them only if the confirmed root cause lives in shared code they
use, and then say so); regenerating `e2e/shard-weights.tsv` (HEL-2152); any `.github/workflows/` edit (lane C,
HEL-2130, owns workflow files this cycle); raising `test.setTimeout` as a fix.

## Decisions

### D1. Root cause first, by probe, before any fix

The executor reproduces the hang and captures the hung page's state before changing behaviour. Required probe shape
(a throwaway spec or helper under scratch-referenced evidence, not shipped unless it becomes the guard in D3):

- Loop the share-view flow (seed, share token, new context, goto, canvas attribute, the same 800 ms wait) many times at
  2 workers, tracing on as configured, with and without CDP `Emulation.setCPUThrottlingRate` (4x is a reasonable
  stand-in for a 4-vCPU CI runner under 2 workers; state the rate used). Also run a tracing-off arm.
- Detect unresponsiveness with a bounded `page.evaluate(() => 1)` raced against a few-second timer. On a hit, every
  capture step below is itself raced against a timer, and "did not return" is a recorded outcome, never a hang of the
  probe:
  - (a) open a `CDPSession` and capture the main-thread stack (`Debugger.enable` + `Debugger.pause`, then the
    `Debugger.paused` call frames);
  - (b) list the page's pending requests and fetch each URL from the Node side (`request.get`, few-second timeout),
    recording whether Vite answers and how fast;
  - (c) record any `page.on("crash")`, and whether `evaluate` in a NEW page of the same context answers.
- Classification (no outcome is left unclassified; record the raw outcome alongside):

  | (a) pause | (b) Vite answers pending URLs | (c) new page answers | Conclusion |
  |---|---|---|---|
  | returns, frames in app code | any | any | H1 (names the function) |
  | returns, no JS frames / idle | no | any | H2 |
  | returns, no JS frames / idle | yes | any | renderer-side load stall: re-probe (pending list over time) |
  | does not return | any | no / crash event | H3 |
  | does not return | no | yes | H2 with a wedged page: re-probe |
  | does not return | yes | yes, no crash | H3, scoped to this page's renderer |
  | hits only with tracing on | | | H4 |

  "Frames in app code" includes ECharts or other `node_modules` frames reached from chart mount (still H1: a
  product-side fix such as how or when the chart mounts). "Re-probe" rows are capped by DEBUG_ATTEMPTS, then escalate
  with the evidence. State the local iteration count up front in measurements.md so a no-repro claim can be judged
  (at least 50 share-view iterations per arm locally).

- If it does not reproduce locally within a bounded effort (record attempts and counts), run the same probe on the CI
  runner class through the PR (D5) rather than guessing.
- Record the pre-fix **hit rate** (hits / iterations, with settings) in every environment where it reproduced.

Alternative rejected: shipping D2 alone. It turns 3 minutes into ~30 s of failure but leaves the flake.

### D2. The fix follows the confirmed cause

- H1 (product): fix the loop in `frontend/src` with a jest test that is red first, and add the
  `dashboard-backgrounds` spec delta (unset `skip_specs`). The e2e then needs no special handling.
- H2 (Vite does not deliver the chunks): fix the delivery (e.g. pre-bundle/warm the chart dep set so a cold context
  never triggers the stalling path, or whatever the probe shows removes it). A test-side "wait for
  `.panel-grid-card canvas` before the screenshot" is valid ONLY if the probe shows the stall is a race that resolves,
  not a permanent non-delivery (it would itself time out otherwise). If the stall is a genuine Vite defect, say so and
  name the upstream issue in measurements.md.
- H3: fix or avoid the renderer wedge the probe identifies, and state it.
- H4: fix at the tracing interaction (e.g. order of operations) and state it.
- In every branch, if a test is genuinely long, splitting (one theme/width per test, or editor flow vs share flow) is
  allowed; say which and why. A file this change grows past ~400 lines is split in this change.

### D3. A stall fails fast and loud

The **load-bearing guard** is a pre-screenshot responsiveness check on each page about to be screenshotted: a bounded
`page.evaluate` raced against a few-second timer (not a Playwright call that itself takes a traced snapshot first),
failing with a message that names the step and the page. Every `screenshot(...)` in the two files also gets an
explicit `timeout` (order of 15-30 s), but that is a **backstop only**: the CI trace shows a traced screenshot stalls
in its pre-call snapshot, before its own timeout applies, so the timeout alone may not bound the hang unless task 2.4
proves it does. This does not hide a slowdown: it converts a silent 3-minute hang into a fast, named failure.
`test.setTimeout(180_000)` may be lowered if the measured runtime allows it; it must not be raised.

The guard is proven against the real failure shape (task 2.4): a main-thread block induced in the viewer page (e.g. a
fire-and-forget `while (true) {}` started via `evaluate` without awaiting), tracing enabled as configured, must fail in
seconds naming the step. A network delay or a slow-but-answering page does not count as that proof.

### D4. Scroll budget decided by CI data against a plain baseline

- Evidence: tabulate `HEL2029-PERF {"longTasks":..,"maxMs":..}` from recent main e2e job logs (passing and failing;
  the line is printed on every run) with the runner CPU model per job, and run a CI probe that measures the same
  scroll on the gradient board AND on an otherwise identical plain-background (`NONE`) board, several passes each,
  in the same job. The plain board seeds the identical panel set and row count (the long-task observer covers the
  whole page, including chart work), so the two boards differ only in the canvas.
- If gradient is materially worse than plain on the CI runner class: real paint cost. Fix it in product code
  (the D5 pinned-fill fallback path of HEL-2029's design is the first suspect) and keep a budget that fails first.
- If gradient tracks plain within noise: replace the single-sample max with a robust statistic (e.g. median of the
  per-pass max over N passes, and/or gradient-vs-plain in the same test with a stated margin). It must still fail on a
  deliberate slowdown: prove with a committed mutation run (e.g. an init script or temporary product edit adding
  per-frame busy work or an expensive paint on the pinned fill only on the gradient board) that the new check goes
  red, and that the unmutated check passes `--repeat-each=10`.
- Keep the test's runtime close to today's (shard weight 62 s for the whole file); state the before/after.

### D5. CI-runner measurement through the PR

ci.yml has no `workflow_dispatch`; the only way onto the runner class is the PR. The executor may push the branch and
open the PR as a **draft** early to run probe commits, read their job logs, then remove the probe before the final
gate. Probe specs are new files (default median shard weight). No workflow edits. Every probe push is named in
measurements.md with its run id. Removing probes is a required task, checked by the evaluator.

### D5a. The hang fix is proven where the hang reproduced, as a rate (standing constraint C15)

**Amended 2026-12-14 by owner ruling `amend-c15`** (escalation raised after evaluation-1.md). The confirmed cause is a
Chromium 140 compositor deadlock (`cc::LayerTreeHost::WaitForProtectedSequenceCompletion`), ~1 % per share-view open
on CI, with no browser-flag mitigation, so "post-fix zero stalls" is not achievable in this change. The bar is now:
**no stall fails a test**: post-fix probe in the same environment with zero test failures over a justified count,
with the stall rate still recorded. The guard keeps its teeth: a viewer that hangs on both opens fails the test within
the bound, shown by a mutation or forced double stall; the retry stays single; no test timeout is raised. Follow-up
HEL-2158 (Low) re-measures the stall after the next Playwright/Chromium upgrade and removes the guard if it is gone.
The original wording below is kept for the record and is superseded where it says "zero hits".

Local `--repeat-each=10` (task 4.2) is AC-4 proof of stability, not proof the hang is fixed: if the hang never
reproduced locally it passes before the fix too. After the fix, run the SAME D1 probe with the same iteration count
and settings (2 workers, same throttle rate, tracing on) in every environment where the pre-fix probe hit, and show
zero hits. If the hit only appeared on CI, that is a post-fix probe push on the draft PR, run id in measurements.md.
State the iteration count and why zero hits in that many is meaningful against the measured pre-fix rate (e.g. at a
pre-fix rate p, n iterations with zero hits has probability (1-p)^n under "not fixed"; aim for <= 5 %). If the pre-fix
rate is too low to support that within the budget, escalate rather than ship.

### D6. Evidence

`openspec/changes/fix-hel2029-background-e2e-flakes/measurements.md` records: the trace facts above (re-verified, not
copied), the probe results with the confirmed cause, runner CPU models, the scroll gradient-vs-plain table, the
mutation run, and AC-4 repeat runs (local `--repeat-each=10 --workers=2` for both files, with total runtime before and
after). Red evidence is the raw runner stdout committed as `.txt` before the fix.

## Risks / Trade-offs

- [The hang does not reproduce locally] → D5 CI probe; if neither reproduces within the debug budget, escalate with
  the evidence rather than ship D3 alone as "the fix".
- [Robust scroll statistic masks a real regression] → the mutation proof in D4 is mandatory, and the plain baseline
  keeps the comparison relative to the same runner.
- [Early draft PR CI spend and noise for other lanes] → probes are few and short; each push supersedes the previous
  run (PR concurrency group cancels in-flight runs).
- [Shared helper edits ripple into the other eight hel2029 specs] → any helper change runs the whole family once.

## Migration Plan

Test and (possibly) frontend change only; nothing to deploy beyond the normal merge.

## Open Questions

None that change the approach: which of H1-H3 holds is resolved by the D1 probe, and D2 already fixes the response to
each.
