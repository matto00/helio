## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed worktree HEAD `e8d8bc2b070d757793ae90ff8b84806c42fe6a66` (branch `task/android-chrome-device-test/HEL-450`).
The change dir is untracked: ticket.md, proposal.md, design.md, tasks.md and .openspec.yaml (`skip_specs: true`).

### What I verified (with evidence)

- **Owner ruling.** It is quoted verbatim in the driver brief (`.concertino/scratch/driver/prompts/p450.txt`, "Emulation lane (Recommended)"), and ticket.md restates it faithfully. Google OAuth as NEEDS-REAL-DEVICE goes slightly past the ruling's two examples. It is consistent with handoff §8, which leaves OAuth in standalone as an open real-device question.
- **Premise claims.** `pwaConfig.ts:24-36`: display standalone, start_url /home, theme/background `APP_BG_LIGHT`, 192/512/maskable icons. `app.html:36-37` and `index.html:13-14`: two theme-color metas keyed on prefers-color-scheme. `git grep beforeinstallprompt -- frontend/src` returns nothing. `PanelKind` is at `panelConfigs.ts:1` (7 kinds). All of these match design.md Context.
- **Q1, CI exclusion.** It holds. Base `playwright.config.ts` has `testDir: "./e2e"` and the default testMatch. CI discovery is `scripts/e2e-shard.mjs` over `playwright test --list` with the base config (ci.yml, "Playwright discovery via config glob + testIgnore"). A `*.devplan.ts` file is never discovered.
- **Q1, spreading the base config from `e2e/device-plans/`.** This is **not sound as written**. Playwright 1.55.1 `common/config.js:69-70` resolves `globalSetup`/`globalTeardown` with `resolveScript(s, configDir)`. That function (`config.js:249-256`) falls back to `require.resolve(id, {paths:[configDir]})`, which throws on a missing file. `plugins/webServerPlugin.js:57` defaults the webServer `cwd` to `configDir`. The base config's `"./e2e/support/userRegistry.globalSetup.ts"`, `"./e2e/support/webFonts.globalSetup.ts"`, both teardowns, and `node e2e/fixtures/web-fonts/server.mjs` would therefore resolve under `e2e/device-plans/e2e/...`, and the config would fail to load. The existing precedent, `playwright.regression.config.ts`, sits at the repo root, which is why its spread works.
- **Q1, the e2e-wide CI scans cover any file under `e2e/`.** `scripts/check-e2e-evidence-paths.mjs` (ci.yml:154), `check-e2e-user-cleanup.mjs` (ci.yml:158) and `check-e2e-guard-boot-wait.mjs` all walk every `.ts/.mts/.js/.mjs` under e2e/, and `e2e/tsconfig.json` includes `**/*.ts`.
  - check-e2e-evidence-paths fails any `.screenshot({path})` not built by `evidencePath(`, which resolves to the worktree's `e2e-evidence/HEL-450/`. It also fails any `openspec/` reference in e2e source.
  - D1/D6 send screenshots straight to the main checkout's `.concertino/runs/HEL-450/evidence/` and the change's `evidence/`. That conflicts with this check, and task 2.6 does not list it.
- **Q2, the "body never scrolls sideways" probe (D5.3).** `frontend/src/app/App.layout.css:36-41` gives `.app-content` `overflow-y: auto`, so its overflow-x computes to auto. Horizontal overflow from a panel therefore scrolls `.app-content`, not the document, and `document.documentElement.scrollWidth <= clientWidth` stays true while the real defect is present. As specified ("the body"), the probe is evidence-shaped non-evidence.
- **Q2, §6 item 5 (sizing).** `mobilePanelHeights.ts` (HEL-909 doc comment) says an `output` placement's rendered content (metric/chart/table/collection/timeline/markdown) is invisible to the height policy. Every output gets the same capped, internally scrolling treatment. That is exactly where "a metric panel is mostly whitespace" and "a chart is squashed" would come from.
  - D5.3 seeds one panel per `PanelKind`, which means one `output`. A single output cannot exercise the metric, chart and table checks that §6 item 5 names.
  - "Mostly empty" has no measurable definition, and "no chart is squashed or stretched" is missing from D5.
  - The table check is vacuous unless the table actually overflows 412px. The markdown check is vacuous unless the content is long.
- **Q2, §6 item 4 (layout corruption).** Four problems:
  - **Repair on open.** `useStoredLayoutRepair.ts:1-13` is "the ONE deliberate exception to the HEL-301 phone-width no-layout-write guarantee". It fires at every viewport width when a stored breakpoint is bad or is missing a live panel. An API-seeded dashboard with an incomplete layout would get a legitimate repair POST on first open, and the byte check would then report a false defect.
  - **Landscape mounts the desktop grid.** Pixel 7 landscape is 915px. That is ≥768, so `DesktopPanelGrid` (React Grid Layout) mounts on the phone. That is §4.1's own hazard ("RGL fires onLayoutChange on mount and on every width/breakpoint change"), yet D5.5 never rotates while the dashboard is open.
  - **Wait is shorter than auto-save.** D5.5's "wait" is unbounded, while auto-save is `AUTO_SAVE_INTERVAL_MS = 30_000` (`usePanelUpdatesFlush.ts:40`).
  - **Fake backgrounding.** A `page.evaluate`-dispatched `visibilitychange` leaves `document.visibilityState === "visible"`, so the app's real handlers (`tabsBrowserTriggers.ts:88-89`) see no hide. That is fake backgrounding.
- **Q2, §6 item 6 (switcher).** `BottomNav.tsx` doc: it is hidden at ≥768px, so landscape Pixel 7 uses the desktop chrome. D5.6 does not say which orientation it runs in.
- **Q3, split overclaims.**
  - Steps 8 and the `beforeinstallprompt` half of step 9 are recordings by design ("not asserted blindly"). The step table has only PASS/FAIL/SKIP, so a test that cannot fail would show as PASS.
  - Several real-device-only properties get no NEEDS-REAL-DEVICE row and could be implicitly covered by an EMULATED PASS:
    - safe-area insets (`env()` is 0 in emulation);
    - URL-bar collapse changing `dvh` (the output cap is `60dvh`);
    - the Android back gesture in standalone.
- **Q4, AC coverage.**
  - §6 items 1 and 7 are not mapped to rows.
  - The in-tab sub-checks of §6 item 3 are not planned: nav works, back is never a trap, light/dark and accent correct. Only the standalone-only parts go to NEEDS-REAL-DEVICE.
  - The AC "raised to the driver as follow-up triage" has no task in tasks.md.
- **Red proof (task 2.4).** Mutating an assertion only proves the reporter records a failure. It does not prove that any §6 probe can detect its defect.

### Verdict: REFUTE

The runner location and CI isolation are the right idea, and the overall decomposition is sensible. But the config as specified does not load, the evidence route breaks a CI-gated scan, and the plan's three load-bearing §6 measurements (items 4, 5 and 6) would each pass vacuously or for the wrong reason.

### Change Requests

1. **D1 config location or paths.** Pick one of these:
   - Put the device-plan config at the repo root (`playwright.devplan.config.ts`, mirroring `playwright.regression.config.ts`, and add it to `e2e/tsconfig.json` `include`).
   - Rebase every relative path the spread inherits: `globalSetup`, `globalTeardown` and `webServer.cwd`/command, using `path.resolve(__dirname, "../..")`.

   Add a task that runs `--list` with the device-plan config and proves it loads and lists exactly the devplan tests. Keep task 2.5 for the base config.
2. **Evidence routing (D1/D6, task 2.6).**
   - Screenshots go through `evidencePath("HEL-450", <file>)` (worktree `e2e-evidence/HEL-450/`). The executor copies them afterwards to `.concertino/runs/HEL-450/evidence/` and to the change's `evidence/`.
   - The JSON reporter path comes from an env var. No e2e source may name `openspec/`.
   - Add `npm run check:e2e-evidence-paths`, `npm run check:e2e-user-cleanup` and `npm run check:e2e-guard-boot-wait` to task 2.6.
3. **Sideways-scroll probe (D5.3/D5.4).** Assert `scrollWidth <= clientWidth + 1` on `.app-content` (the real scroller, `App.layout.css:40`) as well as on `document.documentElement`. Record both numbers.
4. **§6 item 5 seed and probes (D5.3, task 2.2).**
   - Seed one `output` panel per rendered content kind the app supports, at least metric, chart and table, in addition to the other six PanelKinds. The table must have enough columns to overflow 412px, and the markdown must be long enough to exceed any cap.
   - Define each check numerically:
     - **Table:** the table's own scroller has `scrollWidth > clientWidth` (overflow exists) while `.app-content` does not scroll sideways.
     - **Markdown:** no descendant of the markdown panel has computed overflow auto/scroll with `scrollHeight > clientHeight`.
     - **Metric whitespace:** a stated threshold, for example content bounding-box height / card body height.
     - **Chart:** a canvas aspect-ratio band.
   - Where a threshold is a taste call (metric whitespace, chart squash), label the row JUDGMENT (owner screenshot) instead of PASS.
5. **§6 item 4 (D5.5).** Specify all of the following:
   - (a) The seeded layout is complete for lg/md/sm/xs and contains every panel. Take the "before" GET only after the first open, and record any repair POST from `useStoredLayoutRepair` separately as expected behaviour, not corruption.
   - (b) While the dashboard is open, rotate portrait → landscape (915px, the desktop RGL grid mounts) → portrait.
   - (c) Wait longer than `AUTO_SAVE_INTERVAL_MS` (30 s), for example 35 s, before reloading.
   - (d) Background with a mechanism that really changes `document.visibilityState`, for example CDP `Page.setWebLifecycleState` frozen/active or switching to a second page, and assert that `hidden` was observed. If it cannot be observed, mark the backgrounding sub-step NEEDS-REAL-DEVICE rather than PASS.
   - (e) Besides the byte-identical GET, assert from the collected network log that no PATCH/POST to `/api/dashboards/<id>` (layout) happened during the phone phase other than (a)'s attributed repair.
6. **Per-probe red proof (task 2.4).** Replace "mutate one assertion" with page-level perturbations that each probe must catch:
   - inject a wide element via `addStyleTag`/`evaluate`, so the sideways probe goes red;
   - force a nested scroller on the markdown body;
   - issue a layout PATCH from the test between the two GETs, so the byte check goes red.

   Save the verbatim red output as evidence (driver C12) and revert.
7. **Honest statuses (D2/D6).**
   - Add an OBSERVED status (no assertion) for steps 8 and the `beforeinstallprompt` half of 9, distinct from PASS.
   - Add explicit NEEDS-REAL-DEVICE rows for safe-area/notch insets, dynamic viewport/URL-bar collapse (the `60dvh` output cap), the Android back gesture in standalone, and Chrome's install UI/WebAPK.
   - State in results.md that an EMULATED PASS means "desktop headless Chromium with the Pixel 7 descriptor", not Android Chrome.
8. **§6 coverage map (D5).**
   - Map §6 item 1 (the preview build, D3) and item 7 (lint/test gates) to rows.
   - Add EMULATED checks for item 3's in-tab parts: back is never a trap (history back from a dashboard, an open sheet and a nested route), nav works, and light/dark plus accent correct (screenshots per theme).
   - Run step 6 (switcher) in both orientations, since BottomNav is hidden at ≥768px.
9. **Follow-up triage task.** Add a task, after 3.2, that raises each logged defect to the driver as follow-up triage through the documented escalation mechanism (the AC requires it, and the driver files the tickets).

### Non-blocking notes

- The Playwright JSON report and full screenshots live only in `.concertino/runs/HEL-450/evidence/` (outside the PR). Persist them with `persist-evidence.sh` and cite the durable refs in results.md so a PR reader can find them.
- D5.2: record as EMULATED that the Google sign-in button renders and targets the right endpoint, even though the OAuth round trip is NEEDS-REAL-DEVICE.
- With `serviceWorkers: "allow"`, the precaching SW can serve the app shell from cache. Use a fresh browser context per test so one test's SW state never leaks into another's.
