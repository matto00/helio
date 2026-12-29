## MODIFIED Requirements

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

