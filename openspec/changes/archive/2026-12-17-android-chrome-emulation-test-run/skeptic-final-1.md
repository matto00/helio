## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `ac3f69e902c432081c2b7a874c136290b1b8d48a`; base resolved live with `resolve-review-base.sh` = `10ce3bfb9bb7b122366e1331c5d91df5ccf616a7` (origin/main, HEL-2172).

### What I verified (with evidence)

- **Spawn-cwd guard**: `assert-cwd.sh` READY, branch `task/android-chrome-device-test/HEL-450`.
- **No product code changes (AC5)**: `git diff --name-only 10ce3bfb9...HEAD | grep -E '^(frontend|backend|schemas|\.github)/'` gives 0 files. The 45 changed paths are `playwright.devplan.config.ts`, `e2e/device-plans/*`, `e2e/README.md`, `e2e/tsconfig.json` and the change directory (docs and PNGs).
- **The runner is outside CI**: the base `playwright.config.ts` has `testDir: ./e2e` with the default spec/test match, and `*.devplan.ts` does not match it. CI discovers through the base config (`ci.yml` and `e2e-shard.mjs`), plus `--project=prod-build`. I ran `npx playwright test --list` and got 1921 tests in 307 files, with 0 lines matching `device-plans` or `devplan`. `--config playwright.regression.config.ts --list` also gave 0. No workflow or script references the devplan config (`git grep` on `.github` and `scripts` found nothing).
- **I re-ran the full plan on HEAD, which includes the merged origin/main.** Before the run I called `stop-servers.sh`. I started `scripts/e2e-backend.sh lane-start` (5882/8789, keyless) and ran `npm run e2e:prod-build -- --config playwright.devplan.config.ts`, with `DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel450` and `DB_USER` exported in the same command each time. Result: **21 passed, 2 failed (S06c, S06d), 10 skipped, 0 flaky, in 5.4 min.** That is the same per-test outcome as the executor's `final.json`, which was run on the older base e8d8bc2b0. The HEL-2172 merge changed nothing in the plan's outcome.
  - JSON: `/home/matt/Development/helio/.concertino/runs/HEL-450/evidence/.concertino/scratch/HEL-450/skeptic-final/skeptic-run.json`
  - Log: `/home/matt/Development/helio/.concertino/runs/HEL-450/evidence/.concertino/scratch/HEL-450/skeptic-final/skeptic-run.log`
  - My run reproduced each measurement that results.md cites:
    - `landscapeMount {stackItems:10, gridItems:0, innerWidth:915, gridContainerWidth:611}`
    - S05 `layoutWritesByPhase []`, `layoutVersion {11, 11}`, `visibilityStateObserved "visible"`, so the backgrounding sub-step is `NEEDS-REAL-DEVICE`
    - S09 `themeColorMetas`: the active meta follows the OS scheme in all four combinations (D3)
    - S10 `beforeinstallpromptFired 0`, `installabilityErrors []`
- **Defect D1 is real and correctly attributed.**
  - Runtime: in my run, S06c expected `/dashboards/2defba0c…` (otherIds[1]) and got `/dashboards/76faa1be…`. S06d expected `/dashboards/66ffeab0…` and got `/dashboards/808d4594…`. Both tests first assert that the `<h1>` has switched to "HEL450 third board", so the URL check is not a race against the switch.
  - The differing seed ids between the two tests come from a worker restart after the first failure re-running `beforeAll`. They are not a test bug.
  - The committed screenshots `evidence/defect-s06c-sheet-pick-url.png` and `evidence/defect-s06d-list-pick-url.png` show "third board" rendered.
  - Code:
    - `frontend/src/shared/chrome/usePickerSelection.ts:114`: `onSelect: (item) => dispatch(setSelectedDashboardId(item.id))`, with no navigate.
    - `frontend/src/features/dashboards/ui/DashboardListRow.tsx:127`: `dispatch(setSelectedDashboardId(dashboard.id))`, with no navigate.
    - `DashboardRoute.tsx` selects only when the route id changes, and its docstring says "Selection stays Redux-only (the sidebar still drives it)".
    - `DashboardChipRow.tsx:112` builds `/dashboards/${id}` and navigates.
  - So the inconsistency between entry points is exactly as described. results.md correctly says it looks deliberate (HEL-1209) and that the real defect is the inconsistency. It also correctly disowns the `about:blank` back-navigation observation as a test-setup artifact.
- **No status overclaims.**
  - Every NEEDS-REAL-DEVICE row is a `test.skip` that the JSON reports as skipped.
  - S05 is EMULATED, but results.md names the backgrounding sub-step NEEDS-REAL-DEVICE, and the runner records `backgroundingSubstep` honestly.
  - The OBSERVED and JUDGMENT rows do not assert, and are labelled as such.
  - Metric whitespace and chart aspect are explicitly handed to the owner as JUDGMENT, not passed.
  - The "Read this first" caveat (headless Chromium with the Pixel 7 descriptor, not a phone) is at the top.
- **Each acceptance criterion traced to evidence:**
  1. **Per-step table with EMULATED / NEEDS-REAL-DEVICE:** results.md "Per-step results". It matches the JSON status annotations, which I checked one by one against `final.json` and my own run.
  2. **Install-prompt and A2HS behaviour recorded:**
     - What the code wires: `git grep beforeinstallprompt -- frontend/src` finds no hits.
     - What emulation observed: S10 (0 fires, no installability errors).
     - The real-device steps: checklist items 2 to 4.
  3. **Defects recorded as a structured list:** D1 to D5 each carry a profile, repro, expected vs actual, screenshot (D5 has none and says so), suspected file, label and iOS divergence. Raising them to the driver is the orchestrator's job after this gate, and results.md says so.
  4. **Evidence:**
     - Screenshots are committed and persisted.
     - Playwright 1.55.1 and Chromium 140.0.7339.186 are recorded.
     - The runner wrote the JSON reporter output; it is at the durable path.
  5. **No product code changes:** shown above.
- **Static gates, re-run by me:**
  - `npm run check:e2e-types`: clean.
  - `npx eslint --max-warnings 0 e2e/device-plans playwright.devplan.config.ts`: exit 0.
  - `npx prettier --check` on the new files and results.md: clean.
  - `npm run check:e2e-evidence-paths`: clean (521 files).
  - `git status` after my run: clean. No stray evidence in the worktree.
- **UI and design judgment**: not applicable. No `frontend/**` file changed.
- **Cleanup**: I stopped the servers with `stop-servers.sh` (STOPPED 5882,8789), and nothing is listening on either port. The lane DB is left in place.

### Verdict: CONFIRM

### Non-blocking notes

- results.md's Environment row "Base commit e8d8bc2b0" predates the HEL-2172 merge now in HEAD. My re-run on HEAD (`skeptic-run.json` above) gives an identical outcome, so the results hold. A one-line note that the plan also reproduces on 10ce3bfb9 would make the row current.
- The committed S03 set has `s03-portrait-light-long-markdown.png` but no dark counterpart. The full set is in the persisted evidence, so this only affects how complete the committed subset is.
- In `defect-s06c-sheet-pick-url.png`, the phone chip row still shows "HEL450 all kinds" as the dark (active-looking) chip while the title reads "third board". This may be a second visible symptom of D1 (the chip row's active state follows the route, not the selection). It is worth a glance during HEL-354 triage, but it is not verified as a settled state, because the cards in that frame are still fading in.
- The commit was made with `git commit -n` (results.md says so). The bypass was for lint errors in the gitignored rendered concertino scripts (CON-313), not in this change's files. I confirmed that eslint is clean on this change's files.
