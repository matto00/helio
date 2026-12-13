## Why

The state-surface contrast-guard cells navigate and then give `html[data-theme]` the default 5 s expect window. The app
shell (`frontend/app.html`) sets no `data-theme`; only `ThemeProvider`'s effect does, on React's first commit. So that
5 s is spent on app boot, not on the theme. Under local CPU contention it ran out three times during HEL-2099 (each
passed on rerun). This is the HEL-1850 weakness in a guard that every UI ticket's CI runs.

## What Changes

- Probe first: reproduce the timeout (CDP CPU throttle via the existing `maybeThrottleCpu`, then host load capped at
  two `nice -n 19` busy loops) with a read-only boot timeline that names the late stage. Record run counts either way.
- Replace the fixed-window waits with a bounded (30 s), messaged wait on the app's own boot signal, registered before
  `goto`, in the HEL-1850 pattern; the `data-theme` assertion then keeps its default window. Applied at both cited
  lines and at the cell's first (cold) navigation in `newCell`, which has the same 5 s boot window.
- A forced-slow-boot guard test that is red with the old wait and green with the new one.
- Repeated green runs of the guard spec files after the fix, under the same condition.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

(none: test-only change, `skip_specs: true`, as HEL-1850 and HEL-1988.)

## Impact

- `e2e/support/state-surface-contrast-guard/routes.ts`, `.../cell.ts`, `e2e/support/state-surface-contrast-guard-narrow.ts`.
- One small new helper under `e2e/support/` (the boot wait), one small forced-slow-boot spec.
- Every spec using the guard: `state-surface-contrast-guard-{routes-dense,routes-light,overlays-chrome,
  hovered-ancestor,narrow-1100-768,narrow-390}.spec.ts` (`focus-presence-guard.spec.ts` does not use `newCell`).
- Committed evidence `.txt` in this change dir. No product code, API, schema or migration change.

## Non-goals

- HEL-2110 (a 1000 px guard cell) and HEL-2112 (hel1582 backdrop read): separate tickets, run after this one.
- Raising the global expect timeout or Playwright config timeouts; a longer fixed per-assertion timeout.
- Changing what the guard measures (populations, thresholds, partition, backdrop read).
