## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 33ca086cb7a7d7080510400448a3464b86378ab5 (the change dir is untracked; artifacts read from disk).

### What I verified (with evidence)

- **The cited lines are real.** `e2e/support/state-surface-contrast-guard/routes.ts:40-41` and
  `e2e/support/state-surface-contrast-guard-narrow.ts:97-98` are a plain `page.goto(route)` followed by
  `toHaveAttribute("data-theme", theme)` on the default window. `cell.ts:139-142` is the `newCell` init-script theme,
  a plain `goto("/dashboards")`, then `assertTypeStyleActive` (`typeStyle.ts:36`, `data-type-style`, default window)
  and the dashboard button.
- **`frontend/app.html` sets no `data-theme`.** Its only inline script writes type style, density, motion and canvas from
  the `helio-appearance` cache. The entry is `<script type="module" src="/src/main.tsx">` at line 69.
- **Theme and `auth/me` really are written in the same commit, and the order is safe.** `main.tsx:116-124` renders
  `StrictMode > BrowserRouter > Provider > ThemedApp > ThemeProvider > OverlayProvider > App`, with no Suspense
  above `App`. `ThemeProvider.tsx:107-111` writes `dataset.theme` in a `useEffect`. `App.tsx:338-347` dispatches
  `rehydrateAuth()` in a `useEffect` whenever status is `"idle"` (the initial state, `authSlice.ts:49`) and the path is
  not the public viewer path. Every guard route (`constants.ts:96-114`) is an eager route; the only `lazy()` routes
  are proposal review and admin (`AppRoutes.tsx:35-56`). So both effects belong to the first commit on every guard route.
  Passive effects run child-first, so App's dispatch runs before ThemeProvider's effect. Both still run in one
  synchronous flush, though. Playwright learns of the request through CDP, after that task has ended, and a locator
  read cannot interleave with a running task. So when the test sees the request issued, `data-theme` is already set.
  **The request (not the response) is the right signal for `data-theme`.** Every `goto` is a full document load, which
  gives a fresh store in `"idle"`, so the request is issued on every navigation the guard makes.
- **`data-type-style` (newCell's first assertion) is also first-commit in the default run.** `useAppearanceState.ts:48-65`
  seeds state from `readAppearanceCache()` and applies it in a `useLayoutEffect`. For `HEL1572_TYPE_STYLE=mono`, the
  value depends on the `auth/me` *response* (it is adopted when status becomes authenticated). The dashboard button
  depends on the `auth/me` response and `GET /api/dashboards`.
- **Which build the guard runs against.** `playwright.config.ts:170-183` shows untagged specs run only in the `dev`
  project (the Vite dev server). The `prod-build` project runs only `@prod-build` tests. So D3's "if CI e2e uses the
  prod build" condition is already settled: it does not, for this guard.
- **Precedent.** The HEL-1850 and HEL-1988 archives exist. Their pattern pairs the pre-registered wait with
  `goto(..., { waitUntil: "commit" })` (HEL-1988 design.md line 3). This design does not say which `waitUntil` its
  helper uses.
- **Scope.** The plan keeps HEL-2110 and HEL-2112 out, and no task touches populations, thresholds or the backdrop read.
  Including newCell's first `goto` is justified for `data-theme`/`data-type-style` (the same first-commit window).
  `focus-presence-guard.spec.ts` does **not** use `newCell` (its own `goto`s are at lines 168, 270 and 275), so its
  listing under Impact is moot.
- **No placeholders or TODO/TBD** in the proposal, design or tasks.

### Verdict: REFUTE

The signal choice is sound. What is not sound yet is the plan for proving it: as written, the forced-slow-boot test and
mutation (b) cannot produce the red they claim.

### Change Requests

1. **D3: neither listed slow-boot mechanism can turn the old pattern red. Name one that delays boot *after* `load`.**
   - With `page.goto`'s default `waitUntil: "load"`, everything up to and including the entry module's evaluation is
     inside `goto`. Module scripts are deferred and must run before `DOMContentLoaded`, and so before `load`.
   - "Route-delaying a request the first commit depends on" has only one kind of target: module requests. The first
     commit depends on no API request, because `auth/me` is issued *by* it. Delaying a module delays `load`, so `goto`
     absorbs the delay and the 5 s `data-theme` window never starts early.
   - "An init script that holds the main thread before the entry module runs" runs at document start, so it also
     delays `load`.
   - Both would leave the old pattern green (or fail at the 30 s test timeout, which is not the defect).
   - Revise D3 to:
     - state what can actually still be outstanding when the assertion starts: React's scheduler-task render/commit
       and passive-effect flush (scheduled by `createRoot().render`, with no guaranteed order relative to the `load`
       task), or a document re-navigation such as a Vite full reload;
     - choose a mechanism that delays that stage past 5 s and under 30 s. One example: intercept the `app.html`
       document response and replace the entry tag with a script that imports `/src/main.tsx` a fixed time after
       `load`.
   - Require the red evidence to show the failure is the `data-theme` expect timing out at 5000 ms, not a `goto` or
     test timeout.
2. **D3/task 2.3: mutation (b) has no condition that kills it.** In the forced-slow case, `auth/me` is issued after
   `load`, so a `waitForRequest` registered after `goto` still sees it, and mutation (b) survives. Late registration only
   misses the request when it is issued before `goto` resolves, which is the normal-speed boot. Revise to:
   - state the helper's `waitUntil` explicitly (`load`, or `commit` per HEL-1850), and why;
   - have the probe (task 1.1/1.2) record whether `auth/me` is issued before or after `load` in a normal boot;
   - name the test or condition that turns (b) red. For example, a second, normal-speed case in the spec that asserts
     the helper resolves in well under 30 s. Alternatively, if the probe shows (b) cannot be killed deterministically,
     say so and drop it with that reason instead of recording a "red" that never came.
3. **D1: the recorder must be able to see a document re-navigation.** The design names a Vite dependency-optimisation
   reload as a possible late stage. An in-page init-script recorder loses its state on reload, so it cannot name that
   stage. Add test-side marks for main-frame navigations and `load` events (for example `page.on("framenavigated")` and
   `page.on("load")` with timestamps and a count).
   - If a reload is the late stage, the first boot's `auth/me` request satisfies a request-wait registered before
     `goto`. The design's contingency ("signal moves") must then say the wait has to bind to the *final* document's
     request, or use a different signal.
4. **Tasks 2.4 / D5: fix a minimum repeated-green count, tied to the probe.** "State the count" lets a two-run loop
   satisfy AC3. Set a floor in the design, for example:
   - at least 20 sequential runs of the probed spec file under the condition that produced reds;
   - if nothing reproduced, at least as many runs as the probe made without a red, labelled as non-discriminating.

   Also state that when the base cannot be made red under the capped load, the forced-slow test (CR1) is the evidence
   that discriminates, and the repeated greens are only a non-regression check.

### Non-blocking notes

- D3's prod-build clause can be settled now: the guard runs only in the `dev` project (`playwright.config.ts:170-183`).
  The new spec must stay untagged (no `@prod-build`), so it runs where the guard runs.
- Drop `focus-presence-guard.spec.ts` from Impact and task 2.4, or keep it only as a stated, unrelated regression run.
  It does not reach `newCell`.
- After newCell's request-wait, the dashboard-button assertion (and `data-type-style` under the mono variant) still
  spends one default 5 s window on the `auth/me` response, `GET /api/dashboards` and a render. That is consistent with
  the HEL-1850 "assertion keeps its own window" rule, but the design should say it plainly instead of claiming the
  newCell window is fully covered.
- The design's ordering statement ("both effects belong to the first commit") is correct. It could add that App's
  effect runs before ThemeProvider's in the same synchronous flush, which is why "request observed" implies "theme set".
