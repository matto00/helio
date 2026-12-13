## Why

The HEL-1582 phone state-contrast spec reads each control's backdrop once, at rest, before any state is forced, and
compares every hover against that resting backdrop. A hovered control always sits inside its hovered ancestors, so a
hover wash equal to its hovered row's surface (invisible, ratio 1.00) passes. HEL-2099 closed this blind spot in the
shared guard (`probe.ts`); this spec's inline copy still has it.

## What Changes

- The HEL-1582 phone state-contrast measurement reads the backdrop while each state (hover, focus, pressed) is
  applied, before the reset, using the shared guard's backdrop walker (`state-surface-contrast-guard/backdrop.ts`
  `readBackdrop`) instead of the spec's inline copy. An unresolvable backdrop during a changed-background state fails
  the test naming the control instead of silently measuring the wrong surface.
- A hovered-ancestor mutation case is added to the spec: a style that gives the step row's hover the same surface as
  its select button's hover must make the step-row hover verdict `fail`. Red on today's code; red again if the read is
  moved back to rest.
- The spec's page loads (`openPipeline` in `e2e/support/hel1582Phone/seed.ts`) wait on the app's boot signal
  (`gotoAndAwaitAppBoot`, HEL-2111) before the first content wait, replacing the default 5 s cold-boot window.
- Any real low-contrast hover the corrected read finds is fixed in app CSS in this PR.

## Capabilities

### New Capabilities

### Modified Capabilities
- `pipeline-detail-mobile-layout`: the phone state-contrast requirement gains the rule that each state is measured
  against the backdrop painted while that state is applied, proven failable by a hovered-ancestor case.

## Impact

- `e2e/hel1582-mobile-pipeline-motion-and-states-state-contrast.spec.ts` (measurement helper may move to
  `e2e/support/hel1582Phone/` to keep files under ~400 lines).
- `e2e/support/hel1582Phone/seed.ts` `openPipeline` (used by 9 spec files plus support/hel1582Phone/c8.ts and maximal.ts; adds a bounded boot wait only).
- Possibly frontend CSS for any real finding.
- No backend, schema or API change.
