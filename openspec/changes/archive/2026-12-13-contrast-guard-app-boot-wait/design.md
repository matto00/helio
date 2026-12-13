## Context

See proposal.md (Why). Ground truth on main 33ca086cb:

- `frontend/app.html` (the SPA shell for every non-landing path) carries no `data-theme`; `frontend/index.html` (the
  landing page at `/`) sets it from an inline script, but the guard never navigates to `/`.
- `frontend/src/main.tsx` renders `ThemeProvider` at the root; `ThemeProvider`'s `useEffect` writes
  `document.documentElement.dataset.theme` on first commit. `App.tsx`'s mount effect (line ~338) dispatches
  `rehydrateAuth()`, which issues `GET /api/auth/me` (`authService.ts:42`). Both effects belong to the first commit, so
  the `auth/me` REQUEST being issued is evidence the first commit has happened (to be confirmed by the probe, D1).
- The cells: `newCell` (`state-surface-contrast-guard/cell.ts`) logs in over the API, stores the theme with an init
  script, `goto("/dashboards")` (cold boot), then `assertTypeStyleActive` (`data-type-style`, default window) and the
  dashboard button (default window). `routes.ts:40-41` and `narrow.ts:97-98` then `goto(route)` and assert
  `data-theme` (default window). Every window covers boot plus render.
- HEL-1850 (c1856b5ec, archive `2026-12-05-fix-home-shelf-e2e-flake`) and HEL-1988 (archive
  `2026-12-05-bound-boot-wait-commit-specs`) set the pattern: register `page.waitForRequest`/`waitForResponse` on the
  app's own precondition request BEFORE `goto`, bound it at 30 s (`APP_BOOT_TIMEOUT_MS`), fail with a message naming
  the late stage, leave the asserted check on its default window. No generic shared helper exists: the wait lives in
  `homeLoadProbe.ts` (`gotoHomeAndAwaitDashboards`, Home-specific) and inline in `hel1633-panel-grid-ready.spec.ts`.
  `e2e/support/cpuThrottle.ts` (`maybeThrottleCpu`, `HEL1651_CPU_THROTTLE=N`) is the CDP throttle; `homeBootTimeline.ts`
  is a Home-specific read-only recorder.

## Goals / Non-Goals

**Goals:** AC1 reproduction with run counts and the late stage named; AC2 the cells wait on the boot signal, not a
fixed window; AC3 repeated green runs under the same condition; a forced-slow-boot guard that is red on the old wait.

**Non-Goals:** see proposal.md Non-goals. Not generalising every e2e spec's boot wait (HEL-1988 audited those).

## Decisions

1. **Probe before fix (binding).** Before changing a wait, run a guard spec file with a read-only boot recorder (an
   init script noting `document-start`, `DOMContentLoaded`, `load`, the first non-empty `#root`, and the first moment
   `html[data-theme]` is set, plus test-side marks for commit, the `auth/me` request/response and the assertion start)
   so a red run names the late stage. The recorder also takes test-side marks for every main-frame navigation
   (`framenavigated`) and every `load` event, because an in-page recorder cannot see a Vite reload; if a reload is the
   late stage, the wait must bind to the FINAL document's request and design.md is updated before coding. Conditions, in order, recording runs/failures for each: (i) the CDP throttle
   (`HEL1651_CPU_THROTTLE=4`, then 6) on the cell's page — no host CPU load; (ii) host load capped at two
   `nice -n 19` busy loops each under `timeout 600`, started/stopped by exact PID in the same command sequence, plus the
   spec at `--workers=2`. Pick the smallest guard spec file that reaches the cited lines (the narrow 390 or one
   routes file), not the whole guard. Never more than 2 Playwright workers total; sequential runs only.
   - If neither condition reproduces it, say so with run counts and rely on D3's forced-slow-boot test plus reasoning
     (the driver's fallback); do not escalate load further.
2. **The signal: the app's first-commit evidence, `GET /api/auth/me` issued (default), probe-confirmed.** One small
   helper, `e2e/support/appBootWait.ts`: `gotoAndAwaitAppBoot(page, url)` registers
   `page.waitForRequest(GET .../api/auth/me, { timeout: APP_BOOT_TIMEOUT_MS = 30_000 })` before `page.goto(url)`, and
   on timeout throws `the app never issued GET /api/auth/me within 30000 ms of navigating to <url> (app boot is late)`.
   The callers then assert `data-theme` / `data-type-style` / the dashboard button on their default windows, unchanged.
   - Request, not response: the theme effect runs in the same commit as the request is issued, so the response's
     latency (backend under load) is not part of what the theme wait needs. If the probe (D1) shows `data-theme` is set
     materially after the request (e.g. a Vite dep-optimisation reload between them), the signal moves to the stage the
     probe names and this decision is updated in design.md before coding (recorded under Planner Notes).
   - Alternative rejected: `toHaveAttribute("data-theme", theme, { timeout: 30_000 })` — a longer fixed window, the
     thing the ticket and brief rule out; it also cannot say which stage was late.
   - Alternative rejected: reuse `gotoHomeAndAwaitDashboards` — it is Home-only (`/home`, `GET /api/dashboards`);
     the guard navigates to 8+ routes. The new helper is generic; `homeLoadProbe.ts`/`hel1633` stay untouched.
3. **Forced-slow-boot guard test.** What can still be outstanding when the old `data-theme` assertion starts (after
   `goto`'s default `waitUntil: "load"`) is React's render, commit and effect flush, which `createRoot().render`
   schedules with no guaranteed order against `load`, or a document re-navigation (e.g. a Vite reload). A delayed
   module request or a main-thread-holding init script delays `load` itself, so `goto` would absorb it and the old
   pattern would NOT go red: both are rejected. Mechanism: the spec `e2e/hel2111-contrast-guard-boot-wait.spec.ts`
   intercepts the `app.html` document response (`page.route` + `route.fetch()`), replaces the entry
   `<script type="module" src="/src/main.tsx">` with an inline module that imports `/src/main.tsx` a fixed 7 s after
   `load`, and stores the theme `dark` (only the React effect can set it). So the app boots after `goto` resolves,
   past 5 s and well under 30 s. The old pattern (plain `goto` then default-window `toHaveAttribute`) must be red, and
   the red evidence must show the 5000 ms `data-theme` expect timing out, not a `goto` or test timeout; the helper must
   be green. The spec stays untagged: untagged specs run only in the `dev` Playwright project (Vite dev server), so
   there is no prod-build variant. One test, kept fast (well under the shard median).
   - Helper navigation: `gotoAndAwaitAppBoot` keeps `goto`'s default `waitUntil: "load"` (the cells' current
     navigation, unchanged), with the request wait registered before `goto`.
   - Mutations: (a) the helper without the boot wait — must be red in the forced-slow test. (b) the wait registered
     AFTER `goto`: in the forced-slow case the request comes after `load`, so (b) survives there. The probe (D1)
     records whether `auth/me` is issued before or after `load` in a normal (unthrottled) boot. If it is issued before
     `load` on a normal boot, add a second, normal-speed test in the same spec that kills (b) (late registration then
     times out); if not, (b) is not killable by any deterministic case and is dropped, with that reason recorded in
     `evidence-guard-red.txt`, and registration order is held by review only.
4. **Where it applies.** `routes.ts` (route goto), `narrow.ts` (route goto), `cell.ts` `newCell`'s `/dashboards`
   goto, and (final-gate round 1) `state-surface-contrast-guard-overlays-chrome.spec.ts`'s overlays cell (second
   navigation to `/dashboards`, line 44) and chrome cell (line 129), the only two other `data-theme` assertions in the
   guard; its other plain `goto`s (`/sources`, `/pipelines`, `/connectors`, `/chat`, `/settings`, later `/dashboards`)
   assert no `data-theme`, only element-visibility readiness on their own windows, so they are left.
   `e2e/focus-presence-guard.spec.ts:275-276` has the same plain-goto-then-`data-theme` shape but is a different guard
   not named by the ticket: out of scope, a follow-up candidate. All three are the same cold/warm-boot window inside one cell; leaving `newCell` would move the flake one line
   up. Stated plainly: after `newCell`'s request wait, the dashboard-button assertion still spends one default 5 s
   window on the `auth/me` response, `GET /api/dashboards` and a render (and `data-type-style` in the mono run waits on
   the server preference); this change bounds the boot, not those. No other guard behaviour changes: same URLs, same readiness gates (`awaitReady`, seeded-text checks), same
   `waitForTimeout(200)` settle, same populations.
5. **Evidence.** Committed `.txt` in this change dir: `probe.txt` (conditions, run counts, timelines of any red),
   `evidence-base-red.txt`, `evidence-guard-red.txt` (forced-slow test vs old pattern + mutations),
   `evidence-fix-green.txt` (the repeated runs, with the count and condition). Repeated greens: at least 20 runs of
   the probed guard spec file under the condition that produced reds. If the base never goes red, the greens are
   labelled non-discriminating and the forced-slow test (D3) is the real proof. Scratch in the main checkout's
   `.concertino/scratch/HEL-2111/`. Red evidence committed before the implementation commit (C12).
6. **File length.** No file created or grown past ~400 lines (`narrow.ts` is 215, `routes.ts` 156, `cell.ts` 182).

## Risks / Trade-offs

- [The 30 s wait masks a real boot regression] → bounded and messaged; a genuine stall still fails, naming the stage.
- [Late registration misses a fast `auth/me`] → registered before `goto`; mutation (b) proves the test catches it.
- [`auth/me` is not issued on some route's boot (e.g. a cached rehydrate)] → the probe checks every route the guard
  visits issues it on each fresh navigation; if one does not, that route uses the probe-named signal instead.
- [Host load hurts other lanes] → CDP throttle first; host load capped at 2 busy loops, exact-PID stop, never left
  running at hand-back.
- [Guard specs are long] → run the smallest file reaching the cited lines for probes; the full set of guard specs once
  green at the end (2 workers), chunked under the 600 s Bash timeout.

## Planner Notes

- Self-approved: `skip_specs: true` (test-only, HEL-1850/HEL-1988 precedent); `newCell` included (D4) as the same
  defect in the same cell, not HEL-2110/2112 scope.
