# HEL-1850: Flake: hel1665-home-phone-stability-dark-summary-first:33 "Home data before the web font (1280x900 light)" sees 0 shelf cards

## Description

Main CI run 45369037442 (2026-11-24 09:50 UTC, head b2da43a3d, the HEL-1830 merge) failed on e2e leg 4, with 1 failed, 1 skipped and 139 passed. The next main run (2ce5a8f23, run 45471220511) was green. HEL-1830 changed only `hel1791` and `hel1582` specs, so the diff does not touch this test.

### Failure

`e2e/hel1665-home-phone-stability-dark-summary-first.spec.ts:33`, "Home data before the web font (1280x900 light): the timeline does not move when the font arrives"

```
expect(locator).toHaveCount(expected) failed
Locator:  getByRole('region', { name: 'Home' }).locator('.home-shelf__item')
Expected: 4
Received: 0      (8 × locator resolved to 0 elements, 5000ms)
  > 46 | await expect(home.locator(".home-shelf__item")).toHaveCount(4);
```

The test seeds Home (`seedHome(..., "dbf1280light")`), holds the fonts and the two Home APIs, releases both APIs, then navigates with `waitUntil: "commit"` and expects 4 shelf cards within the default 5 s. It got none at all, so either the dashboards response was empty or late, or the shelf never rendered loaded cards in time while the fonts were held.

This is not the HEL-1758 `hel1665:437` flake. That one was the opening-sentence 40ch measure test, from before HEL-1778 split this file.

### Do

* Find the root cause with a probe before changing anything. Check whether the dashboards response for the seeded user ever arrives empty, whether the 5 s default is simply too short under CI load with fonts held, and whether the seed can race the navigation.
* Fix the cause, not the timeout alone. If a longer wait is part of the fix, it must be bounded and carry a message.

## Acceptance criteria

- [ ] The root cause is shown with evidence.
- [ ] The spec file passes 20 times in a row locally (2 workers, `nice -n 19`), and 5 times at 4x CPU slowdown.
- [ ] Until it is fixed, lanes treat it as a known flake (one rerun).

## Driver brief additions (claims to verify, binding scope rules)

- Second failure on main: run 45575492693 (cb287223d), e2e leg 4, same test, same line 46, same 1280x900 light variant (verified by orchestrator from `gh run view --log-failed`).
- Related candidate: main run 47501717636 (27c2ad0d8, backend-only diff), attempt 1 failed e2e (3) at `e2e/hel1633-panel-grid-ready.spec.ts:60` (line 87 `toBeAttached` on `.crossfade__skeleton .react-grid-item`, 5000 ms, after `goto(..., {waitUntil: "commit"})`); a rerun went green. Decide with evidence whether it shares HEL-1850's root cause. If it does, fix both in this PR with the same evidence bar for each spec (20x sequential local, 5x at 4x CPU slowdown). If it does not, say so with evidence in the PR; do not file a ticket.
- Scope: e2e specs and helpers, plus app code the root cause names (with a red-first unit test, failable by mutation, if the cause is product code).
- Any file this PR creates or grows past ~400 lines is split in this PR.
