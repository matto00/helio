# HEL-2184: e2e hel2010-source-warning-spacing:145 (desktop 1280px) times out intermittently on main

## Description

The e2e test "source detail panel: warnings keep a 12px gap ..." (`e2e/hel2010-source-warning-spacing.spec.ts:145`, desktop 1280px) sometimes times out at 30 s. Its cleanup DELETE then fails with "Request context disposed" or "target closed". It passes on rerun.

It has failed on main at least four times (2026-12-14, 2026-12-15, main run 50102613357 at 4c6120fdb on 2026-12-17, and main run 50858558617 at c3779558d on 2026-12-21: desktop 30.8 s, cut off in the `finally` cleanup DELETE after every measurement had been logged; the phone 390px run of the same test took 27.1 s in the same job). It also failed CI on HEL-2172's PR, which doesn't touch that code. HEL-2172's investigation (`.concertino/runs/HEL-2172/evidence/hel2010-flake-investigation.md`) found the same requests on the PR head and the base; the test passed 11/11 runs locally (8-13 s; CI is about 2.4x slower) and swings 18-32 s on CI.

Likely fix: mark it `test.slow()` the way :243 was in HEL-2032, or trim it as HEL-2065 proposes for its sibling.

## Acceptance criteria

- The time is confirmed to be spread over the test's own steps, with no single request or render stalling (if one stalls, that is a product finding reported before any test change).
- Each test is made cheaper (split per theme, and repeated navigation dropped) rather than only given a bigger budget; `test.slow()` only if splitting would weaken what is checked, with the reason stated.
- Every assertion and every logged `M|...` measurement of the original test is kept, including the REST-vs-SQL actions-gap comparison.
- Both viewports (desktop 1280px and phone 390px) finish with clear headroom under the 30 s budget on the PR's CI run; the CI timings are reported.
- No product code changes. The spec file stays under about 400 lines.

## Constraints from the driver

Test-only, no migrations. Lane-private DB `helio_hel2184`. Playwright 2 workers total, jest 3, `nice -n 19`. Red first (committed as .txt). If hel2010:145 itself fails on the PR CI, that is a finding, not a flake.
