## Why

`e2e/hel1665-home-phone-stability-dark-summary-first.spec.ts:33` ("Home data before the web font", 1280x900 light) failed twice on main (runs 45369037442 and 45575492693, both e2e leg 4, both line 46 `.home-shelf__item` toHaveCount(4) got 0 in 5000 ms) on diffs that do not touch Home. A flake on main costs every lane a rerun and erodes trust in red CI. A second spec, `e2e/hel1633-panel-grid-ready.spec.ts:60`, failed once on main (run 47501717636 attempt 1) with the same shape: `goto(..., { waitUntil: "commit" })` followed by a default-5 s retrying assertion on first-render content. Whether they share a cause is unknown and must be decided with evidence.

## What Changes

- Probe first (no fix before a probe-confirmed root cause): establish, with recorded evidence, why the shelf has zero cards 5 s after commit in the failing run shape — dashboards response empty, response late, app boot slow, seed racing navigation, or the shelf not rendering loaded cards.
- Fix the confirmed cause in the e2e spec/helper, or in Home product code if the probe names product code (with a red-first, mutation-failable unit test).
- Any longer wait that is part of the fix is bounded and carries a message.
- Decide with evidence whether `hel1633-panel-grid-ready:60` shares the cause; fix it in this PR at the same evidence bar if so, otherwise document why not.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

(none expected; test-only change. If the probe names product code and the fix changes Home behaviour, a `home-page` delta is added and `skip_specs` removed.)

## Impact

- `e2e/hel1665-home-phone-stability-dark-summary-first.spec.ts` and, by extension, its sibling parts and `e2e/support/homeLoadProbe.ts` / `e2e/support/hel1665-home-phone-stability.ts` if the cause lives in shared helpers.
- Possibly `e2e/hel1633-panel-grid-ready.spec.ts` / `e2e/support/panelGridReady.ts`.
- Possibly `frontend/src/features/home/**` if the root cause is a Home load race.
- No API, schema, or migration changes.
