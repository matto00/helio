## Standing Constraints

(none yet)

## 1. Tests: static check, red first

- [x] 1.1 Write `scripts/check-e2e-guard-boot-wait.mjs` (design D2) and `scripts/check-e2e-guard-boot-wait.selftest.mjs` (design D3, cases a-l plus the real-tree run)
- [x] 1.2 Run the check against the UNMODIFIED tree: red naming `e2e/focus-presence-guard.spec.ts:276` (plain goto at 275); run the selftest and record each mutation case red, plus that a stubbed `checkSource` returning `[]` makes the selftest fail; commit both outputs as `evidence-check-red.txt` before editing focus-presence-guard (or, if the hook refuses, keep the `.txt` and say so)

## 2. Baseline runtime

- [x] 2.1 With lane servers up (lane DB, C14), run `e2e/focus-presence-guard.spec.ts` 3 times at 2 workers on the unmodified spec; record wall time per run in `evidence-runtime.txt` (before section)

## 3. Fix

- [x] 3.1 Move the three navigations in focus-presence-guard's per-view test body onto `gotoAndAwaitAppBoot` (design D1); file stays at or under 400 lines; comments updated
- [x] 3.2 Wire `check:e2e-guard-boot-wait` and `:selftest` into `package.json`, `.husky/pre-commit` and `ci.yml`'s `frontend` job (design D4); `npm run check:precommit-ci-parity` passes
- [x] 3.3 The check is green on the fixed tree (prints a non-zero scanned count) and the selftest is green; lint, format and `check:e2e-types` pass

## 4. Verify

- [x] 4.1 Run `e2e/focus-presence-guard.spec.ts` 3 times at 2 workers after the fix; record wall times and compare medians (after section of `evidence-runtime.txt`)
- [x] 4.2 Run every `e2e/state-surface-contrast-guard-*.spec.ts` file and `e2e/hel2111-contrast-guard-boot-wait.spec.ts` once, green; record in `evidence-fix-green.txt`
