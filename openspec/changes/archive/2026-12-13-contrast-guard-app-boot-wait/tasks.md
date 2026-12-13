## Standing Constraints

- [C1] Red evidence for a boot wait must show the 5000 ms default-window expect itself timing out (not a `goto` or test timeout), and a forced-slow-boot mechanism must delay boot AFTER `load`.

## 1. Tests: probe and red

- [x] 1.1 Confirm the boot ordering by reading `main.tsx`/`ThemeProvider.tsx`/`App.tsx` and a recorded timeline (incl. test-side `framenavigated`/`load` marks): `data-theme` is set in the commit that issues `GET /api/auth/me`, on every route the guard visits; record whether `auth/me` is issued before or after `load` in a normal boot (in `probe.txt`)
- [x] 1.2 Reproduce the cited timeout per design D1 (CDP throttle, then capped host load), with the recorder; record conditions, run counts and any red timeline in `probe.txt`
- [x] 1.3 Write `e2e/hel2111-contrast-guard-boot-wait.spec.ts` (design D3, entry import 7 s after `load`) against the OLD pattern and commit its red run (the 5000 ms `data-theme` expect timing out) as `evidence-guard-red.txt` before any implementation edit
- [x] 1.4 Commit `evidence-base-red.txt` (the base guard red under 1.2's condition, or the stated non-reproduction with run counts)

## 2. Tests: fix

- [x] 2.1 Add `e2e/support/appBootWait.ts` (`gotoAndAwaitAppBoot`, `waitUntil: "load"`, request wait registered before `goto`, 30 s bound, messaged) and verify the D3 spec is green with it
- [x] 2.2 Use it at `routes.ts` route goto, `narrow.ts` route goto and `cell.ts` `newCell`'s `/dashboards` goto; verify lint, typecheck and format pass
- [x] 2.3 Record mutation (a) no boot wait as red; mutation (b) wait registered after `goto` as red via a normal-speed test if 1.1 shows `auth/me` before `load`, else record why (b) is dropped; all in `evidence-guard-red.txt`
- [x] 2.4 At least 20 runs of the probed guard spec file green under 1.2's red-producing condition (labelled non-discriminating if the base never went red) plus every guard spec file green once at 2 workers; commit `evidence-fix-green.txt`
