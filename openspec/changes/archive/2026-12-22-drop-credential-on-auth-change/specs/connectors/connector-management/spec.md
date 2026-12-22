## ADDED Requirements

### Requirement: Changing the auth kind retires a secret the new kind does not use
When an update sends a config whose `authType` names, explicitly, a kind that uses no stored secret (`authType` exactly
`none` or `oauth2`), the system SHALL, whatever the stored `authType` (create accepts a non-empty credential under a missing,
`none` or unknown kind), delete the previously bound credential when it holds a non-empty secret and bind the
Connector to an empty credential, so the Connector stays usable (not pending) and the old secret can no longer be
resolved or decrypted by any path. This SHALL happen in the same transaction as the config update: if any part of the
update fails, the Connector SHALL keep its previous config and its original, still-resolvable credential, and no new
credential SHALL remain stored. A Connector already bound to an empty credential, a pending Connector (no credential), an
update that sends no config, and an update that changes the kind between kinds that both use the stored secret SHALL leave
the bound credential unchanged (no new credential row is minted).

#### Scenario: A bearer connector changed to oauth2 loses its bearer secret
- **WHEN** an owner patches a `bearer` `rest_api` Connector to `authType: "oauth2"`, `oauthProvider: "google_sheets"`
  and the Sheets base URL, and the update reports success
- **THEN** the previously bound credential row no longer exists
- **AND** the Connector is bound to an empty credential and is not pending

#### Scenario: A credentialed connector changed to none loses its secret
- **WHEN** an owner patches a `bearer` or `api_key` Connector to `authType: "none"` and the update reports success
- **THEN** the previously bound credential row no longer exists
- **AND** the Connector is bound to an empty credential and is not pending

#### Scenario: A failed update keeps the old credential
- **WHEN** an update that would retire the credential fails after the old credential's delete has run in its
  transaction
- **THEN** the update reports failure
- **AND** the Connector keeps its previous config and its original credential, which still resolves to its original
  value
- **AND** no newly minted credential remains stored

#### Scenario: A missing or unknown new authType keeps the secret
- **WHEN** an owner patches a `bearer` or `api_key` Connector with a config that has no `authType` key, or an
  `authType` other than exactly `none` or `oauth2`
- **THEN** the Connector stays bound to the same credential row

#### Scenario: Switching between secret-using kinds keeps the secret
- **WHEN** an owner patches a `bearer` Connector to `api_key` (or the reverse), or patches a Connector without
  changing its `authType`
- **THEN** the Connector stays bound to the same credential row

#### Scenario: A secret held under a stored none, missing or unknown kind is retired too
- **WHEN** an owner patches a Connector, stored with `authType` `none`, no `authType` or an unknown one but bound to a
  non-empty credential, to `authType: "none"` or `"oauth2"`, and the update reports success
- **THEN** the previously bound credential row no longer exists
- **AND** the Connector is bound to an empty credential and is not pending

#### Scenario: An empty credential is not replaced
- **WHEN** an owner patches an `oauth2` or `none` Connector bound to an empty credential with a config naming `none` or `oauth2`
- **THEN** the Connector stays bound to the same credential row
