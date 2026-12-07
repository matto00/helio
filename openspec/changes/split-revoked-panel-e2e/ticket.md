# HEL-2013: Keep the HEL-1863 revoked-panel e2e test well inside its 30 s budget

## Description

`e2e/hel1863-revoked-creator-output-panel.spec.ts:47` ("shows access removed to the owner and a viewer, and
unavailable to a share-link holder") times out at Playwright's 30 s test timeout on CI.

### What happened

It passed on main in about 26.5 s, close to the limit. It timed out 5 times on 2026-12-06/07:

- main run 47738079856, e2e (6), at the share-page reload in the light/dark loop
- PR matto00/helio#1399 e2e (6), twice
- PR matto00/helio#1401 e2e (6), once
- main run 47780815351, e2e (6), at a `toBeVisible`

Each time, it was the leg's only failure. One test covers the owner, a viewer and a share-link holder in both
themes, with screenshots.

## Acceptance criteria

- [ ] AC1: The coverage is unchanged: owner sees "Access removed" with its actions, viewer the same state with no
  actions, share-link holder the title-only "Unavailable", in both themes.
- [ ] AC2: No assertion is loosened, and the timeout is not simply raised to hide a slow path. Split the test per
  audience (or per theme), or remove avoidable waits. If a longer per-test timeout is the right answer, justify it
  with measured step times.
- [ ] AC3: Every resulting test runs well inside its budget on CI. Record the time per test under CPU contention
  locally (HEL-1850's method) and on the PR's CI.
- [ ] AC4: The test is removed from the lanes' known-flake list once it is green.

## Driver brief (2026-12-07, owner ruling: free lane, Platform Readiness)

- E2E-only change unless the probe shows a product slowness. First time each step of the test on CI evidence and
  locally under CPU contention; say where the time goes. A product-caused slow step is a STOP-and-report finding.
- Keep every guarantee; prefer splitting per audience over raising the timeout; any per-test timeout change must
  be justified by measured step times.
- AC4's known-flake list is the driver's lane brief, not a repo file: it is updated by the driver on merge.

origin_kind: followup
origin_ticket: HEL-1863
