# HEL-2233: Google Sheets return e2e tests fail on main since 2026-12-22 04:09

## Description

The last three main CI runs fail the Google Sheets return-from-Google e2e tests. Every PR's e2e now fails them too, so no PR can merge on a clean CI.

* 51084778537 (92412ad1e): `hel514-google-sheets-connector-list.spec.ts:20`, `:59`, `hel514-google-sheets-return.spec.ts:23` (desktop and phone)
* 51064693873 (991907455): connector-list `:20` (x2), `:59`
* 50969486267 (a7a4c4c5d): connector-list `:59`
* 50959858033 (81bce1272, 03:05Z) and earlier runs were green.

The failing step is `expect(getByText('Google Sheets is connected.')).toBeVisible()` on the return from Google, before any create. PRs #1553, #1554, #1555, #1557 and #1558 hit the same tests. Reruns sometimes pass, so it may be intermittent, with a much higher rate since 04:09Z.

The commits in that window (#1552 settings.json, #1553 gitignore and .cursor removal) change no runtime code. A time-dependent fixture or state (an expiry, a date) is a hypothesis, not checked.

Priority: High. Labels: Bug, Follow-up. Related: HEL-514 (origin).

## Acceptance Criteria

* The root cause is found with a red reproduction.
* The fix makes these specs pass on several CI runs in a row, on desktop and phone.

## Driver brief additions (binding, see the driver prompt p2233.txt)

* Reproduce red locally first (repeat the three spec files at 2 Playwright workers on main, capture a failure trace). If they never fail locally, say so and use CI traces plus targeted CI runs on the branch.
* Fix the cause, not the test. A spec-side cause (race, hardcoded date) is fixed in the spec with a stated reason why the product is right; a product-side cause (useOAuthReturn, the callback route, the stored return record) is fixed in the product with a red-first test.
* Proof: at least three consecutive green CI runs of the e2e legs that hold these specs, desktop and phone.
* Report which lines of useOAuthReturn.ts or the hel514 specs change, so PR #1554 (HEL-2216, parked) can merge main cleanly. Do not edit #1554's branch.

## Premise validation (orchestrator, Setup)

* Confirmed the three failing runs and the green run before them.
* The hel514 specs only exist since 44cef5165 (HEL-514 merged 2026-12-22 00:14Z): only four green main runs preceded the first red, and connector-list `:59` in run 51084778537 fails at line 87 (the list-failed alert), its call log "waiting for .../home?googleSheets=connected navigation to finish", not at the connected banner.
