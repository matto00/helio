## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed worktree HEAD `e8d8bc2b070d757793ae90ff8b84806c42fe6a66` (branch `task/android-chrome-device-test/HEL-450`, assert-cwd READY). The change dir is still untracked: ticket.md, proposal.md, design.md, tasks.md and .openspec.yaml. I re-checked every round-1 change request against the live tree, not against the planner's "addressed" note.

### What I verified (with evidence)

- **Owner ruling.** It is quoted verbatim in `.concertino/scratch/driver/prompts/p450.txt` ("Emulation lane (Recommended)"), and ticket.md restates it faithfully. The brief permits "vite build + preview, or the e2e prod-build path".
- **CR1 (config location): addressed.**
  - D1 puts `playwright.devplan.config.ts` at the repo root, beside `playwright.regression.config.ts`.
  - The base `playwright.config.ts` uses `./e2e/support/*.globalSetup.ts`, `node e2e/fixtures/web-fonts/server.mjs` and `testDir: "./e2e"`. All of these resolve from the root, so the spread is sound.
  - `e2e/tsconfig.json` `include` lists the two root configs explicitly. Task 2.1 adds the third.
  - Residual: CR1's positive `--list` run with the devplan config has no task (see notes).
- **CR2 (evidence routing): addressed.**
  - `e2e/support/evidencePath.ts` resolves to the worktree's `e2e-evidence/<HEL-n>/`. D2 builds every screenshot path through it and copies the files out afterwards.
  - The JSON path comes from `HEL450_REPORT` in the root config, which is outside the e2e/ scans.
  - Task 2.6 lists all three scans. I confirmed they exist in `package.json:56-62`.
- **CR3 (sideways probe): addressed for `.app-content`.**
  - `App.layout.css:36-41` still gives `.app-content` `overflow-y: auto`.
  - D6.3 asserts `.app-content` `scrollWidth <= clientWidth`.
  - The document-level check I asked for alongside it was dropped (see notes).
- **CR4 (seed and numeric sizing): addressed.**
  - D5 seeds metric, chart and table outputs. The table overflows 412px, and the markdown is long enough to exceed any cap. The seed also has text, image, divider, form, and a group with a child, so every `PanelKind` is present.
  - There is a working precedent for seeding table/metric/chart outputs through the API: `e2e/support/hel1585Seed.ts`.
  - The table and markdown checks are numeric. Metric whitespace and chart aspect ratio are JUDGMENT, which is the honest label.
  - `mobilePanelHeights.ts` confirms the premise: an `output` is capped and scrolls internally, and markdown is intrinsic.
- **CR5 (§6 item 4): addressed.** D6.5 covers each part of the change request:
  - (a) a complete lg/md/sm/xs seed, plus attribution of any repair write;
  - (b) a portrait→landscape→portrait rotation while the dashboard is open;
  - (c) a 35 s wait, longer than `AUTO_SAVE_INTERVAL_MS = 30_000` (`usePanelUpdatesFlush.ts:40`, re-read);
  - (d) real backgrounding, with `visibilityState === "hidden"` asserted and a NEEDS-REAL-DEVICE fallback;
  - (e) a network-log assertion of no layout PATCH/POST.

  The routes match the API contract: `PATCH /api/dashboards/:id` and `POST /api/dashboards/:id/layout/repair`.
- **CR6 (red proof per probe): addressed.** D7 and task 2.4 list a page-level perturbation for each probe:
  - an injected wide element;
  - a forced nested scroller;
  - a layout PATCH between the two GETs;
  - a back-trap route.
- **CR7 (honest statuses): addressed.**
  - D2 and the Goals add OBSERVED and JUDGMENT.
  - D6.11 lists safe-area, URL-bar collapse vs `60dvh`, the Android back gesture, install/A2HS/WebAPK, the keyboard and remote-debug.
  - D3 requires the "desktop headless Chromium with the Pixel 7 descriptor" caveat at the top of results.md.
- **CR8 (§6 coverage): addressed.** I re-read handoff §6 (`notes/mobile-pwa-handoff.md:410-442`) and mapped each item:

  | §6 item | Covered by |
  | --- | --- |
  | 1 (preview build) | D6.1 |
  | 2 (login, read every panel, rotate) | D6.2 and D6.4 |
  | 3, in-tab parts | D6.7 |
  | 3, standalone parts | D6.11 |
  | 4 (layout corruption) | D6.5 |
  | 5 (sizing) | D6.3 |
  | 6 (switcher), both orientations | D6.6 |
  | 7 (lint, test, Husky) | D6.12 |

  `BottomNav` is hidden at ≥768px, which is why the switcher has to run in both orientations.
- **CR9 (triage handoff): addressed, with a different owner.**
  - Task 3.5 writes the defects in triage form.
  - D8 assigns raising them to the orchestrator, which owns the escalation channel. The executor has no route to the driver.
- **New checks.**
  - `git grep beforeinstallprompt -- frontend/src`: no hits (premise holds).
  - `@playwright/test` is a root devDependency. The worktree has no root `node_modules`, and resolution falls through to the main checkout's `node_modules`. The lockfile is identical to main HEAD, so this works and matches lane convention.
  - `scripts/e2e-prod-build.mjs` is the canonical path: build, preview, run and stop. It accepts extra Playwright args.
  - The `check-e2e-guard-boot-wait` scope is "guard" in the path. `hel450-android-chrome.devplan.ts` does not match, so that scan will not bite.
  - No internal contradiction blocks implementation.

### Verdict: CONFIRM

All nine round-1 change requests are reflected in design.md and tasks.md. Each one checks out against the live tree. The plan is specific enough for a competent executor to implement without guessing on anything load-bearing. The remaining gaps below are precision nits that the run itself will surface.

### Non-blocking notes

1. **CR1 follow-through.** Add one line to task 2.5: run `--list` with `--config playwright.devplan.config.ts` and confirm it loads and lists only the devplan tests. Task 3.1 would expose a load failure anyway.
2. **CR3 follow-through.** Also record `document.documentElement` `scrollWidth`/`clientWidth` in step 3. It is cheap, and it matches §6's literal "the body never scrolls sideways".
3. **Telling OBSERVED and JUDGMENT apart from PASS.**
   - In the JSON report, OBSERVED and JUDGMENT tests show as `passed`.
   - Tag each one with a `testInfo.annotations` entry, `{type: "status", description: "OBSERVED"}` or `JUDGMENT`. Then results.md derives its status column from the runner's own output, not from the executor's memory.
   - proposal.md still lists only PASS/FAIL. Align it with design D2.
4. **D6.2 Google check.** The button has no href. It POSTs `/api/auth/google/start` (`authService.ts:86`), and the client then navigates to the returned URL.
   - Assert that request through `page.route` and fulfil it locally, so the test never leaves for Google.
   - If the keyless lane backend hides the button, record OBSERVED rather than FAIL.
5. **D6.5 write attribution by phase.** At 915px landscape the desktop RGL grid mounts. Tag every layout write in the network log with the phase it happened in: portrait, landscape, backgrounded or after reload. A FAIL can then be triaged as a phone-width violation of the §4.1 guarantee, or as a desktop-width rotation write. Both are worth reporting, but they are different defects.
6. **D6.5 backgrounding.** In headless Chromium, neither `Page.setWebLifecycleState` nor a second page is likely to flip `visibilityState` to `hidden`. Expect that sub-step to land as NEEDS-REAL-DEVICE. That is the honest result, but do not fake it with an overridden getter.
7. **Markdown probe scope.** Include the markdown panel's own root and card body in the "no element with overflow auto/scroll and scrollHeight > clientHeight" check, not only its descendants.
8. **D3 servers.**
   - Name the mechanism: `scripts/e2e-backend.sh lane-start` with the lane `DATABASE_URL`, `DB_USER` and an empty `ANTHROPIC_API_KEY` (brief C1/C14).
   - `npm run e2e:prod-build -- --config playwright.devplan.config.ts` would own the preview lifecycle and stop it on every exit path, which is safer than a hand-started `vite preview`.
   - Whichever is used, `DATABASE_URL` must be exported for the Playwright run and its cleanup. `e2e/support/db.cjs` falls back to the shared DB.
9. **D7 red output location.** Save the red runs under `.concertino/runs/HEL-450/evidence/` or the main checkout's scratch, never redirected into the change dir (brief rule). Copy them in with Write afterwards if they are to be committed.
10. **§6 item 7.** Row 12 should also cite the actual pre-commit hook result for the commit, since that runs jest. If the CON-313 eslint failure in rendered scripts forces `-n`, say so in that row.
