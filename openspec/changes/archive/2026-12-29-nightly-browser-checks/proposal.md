# Nightly browser checks with an alert

## Why

HEL-2299 took the second theme and extra screen sizes off pull requests. Nothing runs most of those copies now, the weekly
slow run tells nobody when it fails, and a release can ship a commit they never saw. Tests that fail and then pass on a rerun
cost 106 reruns in December and nobody owns them.

## What Changes

- `e2e-slow.yml` becomes the nightly run: it also runs the theme and size copies HEL-2299 removed, in several jobs, and skips
  a night when `main` has not changed.
- A red night opens a Linear ticket, or adds one comment to the open one, with the failed tests and the commits since the last
  green night.
- Failed browser tests are written as annotations on every CI browser job. The nightly run counts tests that failed and then
  passed on a rerun of the same commit; two in 14 days open a repair ticket.
- `cut-release.sh` refuses a commit without a green nightly result, with one override.
- The nightly cost is measured and written down.

## Capabilities

### New Capabilities

- `nightly-browser-alerts`: tickets for red nights and for tests that repeatedly fail and then pass.
- `release-nightly-gate`: the release script's nightly check and its override.

### Modified Capabilities

- `e2e-slow-lane`: nightly instead of weekly, wider selection, skip rule, a result that counts per commit.

## Impact

`.github/workflows/e2e-slow.yml`, `.github/workflows/ci.yml` (comment and one selftest line), `playwright.config.ts` (one
reporter), about 40 e2e files (loop lists and tags only), new `scripts/nightly/`, `scripts/release/`, docs. No product code. No
workflow permission grows: everything stays `contents: read`. One GitHub secret is used, `LINEAR_CI_API_KEY`.
