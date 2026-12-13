# HEL-2111: Contrast-guard cells time out waiting 5 s for html[data-theme] while the app boots

## Description

Found while delivering HEL-2099. The state-surface contrast-guard cells wait a fixed 5 s for `html[data-theme]`, in
`e2e/support/state-surface-contrast-guard/routes.ts:41` and `state-surface-contrast-guard-narrow.ts:98`. During local
runs the wait timed out 3 times while the app was still booting. Each passed on rerun. It has not been seen in CI yet.

## Acceptance criteria

* Reproduce the timeout, for example with repeated runs under CPU load.
* Make the cells wait on the app's real readiness signal (the boot-wait helpers HEL-1850 added, if they fit) rather
  than a fixed 5 s.
* Show repeated runs green under the same load.

## Driver brief (claims to verify, not facts)

* Find the HEL-1850 boot-wait helpers (c1856b5ec) and use them if they fit, rather than a longer fixed timeout.
* Reproduce first. Host CPU load capped hard: at most 2 busy-loop workers under `nice -n 19`, each wrapped in
  `timeout 600`, started and stopped by exact PID in the same agent. If it will not reproduce under that cap, say so
  with run counts, and prove the fix by reasoning plus a forced-slow-boot test instead of more load.
* Show repeated runs green (say how many) after the fix; Playwright 2 workers total.
* HEL-2110 (a 1000 px guard cell) and HEL-2112 (hel1582 backdrop read) touch the same guard and run AFTER this one;
  do not fold them in.
