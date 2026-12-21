## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed `14c9a925c68a799600ea71720eeb4e5aa829c92e` against base `c4752535723f43631d372a0e052f1965a4f422f5` (resolved live).

The feature works end to end as far as it can be tested without Google. Three small defects in the new form block it. All three are in
`AddSourceModal.tsx` and `GoogleSheetsSourceForm.tsx`.

### What I verified (with evidence)

Evidence root `E` = `/home/matt/Development/helio/.concertino/runs/HEL-514/evidence/.concertino/scratch/HEL-514/skeptic1`

**Client against the real server.** I ran the lane backend twice, on `helio_hel514`, with my own Chromium on port 5946.

- Grant not configured: Connect answers the real `503`, and the form shows "Google Sheets is not available yet."
- Grant configured with dummy client values: the real start answer sent the browser to
  `https://accounts.google.com/o/oauth2/v2/auth` with the `spreadsheets.readonly` scope, the configured redirect URI, a state and PKCE. I
  intercepted only that host. The real callback, given `error=access_denied` and the real state, returned to `/sources` with the form
  filled and the curated message (`E/roundtrip.txt`, both themes, 1280 and 390 wide).
- The connected status was stubbed. The create after it was real and answered the source plus a `fetchError`. Reconnect from that state
  reopened no form and named the source to refresh.
- Return from the create-pipeline modal (both widths) and from add root (desktop): the route, the Sheets tile, the values and the "return to
  your pipeline" line are there. My phone add-root step did not find its button, so that case rests on evaluation-3.
- A connector stored without a brand lists under Google Sheets and not under REST API.

**Acceptance criteria and fold-ins, traced in the code.**

| Item | Result |
| --- | --- |
| Tile through the brand registry | Met: `ConnectorBrandRegistry.scala`, `brandForms.ts` |
| End to end from the UI | Met up to Google's own page; see the change requests for the form |
| MCP tool | Met: `googleSheetsSource.ts` maps connector rows by field, sends an empty credential, never parses `fetchError` |
| Fold-in 1, stored brand and brand-aware create sites | Met; the brand-kind test uses a `sql`-kind brand |
| Fold-in 2, logo | Generic `sheet` icon, with the reason recorded. It sits well beside the BigQuery icon |
| Fold-in 3, grant step | Met |
| Fold-in 4, `cd-backend.yml` | One value added, nothing of main's removed; origin matches `docs/deployment.md` |
| Fold-in 5, HEL-504 leftovers | (b) fixed; (a), (c), (d) recorded in `leftovers.md` |
| Fold-in 6, no MCP deploy | Tests only |

`RestRowShape.scala` is unchanged, and nothing added matches on `fetchError` wording. The merge drops nothing of HEL-527 or HEL-578.

**Gates I ran:** frontend jest for the touched areas (34 suites, 304 tests), helio-mcp (3 suites, 33 tests), backend brand, connector, Sheets,
BigQuery and credential-surface specs (25 suites, 253 tests), frontend typecheck. All pass. I did not re-run the full suites, lint or e2e.

### Verdict: REFUTE

### Change Requests

1. **"Name is required." never goes away on the Sheets form.** Press Create with no name, type a name, fill the rest and press Create again. The
   source is created, and the final state still shows a red "Name is required." under the name "Orders". It happened every time, at
   both widths (`E/stale-desk.png`, `E/stale-phone.png`, `E/stale.txt`).
   - Cause: `onNameMissing` in `AddSourceModal.tsx` sets the modal's `error`. Every other create handler calls `setError(null)` when it
     submits. The Sheets form owns its Create and only clears its own `error`, and `handleNameChange` clears `nameInvalid` only.
   - The same leftover state shows another tile's message under the Sheets name field. "URL is required." from the Text tile stayed there
     after the switch (`E/enter.txt`).
   - Fix: clear the modal's `error` when the name is edited, when the Sheets form submits, and on a tile change. Add a test that shows the message,
     types a name and expects it gone, and one for the tile change. Both must be red first.

2. **Enter does not submit the Sheets form.** With every field valid and Create enabled, Enter in Spreadsheet, Tab and Range sent no request
   (`E/enter.txt`). DESIGN.md section 8 says "Keyboard operable; dialogs handle Enter/Escape", and the REST, CSV, Manual, Text, PDF and Image forms
   and the Add connector modal are all real `<form>` elements with a submit button. This one is a `<div>` with a click handler.
   - Fix: make it a `<form>` with `onSubmit` and a `type="submit"` Create. The other buttons are already `type="button"`. Enter must do nothing while
     Create is disabled. The source name field sits outside the form, so give it `form="<id>"` or move it in, so Enter works there too.
   - The connector picker's own modal is already portalled, so no form nests in the DOM. Check that its submit does not reach this form.
   - Keep the existing test that Enter does not run the REST preview, and add one that Enter creates exactly one source.

3. **The "created but could not be read" state is silent, and focus is lost.** After a keyboard Create, the whole form is replaced, focus
   falls to `<body>`, and the message is in no live region or alert (`E/roundtrip.txt`: `unread focus BODY`, `live? false`). A screen-reader user hears
   nothing, although this state tells them that the source already exists.
   - It is also off pattern. Design D5 says to follow `EditSourceSettings`, which uses `InlineError variant="banner"` (`role="alert"`). The only
     other two users of the raw `add-source-modal__error` paragraph, `SqlTab` and `BigQueryForm`, both set `role="alert"`.
   - Fix: show the sentence and the server text in one `InlineError` banner, as `EditSourceSettings` does, and move focus to a sensible
     place in the new state. Test the alert and the focus.

### Non-blocking notes

- Focus also falls to `<body>` after Connect answers `503` and after Disconnect, because the pressed button is removed. The panel is a polite live
  region, and Tab continues inside the dialog, so this is minor. Moving focus in the panel would fix both.
- Before any grant exists, the connector note says requests "read with the account you have connected". "With your connected Google account, once you
  connect it" would be true in both states.
- In the read-failure state of a nested return, "Finish adding the source, then return to your pipeline." is still shown although the source exists.
- "Tab and range are required." is one message under the form and marks neither field. The spreadsheet error is shown on its field.
- On a phone the return toast covers Disconnect and part of Close until it closes or is dismissed. That is the app's toast position, not this change's.
- The Add connector modal has no gap between the name field and the "Base URL" label. evaluation-2 reports the same gap in the generic one.
- A bad range can be corrected afterwards only by editing the raw endpoint path. That is leftover (a) and belongs in the PR body as listed.
- `tasks.md` and `leftovers.md` are ready for the PR body: owner console steps, and in bold that the next release turns Connect on.
