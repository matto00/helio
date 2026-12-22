## Why

Since 2026-12-22 04:09Z, every main CI run fails the HEL-514 Google Sheets return-from-Google e2e tests
(`hel514-google-sheets-connector-list.spec.ts:20`, `:59`, `hel514-google-sheets-return.spec.ts:23`), and every PR's e2e
fails them too. No PR can merge on clean CI, so this blocks the whole queue. The specs landed only at 00:14Z the same day
(HEL-514, 44cef5165), so "flaky since birth" is as likely as "something changed at 04:09Z". The cause is not yet known.

## What Changes

- Reproduce the failure red (locally, at 2 Playwright workers, or from CI traces plus targeted branch CI runs when it
  never fails locally) and record that red run verbatim before any fix.
- Find the probe-confirmed root cause of why the form does not show "Google Sheets is connected." (and, for `:59`,
  why the list-failed alert never appears) after the stubbed return from Google.
- Fix the cause where it lives:
  - in the hel514 specs or their helper `e2e/support/hel514Sheets.ts`, if the specs race or depend on time, with a
    written reason why the product is right; or
  - in the product (`useOAuthReturn.ts`, the return record in `googleSheetsReturnState.ts`, the grant panel, or the
    callback route), with a red-first jest or e2e test that fails on the old code.
- Prove it with at least three consecutive green CI runs of the e2e legs that hold these specs, desktop and phone.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None at planning time. If the root cause is a product defect that changes behaviour stated in
`openspec/specs/google-sheets-source-ui/spec.md` ("Grant handoff and return"), the executor adds a MODIFIED delta for that
requirement and removes `skip_specs` in the same change.

## Impact

- `e2e/hel514-google-sheets-*.spec.ts`, `e2e/support/hel514Sheets.ts` (likely), and possibly
  `frontend/src/features/sources/googleSheets/*` (product fix path).
- PR #1554 (HEL-2216, parked) edits `useOAuthReturn.ts` and moves these specs: the PR body lists every changed line range
  in those files so #1554 can merge main cleanly.
- No backend, schema or migration change expected.

## Non-goals

- Not skipping, quarantining, retrying (`retries`), or lengthening timeouts on these specs to hide the failure.
- No change to unrelated flaky specs on the brief's flake list.
- No edit to PR #1554's branch.
