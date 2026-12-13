# HEL-2112: hel1582 state-contrast spec still reads the backdrop at rest

## Description

Found while delivering HEL-2099. HEL-2099 fixed the shared contrast guard: `e2e/support/state-surface-contrast-guard/probe.ts` now reads the backdrop while the state is forced and the real pointer is on the element, so hovered ancestors are in their hovered state. `e2e/hel1582-mobile-pipeline-motion-and-states-state-contrast.spec.ts` has its own inline backdrop read, and it still reads at rest. So it has the blind spot HEL-2099 closed: an ancestor whose hover changes the backdrop is measured wrong.

## Acceptance criteria

* Move the spec onto the shared probe, or fix its inline read the same way.
* Prove the change with a mutation that restores the read at rest and turns a hovered-ancestor case red.
* Fix in this PR any real low-contrast hover the corrected read finds.

## Driver notes (claims, verified at Planning)

* Prefer the shared probe if its measurements map cleanly; otherwise fix the inline read the same way.
* Use `gotoAndAwaitAppBoot` (e2e/support/appBootWait.ts, HEL-2111) instead of a cold-boot window for this spec's page loads.
* Any real low-contrast hover found is fixed in this PR (HEL-2099/HEL-2110 precedent: an `@media (hover: hover)` rule on a raised surface token) and named in the PR.
* `hel1582-mobile-pipeline-motion-and-states:244` is a candidate flake: do not mask or worsen it; report if seen.
