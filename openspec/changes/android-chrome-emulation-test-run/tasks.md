## Standing Constraints

### Tests (test-execution ticket: no backend or frontend product tasks)

## 1. Environment

- [x] 1.1 `cd frontend && nice -n 19 npm ci` in the worktree (and at the worktree root); create the lane DB `helio_hel450`
- [x] 1.2 Build the frontend, start `vite preview` on DEV_PORT and a keyless backend on the lane DB (design D3)
- [x] 1.3 Record Playwright, Chromium, Node versions and the head SHA

## 2. Runner

- [x] 2.1 Write root `playwright.devplan.config.ts` and add it to `e2e/tsconfig.json` (design D1)
- [x] 2.2 Write the seed for the all-kinds dashboard and two more dashboards, complete layouts (design D5)
- [x] 2.3 Write `e2e/device-plans/hel450-*.devplan.ts` (three plan files plus seed, sizing and support modules), steps 1-11 of design D6, one test each
- [x] 2.4 Red proof per probe from page-level perturbations (design D7); save verbatim output; revert
- [x] 2.5 Confirm `npx playwright test --list` with the base config does not list the devplan files, and a positive `--list` with the devplan config lists them
- [x] 2.6 Lint, prettier, e2e typecheck, `check:e2e-evidence-paths`, `check:e2e-user-cleanup`, `check:e2e-guard-boot-wait`

## 3. Run and record

- [x] 3.1 Run the plan, Pixel 7 portrait and landscape, light and dark; JSON report written by the runner
- [x] 3.2 Persist the JSON report and screenshots with `persist-evidence.sh`
- [x] 3.3 Write `results.md`: environment, status legend, per-step table, defects, iOS divergences, device checklist
- [x] 3.4 Commit the defect and §6 item 5 screenshots under the change's `evidence/`
- [x] 3.5 List each defect in results.md in triage form for the orchestrator to raise to the driver
- [x] 3.6 Add the runner to `e2e/README.md`
- [x] 3.7 Stop every server and process started, by exact PID or stop-servers.sh
