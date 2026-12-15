# HEL-2151: e2e flakes in the hel2029 dashboard-background specs: scroll long tasks and 3-minute screenshot timeouts

## Description

The hel2029 dashboard-background e2e specs fail in CI most days. Each failure passed on rerun:

* `e2e/hel2029-backgrounds-editor-share.spec.ts:159` ("500-row pinned table on a gradient dashboard: scrolling stays under the 50 ms long-task line"): failed at 53 ms twice on 2026-12-13, and at 93 ms on main after HEL-2129 (58394794f, 2026-12-14, e2e (9)). The test scrolls in 120 px steps and fails if any single long task is over 50 ms.
* `e2e/hel2029-backgrounds-editor-share.spec.ts:124` ("share view texture-grain at 390px ..."): `page.screenshot: target closed` after 3.0 m, once on HEL-2118's PR (2026-12-13).
* `e2e/hel2029-backgrounds-color-kind.spec.ts:25` ("Color kind through the editor, reload and share view"): `page.screenshot: Target page, context or browser has been closed` at the 3-minute `test.setTimeout(180_000)`. Light 390px on HEL-2040's PR, and dark 1280px on main after HEL-2040 (8480421cd, e2e (8)), both on 2026-12-14.

Raised to Medium because the family now costs a CI rerun most days.

## Acceptance criteria

* Find where the time goes in a failing color-kind or texture test: from CI traces or timing logs, not only locally. Explain why a test that should take seconds reaches 3 minutes.
* Fix the cause, or split the tests so each fits its budget, without hiding a real slowdown. A raised timeout alone does not count.
* Scroll budget: find out whether the long tasks are runner noise or a real cost of painting the pinned table over a gradient. Measure on the CI runner class and compare against a plain background. If it is a real cost, fix it and keep a budget that fails first. If it is noise, make the check robust (for example the median of several passes, or a budget calibrated against the plain-background baseline). Show that a deliberate slowdown still fails it.
* Both spec files pass `--repeat-each=10` with 2 workers, and their runtime does not grow much.

## Driver brief constraints (binding for every role)

C1-C14 and the additions in the driver brief for this run apply verbatim; they are restated in tasks.md `## Standing Constraints` (lane DB `helio_hel2151`, ports from workflow-state.md, no .env reads, quoted heredocs, exact-PID stops, 2 Playwright workers total, scratch in the main checkout's `.concertino/scratch/HEL-2151/`, red run committed first, no workflow-file edits, no shard-weight regeneration (HEL-2152 does that), merge main before the final gate).
