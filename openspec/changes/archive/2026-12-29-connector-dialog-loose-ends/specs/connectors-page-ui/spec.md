## MODIFIED Requirements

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
