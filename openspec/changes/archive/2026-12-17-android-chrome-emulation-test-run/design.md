## Context

`notes/mobile-pwa-handoff.md` §6 lists seven checks; items 4 (layout corruption), 5 (sizing) and 6 (switcher) are the
"6.4/6.5/6.6" of the ticket (numbered list items, not sub-headings). Ground truth on main (e8d8bc2b0):

- `frontend/src/pwaConfig.ts`: manifest `display: standalone`, `start_url: /home`, `theme_color` and
  `background_color` both `#f4f2ed` (light only), icons 192, 512 and maskable 512. No `beforeinstallprompt` handler
  exists anywhere in `frontend/src`; Chrome's own install UI depends on the manifest plus a registered service worker.
- `frontend/app.html`, `frontend/index.html`: two `theme-color` metas keyed on `prefers-color-scheme`. The in-app theme
  (`ThemeProvider`) is not tied to them.
- `PanelKind`: output, text, markdown, image, divider, form, group. Phone stack: `ui/grid/MobilePanelStack.tsx`,
  heights `mobilePanelHeights.ts` (an output panel is capped at `60dvh` whatever it renders). `BottomNav` is hidden at
  >=768px, and at >=768px `DesktopPanelGrid` (React Grid Layout) mounts: Pixel 7 landscape is 915px wide.
- Sideways overflow scrolls inside `.app-content` (`overflow-y: auto`, `App.layout.css`), never the document.
- `useStoredLayoutRepair.ts` writes the layout at any width when a stored breakpoint is missing or lacks a live panel
  (the one deliberate exception to the phone no-write rule). Auto-save runs every `AUTO_SAVE_INTERVAL_MS` = 30 s.
- CI's `check:e2e-evidence-paths` scans every file under `e2e/`: screenshot paths must be built with `evidencePath(`
  and no file may name `openspec/`. Playwright 1.55 resolves `globalSetup`, `globalTeardown` and `webServer` relative to
  the config file's own folder.

## Goals / Non-Goals

**Goals:** run every §6 step emulation can honestly run, against a production build; give each a status of PASS,
FAIL, OBSERVED (recorded, cannot fail), JUDGMENT (owner reads the screenshot) or NEEDS-REAL-DEVICE; turn every defect
into a triage-ready entry.

**Non-Goals:** fixing defects; a CI guard; claiming any NEEDS-REAL-DEVICE step passed.

## Decisions

**D1. On-demand runner CI cannot pick up.** `e2e/device-plans/hel450-android-chrome.devplan.ts` plus a config at the
repo root, `playwright.devplan.config.ts`, beside `playwright.regression.config.ts`, so every inherited relative path
(global setup/teardown, the web-fonts `webServer` command) still resolves. It spreads the base config and overrides:
`testDir: ./e2e/device-plans`, `testMatch: /\.devplan\.ts$/`, `testIgnore: []`, one project `android-chrome` with
`devices["Pixel 7"]` and `serviceWorkers: "allow"`, workers 1, timeout raised for the 35 s waits, and the list + JSON
reporters (JSON path from `HEL450_REPORT`). `e2e/tsconfig.json` includes the new config. `*.devplan.ts` is outside the
base default match, so CI (`e2e-shard.mjs` discovers through the base config), a bare `npm run e2e` and
`check:e2e-prod-build-projects` never see it. Rejected: a config inside `e2e/device-plans/` (paths break); the
openspec change (unlinted; imports break on archive); `@prod-build` (CI runs it; that project blocks workers).

**D2. One test per plan step; the runner's verdict is the step's verdict.** A failed assertion is a FAIL row, never
softened with `test.fail` or try/catch. OBSERVED and JUDGMENT steps attach their measurements and do not assert.
NEEDS-REAL-DEVICE steps are `test.skip` with a reason starting `NEEDS-REAL-DEVICE:` so they appear in the report.
Every test uses a fresh browser context (no service-worker state leaks) and attaches screenshots, console messages and
failed or 4xx/5xx requests. Screenshot paths are built with `evidencePath(`; the files are copied from there.

**D3. Production build, lane DB.** `npm --prefix frontend run build`, `vite preview --port DEV_PORT --strictPort` from
`frontend/`, backend keyless on `helio_hel450` per the driver brief's C1/C14 exception. Record `npx playwright
--version`, `browser.version()`, the emulated UA and the head SHA. An EMULATED PASS means desktop headless Chromium
with the Pixel 7 descriptor, not Android Chrome; results.md says so at the top.

**D4. Matrix.** Pixel 7 portrait (412x915) and landscape (915x412), light and dark (`colorScheme` plus the in-app theme
set the way existing phone specs do).

**D5. Seed.** One dashboard ("all kinds") with: output panels showing a metric, a chart and a table (the table's source
has enough columns to overflow 412px), text, markdown long enough to exceed any cap, image, divider, form, and a group
with a child. Stored layout complete for lg/md/sm/xs and containing every panel. Two more dashboards for the switcher.

**D6. Steps and what each asserts** (§6 item in brackets):
1. [1] The preview build answers; `prod-build` markers present; no console error on first load. EMULATED.
2. [2] Password login through the UI lands on Home. The Google sign-in button renders and targets
   `/api/auth/google`: EMULATED. The OAuth round trip: NEEDS-REAL-DEVICE.
3. [5] Sizing, per kind, numeric: table scroller `scrollWidth > clientWidth` while `.app-content` `scrollWidth <=
   clientWidth`; markdown has no descendant with overflow auto/scroll and `scrollHeight > clientHeight`; every panel
   renders. Metric whitespace (content box height / card body height) and chart canvas aspect ratio are recorded as
   JUDGMENT with screenshots. Both orientations and themes.
4. [2] Rotate with the dashboard open: portrait, landscape, portrait; no crash, panels present, step 3's numeric checks
   hold in each.
5. [4] Layout corruption: open the dashboard once, attribute any `useStoredLayoutRepair` write as expected, then GET the
   stored layout (all breakpoints). Rotate portrait-landscape-portrait while open; background via CDP
   `Page.setWebLifecycleState` frozen/active or a second page, asserting `document.visibilityState` reached `hidden`
   (if not observable, that sub-step is NEEDS-REAL-DEVICE); wait 35 s; reload; GET again. Assert byte-identical JSON and
   no layout PATCH/POST in the network log after the attributed repair.
6. [6] Switch between three dashboards using only in-app UI, never `page.goto`, in portrait (bottom nav, title sheet)
   and landscape (desktop chrome).
7. [3, in-tab] Back is never a trap: history back from a dashboard, an open sheet and a nested route returns to the
   previous screen. Nav reaches every bottom-nav section. Light/dark and accent: screenshots per theme, JUDGMENT.
8. Manifest: fetch the linked manifest; assert name, `display: standalone`, `start_url`, icons reachable at their
   declared sizes, maskable present. `theme_color`/`background_color` values: OBSERVED.
9. theme-color metas under each `colorScheme`, and with an in-app theme that differs from the OS: OBSERVED.
10. Service worker registers and controls the page: EMULATED assertion. `beforeinstallprompt` fired or not: OBSERVED.
11. NEEDS-REAL-DEVICE rows: install prompt / A2HS / WebAPK, standalone launch, icon and splash, safe-area insets, URL-bar
    collapse vs the `60dvh` output cap, the Android back gesture in standalone, the real keyboard on login and form
    inputs, Chrome remote-debugging capture.
12. [7] Lint, prettier, e2e typecheck and the e2e static checks pass on the new files (task 2.6).

**D7. Red proof per probe.** Each assertion that can fail is shown failing from a page-level perturbation, not a mutated
assertion: an injected wide element (step 3 sideways), a forced nested scroller on the markdown body (step 3), a layout
PATCH issued between the two GETs (step 5), a back navigation pushed to a trap route (step 7). Runner output saved
verbatim by redirect, perturbation reverted, not committed in the runner.

**D8. Results and evidence.** `results.md`: environment, the status legend, per-step table (step, §6 item, profile,
theme, orientation, status, evidence ref), defects (ID, BUG / Medium+ / MINOR, repro, expected vs actual, screenshot,
suspected file, iOS divergence where known), and the owner's real-device checklist. The JSON report and full
screenshots go to `.concertino/runs/HEL-450/evidence/` via `persist-evidence.sh`, cited by durable path; only defect
screenshots and the §6 item 5 set are committed under the change's `evidence/`. The orchestrator raises each defect to
the driver as follow-up triage; the driver files them.

## Risks / Trade-offs

- Emulation is not a phone (no keyboard, install UI, WebAPK, dynamic toolbar): those are NEEDS-REAL-DEVICE rows.
- A FAIL row is the record of a defect, not a lane failure; product code is never edited to turn it green.
- Shared Playwright MCP browser: the runner launches its own browser.

## Gate-Chain Implications Checklist

Added at Delivery: `check-gate-chain-change.sh` classifies `e2e/tsconfig.json` as gate-chain-touching, because the
pre-commit hook runs `npm run check:e2e-types` (`tsc --noEmit -p e2e/tsconfig.json`). The change adds one entry,
`../playwright.devplan.config.ts`, to its `include` list.

- **What does it execute?** Nothing new. `tsc --noEmit` reads the config and type-checks one more file, the new root
  `playwright.devplan.config.ts`. A JSON config is not executable; the helper's transcript records exit 126 for that
  reason, so it is not evidence of hook behaviour on its own. The real evidence is the hook-shaped run below.
- **What environment does it inherit, and from where?** The hook's environment, as for every other `npm run` step:
  git's `GIT_DIR`/`GIT_INDEX_FILE` from a linked worktree. `tsc` reads neither; it resolves paths from the
  `-p e2e/tsconfig.json` argument relative to the working directory.
- **Does it write anything outside its own sandbox?** No. `--noEmit` writes no output files, and the new entry only
  widens what is read.
- **Does it behave differently from a linked worktree than from a main checkout?** No. Measured: `npm run
  check:e2e-types` run in this linked worktree with `GIT_DIR` and `GIT_INDEX_FILE` set to the worktree's git dir
  exited 0, and `git rev-parse --is-bare-repository` was `false` before and after
  (`.concertino/runs/HEL-450/evidence/.concertino/gate-chain-isolation-evidence/e2e__tsconfig.json.hook-shaped-check-e2e-types.txt`).
- **What happens on its first run?** `tsc` type-checks `playwright.devplan.config.ts` along with the rest of `e2e/`. If
  the file did not exist, `tsc` would fail with a missing-file error; it is added in the same commit.

## Planner Notes

- Self-approved: runner location (D1), `skip_specs: true`, committing a subset of screenshots.
- Premise drift (minor): stale `MobilePanelStack.tsx` path; `beforeinstallprompt` not wired anywhere.
- Design round 1 REFUTE (9 items) addressed here: config location, evidence paths, `.app-content`, seed and numeric
  checks, item 4 procedure, per-probe red proof, statuses, §6 coverage map, triage handoff.
