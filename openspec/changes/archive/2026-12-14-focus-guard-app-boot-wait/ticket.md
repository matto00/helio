# HEL-2124: Move focus-presence-guard onto gotoAndAwaitAppBoot and check guard call sites statically

## Description

HEL-2111 replaced the fixed 5 s data-theme wait in the contrast guard with `gotoAndAwaitAppBoot`
(`e2e/support/appBootWait.ts`). `e2e/focus-presence-guard.spec.ts` (around lines 275-276) still uses the old fixed
wait, and nothing stops a new guard spec from reintroducing it.

## Acceptance criteria

* focus-presence-guard loads pages through `gotoAndAwaitAppBoot`.
* A static check fails when a guard spec waits on data-theme with a fixed window instead of the boot helper, proved red
  by a mutation.
* Both guard specs stay green and their runtime does not grow.

## Driver brief (claims to verify, not facts)

* Read HEL-2111's archived change (`2026-12-13-contrast-guard-app-boot-wait`) and HEL-2119's first.
* Add the static check in the form the repo already uses for e2e static checks (a `scripts/check-*.mjs` plus
  `*.selftest.mjs`, wired into `.husky/pre-commit` and `ci.yml`), prove it red by a mutation, and show it does not flag
  the helper itself.
* Measure runtime before and after and show it does not grow.
* Any file this PR creates or grows past ~400 lines is split in this PR.
