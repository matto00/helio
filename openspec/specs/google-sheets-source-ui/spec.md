# google-sheets-source-ui Specification

## Purpose
How a person adds a Google Sheets source from the UI: the brand tile, the range form, the read-only Google grant
handoff and return, disconnect, and the state shown while the grant is not available.

## Requirements

### Requirement: Google Sheets source form

Selecting the Google Sheets tile in the Add source picker SHALL show a form with a spreadsheet field (accepting a
spreadsheet id or a `docs.google.com/spreadsheets/d/<id>/...` URL), a tab field, an A1 range field, the Google Sheets
connector picker and its own Create action; the modal's "Preview schema" step SHALL NOT be shown for it. Create SHALL
send a `rest_api` source on the selected Sheets connector with `config.parameters` `{spreadsheetId, tab, range}`,
where `spreadsheetId` is the id extracted from a URL. It SHALL NOT ask for an endpoint, method, headers, pagination or
credential. When the create answers with a `fetchError`, the source already exists: the form SHALL say it was created
but could not be read yet, followed by the server's `fetchError` text, refresh the source list and SHALL NOT offer Create again.
The Range field's hint SHALL say that the first row names the columns and that up to 1,000 rows are read (the default
row cap, `SourceReadLimits.DefaultRowCap`); a range over a read limit (HEL-2203: columns, name length, cells, name characters times rows read at most 16,777,216) is refused by the
server and its text is shown as the `fetchError`, never matched or reworded by the form.

#### Scenario: URL is reduced to the id
- **WHEN** the user enters `https://docs.google.com/spreadsheets/d/AbC_123-x/edit#gid=0`, tab `Sales`, range `A1:D50` and creates
- **THEN** the request body carries `parameters` `{spreadsheetId: "AbC_123-x", tab: "Sales", range: "A1:D50"}`

#### Scenario: Unparseable spreadsheet input
- **WHEN** the spreadsheet field holds text that is neither an id nor a Sheets URL
- **THEN** the form shows a field error and sends no request

#### Scenario: No preview step
- **WHEN** the Google Sheets tile is selected
- **THEN** there is no "Preview schema" button, and the form's own Create button creates the source

#### Scenario: Read failure after create
- **WHEN** the create answers with the created source and a `fetchError` (for example a bad range)
- **THEN** the form says the source was created but could not be read yet, followed by the server's `fetchError` text,
  the source appears in the source list, a "Reconnect Google Sheets" action is offered, and there is no Create button
  that would make a second source

#### Scenario: Grant state comes from the status route
- **WHEN** the form decides whether the user has a Google grant
- **THEN** it uses `GET /api/google-sheets/oauth` and never the wording of a `fetchError`

#### Scenario: Revoked grant
- **WHEN** the status reads `connected: true` but Google refuses the stored grant, so the create answers a `fetchError`
- **THEN** the form shows that `fetchError` text and the "Reconnect Google Sheets" action

### Requirement: Grant handoff and return

When the user has no Google Sheets grant (`GET /api/google-sheets/oauth` answers `connected: false`), the Google Sheets
form SHALL show a "Connect Google Sheets" action and SHALL NOT enable Create. The action SHALL call
`POST /api/google-sheets/oauth/start` and navigate the browser to the returned consent URL, after saving the current
route and the form's entered values (including the source name and the chosen connector) in session storage; from the
created-but-unreadable state it SHALL save the route and the created source instead of the values. When the app loads with a `googleSheets` query parameter, it
SHALL remove that parameter from the URL, return to the saved route, open the Add source modal on the Google Sheets
tile with the saved values, and show the outcome: connected, or a curated message for each failure status the callback
sends. A return saved from a source's own page SHALL go back to that page and open no modal. Saved values SHALL be used once and then cleared, and ignored after 15 minutes. When the Add source modal was
opened from inside another modal (pipeline creation, add root), the return SHALL restore the route and the Add source
step only, and say that the outer step must be resumed by hand.

#### Scenario: No grant
- **WHEN** a user with no grant selects the Google Sheets tile
- **THEN** the form shows "Connect Google Sheets" and Create is not enabled

#### Scenario: Round trip lands where the user was
- **WHEN** the user entered a spreadsheet, tab and range on the Sources page, clicked Connect, and the browser came
  back to `/home?googleSheets=connected`
- **THEN** the app returns to the Sources page, the Add source modal is open on Google Sheets with the same values,
  the `googleSheets` parameter is gone from the URL, and Create is enabled

#### Scenario: Return from a nested host
- **WHEN** the user started Connect from the Add source step of the create-pipeline modal and came back connected
- **THEN** the route is restored and the Add source modal is open on Google Sheets with the values, with a line saying
  the pipeline step must be resumed after adding the source

#### Scenario: Reopen survives the Sources page's own cleanup
- **WHEN** the return lands on `/sources` in development, where StrictMode runs the Sources page's unmount cleanup
  (which closes the Add source modal) at mount
- **THEN** the Add source modal is open on Google Sheets with the saved values once the page has settled

#### Scenario: Return after the source was already created
- **WHEN** a create answered a `fetchError`, the user clicked Connect or Reconnect from that state, and came back connected
- **THEN** the user is on the page they left, a notice says Google Sheets is connected and names the created source to
  refresh, no Add source form is reopened, and no second source can be created from the same values by that return

#### Scenario: Read failure in a restored form stays visible
- **WHEN** the user came back connected to the restored form, clicked Create, and the create answered a `fetchError`
- **THEN** the modal stays open showing that the source was created but could not be read, with the server's text and
  the Reconnect action and no Create button, until the user closes it

#### Scenario: Saved values belong to the user who saved them
- **WHEN** the user signs out, or a different user is signed in when the return lands (including after an expired session)
- **THEN** the saved return state is removed and none of it is shown, while the same user returning normally still gets
  the form back

#### Scenario: Restored values are used once
- **WHEN** the restored modal is closed, or the user navigates to another page with it open
- **THEN** the restored values are cleared, and the next Add source modal opens empty on the default tile

#### Scenario: Consent refused
- **WHEN** the browser lands on `/home?googleSheets=access_denied`
- **THEN** the user is returned to the saved page and sees a curated message that access was not granted, never the
  raw status code

#### Scenario: Landing with nothing saved
- **WHEN** the app loads with `?googleSheets=connected` and no saved return state
- **THEN** the parameter is removed and the user stays on Home with a short connected notice

### Requirement: Grant not available

When `POST /api/google-sheets/oauth/start` answers `503` with code `GOOGLE_SHEETS_UNAVAILABLE`, the form SHALL show a
curated "Google Sheets is not available yet" state and SHALL NOT show the raw server message or navigate away. Any
other start failure SHALL show one curated message.

#### Scenario: 503 at start
- **WHEN** the user clicks Connect and start answers `503 GOOGLE_SHEETS_UNAVAILABLE`
- **THEN** the form shows the "not available yet" state and the page does not navigate

### Requirement: Disconnect

A connected user SHALL be able to disconnect Google Sheets from the form; disconnect SHALL call
`DELETE /api/google-sheets/oauth` and return the form to the not-connected state.

#### Scenario: Disconnect
- **WHEN** a connected user clicks Disconnect
- **THEN** `DELETE /api/google-sheets/oauth` is sent and the form shows "Connect Google Sheets" again

### Requirement: No masked credential for a credential-less connector

The Edit connector modal SHALL NOT show a masked stored-credential placeholder for a connector whose auth type holds
no credential (`oauth2`, `none`).

#### Scenario: Sheets connector edit
- **WHEN** the user opens Edit on a Google Sheets connector
- **THEN** no `••••••••` credential placeholder is shown

#### Scenario: A create that ends after the user left the form
- **WHEN** a Sheets create is running and the user picks another tile, closes the modal, or closes and reopens it, and the create then ends
- **THEN** the result is said in a toast only (success; a warning "Created ..., but the sheet could not be read yet:" followed by the server's `fetchError` text as is; or an error for a failed create)
- **AND** the modal is not closed (a reopened modal included), what the user is typing is kept, the host's `onCreated` is not called, the source is not selected, and the source list is refreshed
