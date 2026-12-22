## Why

When the connector list fails to load, the REST source form's connector picker says "No REST Connector yet" and
offers to create one. That claim is about a list that was never read, and it invites a duplicate connector. HEL-514
fixed this for the Google Sheets form only, behind an opt-in prop on the shared picker.

## What Changes

- `ConnectorSelectField` always shows a failed list load as a failure banner with Retry (the HEL-514 behaviour), for
  every caller. The empty state ("No ... Connector yet" plus "+ Create new Connector") appears only when the list
  loaded and holds no connector of the brand.
- The `retryOnFailure` opt-in prop is removed, and the Google Sheets form stops passing it.
- Retry re-requests the list; the rest of the form (fields already typed) is kept.
- HEL-514's guard test that pinned the REST form's old output is replaced by tests of the new behaviour.

## Capabilities

### New Capabilities

### Modified Capabilities

- `connector-brands`: the shared connector picker distinguishes a failed list load from an empty one, for every form.

## Non-goals

- The edit-source settings view (`EditSourceSettingsRest`), which shows the stored connector read-only and never
  offers to create one.
- The Connectors page and proposal-review connector lists (separate components with their own failure handling).
- Any change to `connectorsSlice` or the `/api/connectors` route.
- The create-path row-cap toast (HEL-2225, PR #1558) and feature flags (HEL-2216, PR #1554).

## Impact

- `frontend/src/features/sources/ui/forms/ConnectorSelectField.tsx` (prop removed, failure branch unconditional).
- `frontend/src/features/sources/googleSheets/GoogleSheetsSourceForm.tsx` (one prop line removed; shared with PRs
  #1558 and #1554, which edit other lines of it).
- Jest tests under `frontend/src/features/sources/`; possibly one new e2e spec for the REST form.
- No backend, schema or migration change.
