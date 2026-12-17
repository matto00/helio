## Why

The mobile PWA ships to Android Chrome, but the §6 device test plan (`notes/mobile-pwa-handoff.md`) has only ever been
written for iOS and never run on Android. By owner ruling (2026-12-17) this run executes it in Playwright Android
Chrome emulation and leaves the steps that need a real phone (install prompt, Google OAuth, real keyboard) to the
owner, so release work is not blocked on hardware.

## What Changes

- New on-demand device-plan runner `e2e/device-plans/hel450-*.devplan.ts` (three plan files plus seed, sizing and support modules, split to stay under the file-size budget) with its own root config
  `playwright.devplan.config.ts` (beside `playwright.regression.config.ts`). The file suffix is outside Playwright's default test match, so CI
  and a bare `npm run e2e` never run it. One test per plan step; the Playwright JSON reporter writes the pass/fail
  record.
- New results document `openspec/changes/android-chrome-emulation-test-run/results.md`: environment and versions, the
  per-step table (verdict PASS / FAIL, status EMULATED / OBSERVED / JUDGMENT / NEEDS-REAL-DEVICE, each test's status carried as a `testInfo.annotations` entry so the JSON report distinguishes them), the defect list with triage labels, iOS divergences, and
  the owner's real-device checklist.
- A short `e2e/README.md` entry naming the runner and how to re-run it.
- No product code, schema, migration or CI change.

## Capabilities

### New Capabilities

None. This is a test-execution change; no product behaviour changes, so `.openspec.yaml` sets `skip_specs: true`.

### Modified Capabilities

None.

## Impact

- Test tooling only (`e2e/device-plans/`, `playwright.devplan.config.ts`, `e2e/tsconfig.json`, `e2e/README.md`); the openspec change holds the results and evidence.
- Defects found become follow-up triage for the driver to file under HEL-354.

## Non-goals

- Fixing any defect found.
- iOS (HEL-445) and real-device execution.
- A CI-gating guard spec (optional per the driver brief; not planned).
