# HEL-2348: The nightly browser checks pass again after the alerts inbox

## Description

The nightly browser checks pass again: the side rail fits a 400 px high window, and the source sample label always appears on the pipeline page.

**Why:** Three browser tests fail since HEL-517 added the alerts inbox, twice in a row on `e91dc6f98` (`reproduced` in CI). The new bell makes the side rail taller than a 400 px high window, so the page scrolls by 28 px. The source sample label is missing in one tested case; its cause is not known yet. The next release waits for this fix.

## Done when

- At 1280x400 the page does not scroll, in dark and light, with every rail item visible. (fails today)
- In such a short window the gaps in the rail shrink so that everything fits. At normal heights the rail looks as it does now.
- The cause of the missing sample label is proven, and the label appears in every case of the test. (fails today)
- If the cause can also reach a real user who moves quickly between pages, that is fixed too, with a test that fails today.
- The three failing tests pass unchanged, and a run of the nightly browser checks on the branch is green.

## Must not

- Loosen, skip or slow down the failing tests, or raise the general request limit.
- Change what the alerts inbox does: where the bell sits, the live message and its 10 seconds, and the 30 second check stay.
- Make a rail button smaller than it is today.

## Notes

Decide: none. Surfaces: none. Origin: HEL-517 (PR #1652).

Owner's rulings (2027-01-01, via the driver): "Tighter spacing" = gaps shrink so that everything fits at 400 px without
scrolling; a still shorter window may overflow. Count the optional "Expand list" button too. The inbox: keep the bell
above Settings, the 10 second message on one device, the empty inbox at release.

Tests: `e2e/hel1750-actions-menu-viewport-fit.spec.ts:102` (dark, light), `e2e/hel1628-source-sample-label.spec.ts:150`.
