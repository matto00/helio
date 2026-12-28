# Sign-ins left on the form, and why

Line numbers are those of the changed tree.

## Sign-in, sign-up, session and sign-out tests (owner rule)

- `auth-cookie-migration`, `hel1577`, `hel1715` (both files), `hel1716`, `hel1923`, `hel2161`, `hel1010`: untouched.
- `hel1562-landing-page.spec.ts:59`: `form: true` (the one site there a shared helper would have switched).
- `hel1634-logout-user-switch.spec.ts`: untouched.
- `hel1575-dashboard-tabs-warm-and-palette-warm-cache.spec.ts`, the two sign-out tests: `openThreeTabs(..., { form: true })`.

## Kept for a reason at the site

- `hel2094-shared-pipelines-palette-recents.spec.ts:162`: `form: true`. It opens `/`, which needs the
  `helio.signedIn` marker the form leaves (D5).
- `hel514-google-sheets-return.spec.ts` "a record saved by one user is not shown to a second user on the same tab":
  its subject is a user switch in one tab; kept when unsure (C2).
- `hel1572-appearance-preferences-type-style-saves.spec.ts:39` (`newDeviceLogin`): signing in on a new device is the
  path the test walks.
- `hel1572-appearance-preferences-type-style-no-flash.spec.ts:62, 96`: same, and both then type into the form of a
  second context.

## The focus guard (D7): tried, then left as it was

`focus-presence-guard.spec.ts` was switched to `signInWithCookie` and run. Its population changed: `/settings` measured
55 focusable elements in both themes, against 54 on base (cc598434d), the same in both passes. The page's session used
to be a copy of the register session, so the user had no "Signed in" audit row; the helper adds one, and the guard
measures it. D7 says to leave the site in that case, so the file is unchanged from base and the user keeps one audit
row ("Registered account"). (`/home` read 21 in the first pass and 20 in the second and on base: it varies on its own.)

The contrast guard stays switched: it already signed in over the API, so it has one "Signed in" row before and after.
96 of its 98 population lines equalled a base run; the two that differed (`/home@1100`, 10 on base against 9) read 9
on base too when the two trees were run back to back, so that count moves with the time of the run.

## Files HEL-2308 edits (not touched)

`hel1582*` (with `support/hel1582Phone/**`), `hel1631*`, `hel1685-draft-polish`, `hel2288*` (with
`support/hel2288.ts`). The static count finds no test in them that reaches the cookie sign-in, so they are unchanged in
behaviour too.

## Sites that use the open app page, or a wrapper that serves both kinds (D6)

These keep the form because `registerAndLogin` has neither `isolate` nor `waitForShell` there. They come from the
static "needs-page" class (call-sites.txt) plus the mixed wrappers D6 names. **They were not read one by one**: some
may turn out to be plain swaps, and that was not attempted.

- `hel1574-shell-rail-rail-and-list.spec.ts`: 27, 67, 85
- `hel1578-home-page.spec.ts`: 35, 55
- `hel1579-pipeline-spine-layout-layout-and-accent.spec.ts`: 115, 157
- `hel1579-pipeline-spine-layout-selection-and-sweep.spec.ts`: 129
- `hel1585-document-never-scrolls-guard-preconditions.spec.ts`: 46
- `hel1585-document-never-scrolls-route-tour.spec.ts`: 138
- `hel1628-source-sample-label.spec.ts`: 152, 211
- `hel1668-header-meta.spec.ts`: 25, 83
- `hel1668-phone-sheet.spec.ts`: 41, 96, 193, 226
- `hel1668-schema-panel-copy.spec.ts`: 50, 79, 118, 178, 260
- `hel1675-shared-hover.spec.ts`: 310, 362
- `hel1684-draft-structural-phone-and-kept.spec.ts`: 72, 151, 189
- `hel1704-narrow-preview-title.spec.ts`: 66
- `hel1733-draft-outputs-shapes-drafts-kept-drafts.spec.ts`: 71, 146, 179, 213
- `hel1733-draft-outputs-shapes-drafts-live-output-and-discard.spec.ts`: 40, 74, 116, 169
- `hel1734-draft-roots-add-and-remove.spec.ts`: 42, 81
- `hel1734-draft-roots-discard-keep-and-screenshots.spec.ts`: 34, 56, 93
- `hel1735-feature-hover-desktop-hover.spec.ts`: 261
- `hel1735-feature-hover-row-actions-reveal.spec.ts`: 61
- `hel1735-feature-hover-touch-tap.spec.ts`: 36
- `hel1752-output-editor-footer-fit.spec.ts`: 266, 282, 301, 319
- `hel1763-output-editor-preview-scroll.spec.ts`: 150, 170
- `hel1775-output-editor-chart-fills-card.spec.ts`: 88
- `hel1790-hover-probe.spec.ts`: 35
- `hel1822-auto-run-trigger-badge.spec.ts`: 64
- `hel1905-deleted-output-preview.spec.ts`: 69
- `hel2033-pipeline-resizable-panes-fit-and-chart.spec.ts`: 32
- `hel2033-pipeline-resizable-panes-handles.spec.ts`: 27
- `hel2257-twitch-source.spec.ts`: 26
- `hel2271-signed-webhook.spec.ts`: 188
- `hel2283-twitch-reconnect-disconnect.spec.ts`: 93, 94
- `hel2286-dataset-rows-load-error.spec.ts`: 49
- `hel514-google-sheets-return.spec.ts`: 170
- `hel542-snowflake-source.spec.ts`: 40
- `hel568-s3-source.spec.ts`: 40
- `hel604-webhook-source.spec.ts`: 140, 207
- `hel606-incremental-sync.spec.ts`: 102
- `hel773-top-anchored-mobile-nav-sheet-scrim-motion-and-reopen.spec.ts`: 231 (writes browser storage after sign-in)
- `hel908-tail-attach.spec.ts`: 47
- `support/hel1684-draft-structural/mode.ts`: 39, 93
- `support/hel1733-draft-outputs-shapes/mode.ts`: 39, 83
- `support/hel2029-backgrounds.ts`: 114
- `support/modalScrollExtent/suite.ts`: 46, 103

## Seeded before the sign-in (D8a): read, switched, none kept

`hel2042-proposal-review-summary`, `support/hel2043-proposal-card.ts` (and its callers) and
`hel2083-image-background` seed first and sign in after. Each opens its own page afterwards. The negative assertions
read (the Home ones in `hel2043-table-board`, the "Orders"/"Total" ones in `hel2043-proposal-card-refresh`, the id and
text ones in `hel2042`) each follow a positive assertion on the same screen, so none can pass because nothing loaded.
Not every `toHaveCount(0)` in the other `hel2043-*` card specs was traced one by one.

## Not run by this change

- Quarantined (`testIgnore`): `hel909-output-picker-panel-sheet.spec.ts` reaches the cookie sign-in through its
  `isolate: true`; type-checked only. The `*.regression.spec.ts` files are type-checked only.
- `@prod-build` tests: the static count over `HELIO_E2E_PROD_BUILD=1 playwright test --list` finds none that reach the
  cookie sign-in.
- `e2e/device-plans/**`: not part of any project here; unchanged.
