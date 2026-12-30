# connectors-page-ui Specification

## Purpose
Frontend spec for the Connectors page: create/list/edit/delete/rotate saved credentialed hosts,
with the shown-once credential UX, implicit-Connector presentation, and dependent-aware deletion.

## Requirements

### Requirement: /connectors route renders ConnectorsPage
The frontend SHALL register a `/connectors` route via React Router that renders `ConnectorsPage`.
The sidebar SHALL include a nav link "Connectors" alongside the existing Data Sources / Data
Pipelines links.

#### Scenario: Navigating to /connectors shows ConnectorsPage
- **WHEN** the user navigates to `/connectors`
- **THEN** `ConnectorsPage` is rendered with the Connectors list (or its empty state) visible

### Requirement: ConnectorsPage lists Connectors
`ConnectorsPage` SHALL dispatch a fetch of the user's Connectors on mount and render one row per
Connector showing: name, kind, base host/URL, and a masked credential placeholder.

#### Scenario: Empty Connectors state
- **WHEN** `GET /api/connectors` returns an empty list
- **THEN** a shared `EmptyState` component is rendered rather than one-off markup

#### Scenario: List row never contains the credential
- **WHEN** the Connectors list renders
- **THEN** no row displays the raw or masked-but-derived credential value — only a fixed
  placeholder indicating a credential is set

### Requirement: Create form is credential-once, kind-driven
The create form SHALL collect name, kind (`rest_api` first — the form does not hardcode this as
the only kind), base host/URL, auth type (none / bearer / api key with header-or-query
placement), and the credential value (omitted entirely when auth type is none). On success, the
credential input SHALL NOT be retained in any client-side state beyond the single submission.

#### Scenario: Create a Connector with a credential
- **WHEN** the user submits name/kind/baseUrl/authType=bearer and a token value
- **THEN** `POST /api/connectors` is called with those fields and, on success, the created
  Connector appears in the list with a masked-credential placeholder, not the entered value

#### Scenario: Create a no-auth Connector
- **WHEN** the user submits name/kind/baseUrl/authType=none with no credential entered
- **THEN** `POST /api/connectors` is called with an empty credential and succeeds — the form
  does not block submission on a missing credential in this case

### Requirement: Credential is shown exactly once, never re-displayed
Once a Connector is created, no subsequent view of that Connector (list, detail, or edit form)
SHALL display, reveal, or offer to reveal its credential value in any form.

#### Scenario: Editing a Connector never shows the existing credential
- **WHEN** the user opens the edit form for an existing Connector
- **THEN** the credential field shows a masked placeholder and a "Replace credential" action,
  never the actual value or an empty field that could be mistaken for data loss

### Requirement: Credential rotation via a dedicated action
`ConnectorsPage` SHALL provide a "Replace credential" action per Connector that holds a credential, reusing the same
credential-entry component the create form uses, that submits only the new credential value via
the dedicated rotation endpoint. A credential SHALL never be sent with the general edit-fields
submission; when the edit form moves a Connector to another origin it sends the credential and the
new base URL to the rotation endpoint. Every rotation from the page SHALL send, as the expected base URL,
the stored address the dialog is showing, and "Replace credential" SHALL name the origin of that address. An origin SHALL be named
with its host as the server uses it: a numeric host is never rewritten to another notation.
After a conflict the page SHALL read the Connector again, keeping what was typed, and show and send the
fresh address. When that address differs from the one shown, the message SHALL say that the address changed,
name the new one and ask to check it. A pending Connector SHALL offer no such action, and no masked placeholder.

#### Scenario: Rotate a Connector's credential
- **WHEN** the user clicks "Replace credential", enters a new value, and confirms
- **THEN** `PUT /api/connectors/:id/credential` is called with the new value and the address the dialog named, a success
  confirmation is shown, and the credential field returns to the masked placeholder state

#### Scenario: The list changes under an open dialog
- **WHEN** the stored address the page holds changes after the dialog showed an address
- **THEN** the rotation still sends the address the dialog shows

#### Scenario: A conflict reads the address again
- **WHEN** the rotation answers a conflict
- **THEN** the typed values stay and the next attempt names and sends the stored address as it is now
- **AND** when that address differs from the one shown, the message says it changed and names it

#### Scenario: Rotation is presented as irreversible
- **WHEN** the user opens the "Replace credential" action
- **THEN** the UI states that the existing credential cannot be viewed or recovered and that
  submitting replaces it immediately

#### Scenario: A numeric host with a leading zero
- **WHEN** the stored base URL is `https://010.0.0.1/v1`
- **THEN** the dialog names `https://010.0.0.1`

#### Scenario: A pending Connector has nothing to replace
- **WHEN** the edit form of a pending Connector is open
- **THEN** it says that the Connector is waiting for its credential, with no masked placeholder and no "Replace credential" or
  "Change sign-in settings"

### Requirement: Implicit Connectors are visually distinguished
A Connector synthesized by the legacy dual-support path (`config.implicit === true`) SHALL
appear in the list visually distinguished from user-created Connectors (e.g. a badge/label
indicating it was auto-created from an existing source), never hidden and never presented as
indistinguishable from an explicitly-created Connector.

#### Scenario: Implicit Connector shows a distinguishing badge
- **WHEN** the list includes a Connector whose stored config has `implicit: true`
- **THEN** that row displays a badge/label (e.g. "Auto-created") that a user-created Connector's
  row does not

### Requirement: Dependent sources are visible proactively, not only on a blocked delete
Every Connector row SHALL display its dependent count (how many sources currently reference it),
sourced from the backend's `dependentCount` field, at all times — not only when a delete attempt
is blocked.

#### Scenario: Dependent count shown on every row
- **WHEN** the Connectors list renders
- **THEN** each row displays its dependent count (including "0" when no sources reference it)

### Requirement: Deletion surfaces dependents clearly
When a delete is blocked because dependent sources reference the Connector, the UI SHALL
surface that explicitly — that deletion is blocked and why, referencing the same dependent count
already shown on the row — rather than presenting a bare or generic failure.

#### Scenario: Delete blocked shows dependent explanation
- **WHEN** the user attempts to delete a Connector and the backend returns 409
  `ConnectorHasDependents`
- **THEN** the UI displays a message explaining the Connector cannot be deleted because N
  sources depend on it (N from the Connector's dependent count), distinct from a generic error
  toast

#### Scenario: Delete succeeds with no dependents
- **WHEN** the user deletes a Connector with no dependent sources
- **THEN** `DELETE /api/connectors/:id` is called and, on success, the Connector is removed from
  the list

### Requirement: Connection-test reuses the existing affordance, for saved Connectors only
`ConnectorsPage` SHALL reuse `TestConnectionAffordance`/`POST /api/sources/test` for testing an
already-saved Connector's configuration (from the list row or edit modal), posting
`{ type: "rest_api", config: { connectorId } }` — never a second test mechanism, and never
offered inline during the create form before the Connector exists (a saved credential cannot be
read back client-side, so no pre-save test payload can faithfully include its auth).

#### Scenario: Test a saved Connector's configuration
- **WHEN** the user triggers connection-test from the Connectors page for an existing Connector
- **THEN** the existing `TestConnectionAffordance` component posts
  `{ type: "rest_api", config: { connectorId } }` to `POST /api/sources/test`, and the result
  (success/failure) is displayed inline

#### Scenario: No test action during creation
- **WHEN** the user is filling out the create form for a new Connector
- **THEN** no connection-test action is offered until after the Connector has been created

### Requirement: Touch targets meet the 44px floor
Every interactive control on `ConnectorsPage` (buttons, action icons, form inputs) SHALL meet
the 44px mobile touch-target floor at 430px and 768px viewport widths, verified by HEL-813's
rendered-geometry probe (`e2e/support/touchTargetProbe.ts`).

#### Scenario: Touch targets pass at 430px and 768px
- **WHEN** HEL-813's touch-target sweep runs against `/connectors` at 430px and 768px
- **THEN** every interactive control on the page meets the 44px floor

### Requirement: The Connectors list refreshes after an undo removed an inline source
When a patch-set undo reports that it removed an inline source, the client SHALL invalidate its cached Connectors list so the next Connectors view refetches it, because the server may have removed that source's implicit Connector.

#### Scenario: Undo removed an inline source
- **WHEN** an undo outcome lists an inline source as `removed`
- **THEN** the cached Connectors list is marked stale and is refetched on the next Connectors view

#### Scenario: Undo removed nothing
- **WHEN** an undo outcome lists inline sources only as `kept` or `alreadyGone`, or lists none
- **THEN** the cached Connectors list is unchanged

### Requirement: Connector row and row-action hovers clear the state-surface floor

On a pointer that can hover, the connector table row, its actions-menu trigger and its standalone "Test connection" button SHALL each show a hover drawn from its DESIGN.md §5 recipe whose background measures at least 1.10 against the backdrop it sits on, in both light and dark themes and at every width. The hover SHALL be declared inside `@media (hover: hover)`.

#### Scenario: Hover is visible in both themes

- **WHEN** a mouse pointer hovers the connector row, its actions trigger, or the "Test connection" button, in light or dark theme
- **THEN** the HEL-866 state-surface contrast guard measures the hovered background at 1.10 or more against its resolved backdrop

#### Scenario: Touch leaves no sticky hover

- **WHEN** the page is used with a pointer that cannot hover
- **THEN** none of these hover rules apply

### Requirement: The edit form asks for the credential when the address changes
When the base URL typed in the edit form is on another origin than the stored one and the Connector's auth kind is
neither `none` nor `oauth2`, the form SHALL ask for the credential before the save, name the origin it will be sent to, and keep Save disabled until it is entered.
It SHALL keep asking while that origin is typed, also when the stored address meanwhile becomes the typed one, and SHALL never report
a save that dropped a credential entered in it.
For a pending Connector the form SHALL say that it cannot move to another address. The form SHALL send only the fields that differ
from the values it opened with. When the server refuses a move the form did not recognise, the form SHALL offer a way to enter the
credential for the typed address.

#### Scenario: Another address asks for the credential
- **WHEN** the user changes the base URL of a credentialed Connector to another host
- **THEN** an empty credential field with that explanation replaces the masked placeholder, and Save is disabled
- **WHEN** the user enters the credential and saves
- **THEN** the credential and the new base URL are sent together to `PUT /api/connectors/:id/credential`

#### Scenario: The Connector was meanwhile moved to the typed address
- **WHEN** the save answers a conflict because the Connector now has the address typed in the form
- **THEN** the credential field stays with what was typed, and the next Save sends that credential for that address

#### Scenario: A Connector with no stated auth kind asks too
- **WHEN** the config has no `authType` and the user changes the host
- **THEN** the form asks for the credential in the same way

#### Scenario: A rename sends only the name
- **WHEN** the user changes only the name
- **THEN** the update carries the name and no base URL

#### Scenario: A pending Connector cannot move
- **WHEN** the user changes the host of a pending Connector
- **THEN** the form says that it cannot move to another address and Save is disabled

#### Scenario: A move only the server recognises
- **WHEN** the form did not ask and the server refuses the new base URL as a move
- **THEN** the message is shown and "Replace credential" sends the credential together with the typed base URL

#### Scenario: The same address does not ask
- **WHEN** the user changes only the path, or types the stored address again
- **THEN** the masked placeholder is shown and nothing typed as a credential is kept

#### Scenario: A failed save keeps the form
- **WHEN** the server refuses the save
- **THEN** the form stays open, shows the message and keeps what was typed
