# connectors/connector-management Specification

## Purpose
A Connector is a saved, reusable, owner-scoped credentialed host (base URL/host + auth
material) that many data sources can later reference, instead of each source re-entering its
own copy of a credential.

## Requirements

### Requirement: Connector CRUD lifecycle
The system SHALL allow an authenticated owner to create, read, list, update (non-secret
fields only), rotate the credential, and delete a Connector. A Connector created through the direct
authenticated create path SHALL still require a credential unless its auth type is `none`; that path SHALL
NOT be relaxed to express pendingness. A Connector MAY additionally be created in a *pending*,
credential-less state through the agent-initiated handoff path, and SHALL become usable only once a
credential is bound through the completion path.

#### Scenario: Create a Connector
- **WHEN** an authenticated user submits a name, kind (`rest_api` first), base host/URL, and
  credential value
- **THEN** the system persists a Connector owned by that user and returns its metadata,
  never the raw credential value

#### Scenario: Read and list return metadata only
- **WHEN** an authenticated user reads a single Connector or lists their Connectors
- **THEN** the response includes id, name, kind, base host/URL, timestamps, and a dependent
  count, and never includes the raw or ciphertext credential value

#### Scenario: Dependent count reflects referencing sources
- **WHEN** an authenticated user reads or lists a Connector that N `rest_api` data sources
  currently reference
- **THEN** the response's dependent count for that Connector equals N, updating as dependent
  sources are added or removed

#### Scenario: Update non-secret fields
- **WHEN** an authenticated owner submits a name change, or a base URL change that keeps the origin
- **THEN** the system updates those fields and leaves the stored credential untouched

#### Scenario: Update rejects a credential field
- **WHEN** an update request includes a credential/secret value
- **THEN** the system rejects the request rather than silently accepting or ignoring it

#### Scenario: Rotate a Connector's credential
- **WHEN** an authenticated owner submits a new credential value for their Connector via the
  dedicated rotation operation, naming the address it is for
- **THEN** the system encrypts and persists the new value, the Connector's dependents continue
  resolving auth via the same Connector id with the new value, and the response never echoes
  the new or old credential value

#### Scenario: Rotation fails closed when the master key is unconfigured
- **WHEN** a rotation request is submitted while no encryption master key is configured
- **THEN** the system rejects the request and leaves the existing credential untouched — no
  partial or plaintext write occurs

#### Scenario: Delete a Connector with no dependents
- **WHEN** an authenticated owner deletes a Connector that no data source references
- **THEN** the system deletes the Connector and its associated credential

#### Scenario: The direct create path still requires a credential
- **WHEN** an authenticated owner posts a Connector with an auth type other than `none` and no credential
- **THEN** the request is refused
- **AND** no Connector row is created

#### Scenario: A pending Connector is listed with its status
- **WHEN** an owner lists Connectors and one of them is pending
- **THEN** that entry is identified as pending
- **AND** the entry carries no credential value

#### Scenario: Credential rotation refuses a pending Connector
- **WHEN** the credential-rotation operation is invoked on a Connector that is pending
- **THEN** the request is refused with a 400-class error directing the caller to the completion path
- **AND** no credential is bound, so no outstanding completion token is left live against a usable Connector

#### Scenario: A pending Connector can be deleted by its owner
- **WHEN** an owner deletes a pending Connector
- **THEN** the Connector row is removed and its outstanding completion tokens are removed with it
- **AND** no credential binding is attempted

#### Scenario: Completion transitions a pending Connector to usable
- **WHEN** a credential is bound to a pending Connector through the completion path
- **THEN** subsequent reads no longer report it as pending
- **AND** it becomes acceptable to the source-creation and fetch paths

### Requirement: Ownership and access control mirror data sources
The system SHALL scope every Connector to a single owner using the same ownership/RLS model
already used for `data_sources`, granting no implicit cross-user access.

#### Scenario: A user cannot read another user's Connector
- **WHEN** an authenticated user requests a Connector id owned by a different user
- **THEN** the system returns not-found, not the other user's data

#### Scenario: A user cannot list another user's Connectors
- **WHEN** an authenticated user lists Connectors
- **THEN** the response contains only Connectors that user owns

#### Scenario: A user cannot rotate another user's Connector credential
- **WHEN** an authenticated user submits a rotation request for a Connector id owned by a
  different user
- **THEN** the system returns not-found and performs no write

### Requirement: Deleting a Connector with dependent sources is blocked
The system SHALL refuse to delete a Connector that is still referenced by a dependent
resource, rather than silently orphaning or cascading the reference. A `rest_api` data source
whose config references the Connector's id counts as a dependent. A source delete MAY itself remove an unadopted
auto-created Connector once its last dependent is gone (see "Deleting a source removes its unadopted auto-created
Connector"); every other Connector outlives its sources until the owner deletes it.

#### Scenario: Delete blocked while dependents exist
- **WHEN** an authenticated owner attempts to delete a Connector that a `rest_api` data source
  still references
- **THEN** the system rejects the deletion with a clear, actionable error (409) rather than
  deleting the Connector or silently leaving a dangling reference, and performs no deletion

#### Scenario: Delete succeeds once the last dependent is removed
- **WHEN** an authenticated owner deletes the last `rest_api` data source referencing a
  user-created Connector, then attempts to delete that Connector
- **THEN** the deletion succeeds

### Requirement: A Connector base URL is validated against the egress policy
Creating or updating a Connector SHALL validate its `baseUrl` against the shared egress policy
(`outbound-egress-guard`) in addition to the existing non-empty check, and SHALL refuse the request with a 400-class
error when the base URL's scheme is not permitted or its host resolves to a disallowed address. A disallowed base URL
SHALL NOT be persisted.

This create-time check SHALL NOT be the only guard: because a hostname's resolution can change after the row is
stored, the fetch-time guard remains authoritative, and a stored Connector that later resolves to a disallowed address
SHALL still be refused at fetch time.

#### Scenario: Each blocked address class is refused at create
- **WHEN** a Connector is created with a `baseUrl` whose host resolves to a loopback address
- **THEN** the response is a 400-class error naming the disallowed address, and no Connector row is created
- **AND** the same holds independently for a link-local address and for an RFC1918 private address

#### Scenario: The metadata endpoint cannot be stored
- **WHEN** a Connector is created with `baseUrl` of `http://169.254.169.254/`
- **THEN** the request is refused and nothing is persisted

#### Scenario: An update cannot introduce a disallowed base URL
- **WHEN** an existing Connector is updated with a `baseUrl` resolving to a private address
- **THEN** the update is refused and the stored row is unchanged

#### Scenario: A legitimate external base URL is still accepted
- **WHEN** a Connector is created with a public HTTPS `baseUrl`
- **THEN** it is created exactly as before this change

#### Scenario: A previously stored disallowed base URL is refused at fetch time
- **WHEN** a Connector row exists whose base URL resolves to a disallowed address
- **THEN** a fetch using it is refused, independently of whether it passed validation when it was stored

### Requirement: Credential rotation retires the old credential atomically
When credential rotation reports success, the Connector SHALL be bound to the new credential AND the previously bound
credential SHALL already be removed, so that it can no longer be resolved or decrypted by any path. Rotation SHALL be
all-or-nothing: if any part of it fails (persisting the new credential, rebinding the Connector, or removing the old
credential), the system SHALL report failure and leave the Connector bound to its original, still-resolvable
credential, with no new credential left behind.

#### Scenario: The old credential is unresolvable as soon as rotation succeeds
- **WHEN** an owner rotates their Connector's credential and the rotation reports success
- **THEN** an immediate lookup or decrypt of the previously bound credential returns nothing
- **AND** the Connector resolves the new credential value

#### Scenario: A failure removing the old credential fails the whole rotation
- **WHEN** removing the previously bound credential fails during rotation
- **THEN** the rotation reports failure
- **AND** the Connector is still bound to its original credential, which still resolves to its original value
- **AND** no newly minted credential remains stored

### Requirement: Deleting a source removes its unadopted auto-created Connector
When an owner deletes a `rest_api` data source, the system SHALL also delete the Connector that source referenced,
together with that Connector's credential row, if and only if all of these hold once the source is gone:
- the Connector is auto-created: its server-owned `implicit` flag is `true`;
- the Connector is unadopted: its name still starts with `Auto: `;
- no other data source references the Connector.

Renaming the source SHALL NOT prevent the cleanup. Only a Connector owned by the deleting user SHALL ever be deleted.
The source delete's response SHALL be unchanged. A failure to delete the Connector SHALL be logged using identifiers
only, and SHALL NOT fail, roll back or alter the source delete. No credential value SHALL be logged.

#### Scenario: Deleting a bare-url REST source removes its Auto Connector and credential
- **WHEN** an owner deletes a `rest_api` source created from a bare `url`, and no other source references its
  `Auto: <name>` Connector
- **THEN** the delete returns success, and that Connector and its credential row no longer exist

#### Scenario: Auto Connector reused by another source is kept until its last source is deleted
- **WHEN** a second source references the same auto-created Connector and the first source is deleted
- **THEN** the Connector and its credential still exist
- **WHEN** the second source is then deleted
- **THEN** the Connector and its credential row no longer exist

#### Scenario: A renamed Auto Connector is treated as adopted and kept
- **WHEN** the owner renamed the auto-created Connector so its name no longer starts with `Auto: `, and then deletes
  its only source
- **THEN** the Connector and its credential still exist

#### Scenario: Renaming the source does not block cleanup
- **WHEN** the owner renamed a bare-url REST source and then deletes it
- **THEN** its still-`Auto: `-named auto-created Connector and credential row no longer exist

#### Scenario: A user-created Connector is never removed by a source delete
- **WHEN** an owner deletes the only `rest_api` source referencing a Connector they created themselves, even one they
  named starting with `Auto: `
- **THEN** the Connector and its credential still exist

#### Scenario: Connector cleanup failure does not fail the source delete
- **WHEN** the Connector delete fails after the source was deleted
- **THEN** the source delete still returns success, and the failure is logged without any credential value

### Requirement: Deleting a Connector removes its credential atomically
Deleting a Connector SHALL remove the Connector row and its credential row in a single transaction: either both are removed or neither is. Only a Connector owned by the deleting user SHALL be deleted, enforced by the delete itself as well as by the owner-scoped lookup before it.

#### Scenario: A failure removing the credential leaves the Connector intact
- **WHEN** deleting a Connector's credential row fails during a Connector delete
- **THEN** the delete reports failure
- **AND** the Connector row and its credential row both still exist, and the credential still resolves

#### Scenario: Another user's Connector is never deleted
- **WHEN** a user requests deletion of a Connector owned by a different user
- **THEN** that Connector and its credential row still exist

### Requirement: Changing the auth kind retires a secret the new kind does not use
When an update sends a config whose `authType` names, explicitly, a kind that uses no stored secret (`authType` exactly
`none` or `oauth2`), the system SHALL, whatever the stored `authType` (create accepts a non-empty credential under a missing,
`none` or unknown kind), delete the previously bound credential when it holds a non-empty secret and bind the
Connector to an empty credential, so the Connector stays usable (not pending) and the old secret can no longer be
resolved or decrypted by any path. This SHALL happen in the same transaction as the config update: if any part of the
update fails, the Connector SHALL keep its previous config and its original, still-resolvable credential, and no new
credential SHALL remain stored. A Connector already bound to an empty credential, a pending Connector (no credential), an
update that sends no config and keeps the base URL's origin, and an update that changes the kind between kinds that both use the stored secret SHALL leave
the bound credential unchanged (no new credential row is minted). An update that moves the Connector to another origin follows
"A stored credential stays with the address it was entered for".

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

### Requirement: A stored credential stays with the address it was entered for
The origin of a base URL is its scheme, its host ignoring case, and its effective port. The system SHALL refuse an update that
moves a Connector to another origin while a non-empty credential is bound to it, with a 400-class error that says how to enter
the credential again, and SHALL write nothing, except as this requirement states for `none` and `oauth2`. An update that keeps
the origin, or that sends the stored base URL unchanged, is not a move and SHALL keep the credential, unless it changes the auth
kind as "Changing the auth kind retires a secret the new kind does not use" describes. When the Connector is not pending and the
config after the update names an auth kind that uses no stored secret (`none`, `oauth2`), the move SHALL be accepted, whoever
asks, and a leftover non-empty credential SHALL be removed in the same transaction. The decision SHALL be made on the locked row,
and an update SHALL write only the fields it names.

#### Scenario: Another host, port or scheme is refused
- **WHEN** an owner updates only the base URL of a credentialed Connector to another host, another port, or from `https` to `http`
- **THEN** the response is a 400-class error that says to enter the credential again
- **AND** the stored base URL and credential are unchanged, and a source read still goes to the stored address

#### Scenario: A path change keeps the credential
- **WHEN** an owner updates the base URL to another path on the same origin, in any letter case of the host or with the default port written out
- **THEN** the update succeeds and the same credential stays bound

#### Scenario: A no-auth Connector moves freely
- **WHEN** an owner updates the base URL of a Connector with `authType` `none` to another origin
- **THEN** the update succeeds and no stored secret remains bound

#### Scenario: A move that also changes the kind to none
- **WHEN** one update sets `authType` `none` and a base URL on another origin on a credentialed Connector, in a session or with a personal access token
- **THEN** the update succeeds, the old credential no longer resolves and the new address never receives it

#### Scenario: A rename does not restore an older address
- **WHEN** a rename and a move of the same Connector run at the same moment
- **THEN** afterwards the Connector has the new name, the new address and the credential entered for that address

### Requirement: The address and its credential change together
Credential rotation SHALL accept an optional base URL, validated as on update. The new base URL and the new credential SHALL be
written, and the old credential removed, in one transaction, so that no read pairs a credential with an address it was not
entered for. A rotation request SHALL say which address the credential is for: the expected base URL (the stored address the
caller saw), a base URL to move to, or both. A request with neither SHALL be refused with a 400-class error and write nothing,
for a session and for a personal access token; an absent, `oauth2` or pending Connector keeps its own answer. With or without a
base URL in the request, when the Connector's stored base URL is not the expected one, or, when none is given, is no longer the
one the request was checked against, the system SHALL write nothing and answer with a conflict. A personal access token that
would move the Connector SHALL get its `403` even when the expected base URL differs. A credential SHALL only be bound when the
request names the address it is for, or when the address cannot have changed (create, and a pending Connector).

#### Scenario: The caller saw another address
- **WHEN** a rotation names an expected base URL that is not the stored one, with or without a new base URL
- **THEN** the response is a conflict and the address and the credential are unchanged

#### Scenario: A request that names no expected address
- **WHEN** a session or a personal access token rotates the credential with neither an expected base URL nor a base URL
- **THEN** the response is a 400-class error that says to name the address, and the address and the credential are unchanged

#### Scenario: The address changed since the caller last read it
- **WHEN** other edits have retired the credential and moved the Connector since the caller read it, and the caller rotates the
  credential with the address it saw, or with none
- **THEN** nothing is written

#### Scenario: Move with the credential
- **WHEN** an owner rotates the credential and gives a base URL on another origin
- **THEN** the Connector has the new address and the new credential, and the old credential no longer resolves
- **AND** the new address only ever receives the new credential

#### Scenario: A refused address changes nothing
- **WHEN** the base URL is empty or not permitted by the egress policy
- **THEN** the response is a 400-class error and the address and the credential are unchanged

#### Scenario: A credential-only rotation that overlaps a move
- **WHEN** a rotation without a base URL was checked against an address the Connector has since left
- **THEN** the response is a conflict and the credential given is not bound to the new address

#### Scenario: A failure keeps both
- **WHEN** any part of the write fails
- **THEN** the Connector keeps its old address and its old, still-resolvable credential

### Requirement: Moving a credentialed Connector takes a signed-in session
The system SHALL refuse, with `403`, a request made with a personal access token that would move a Connector with a non-empty
bound credential to another origin, by update or by rotation, except an update after which the config names an auth kind that uses
no stored secret. Every other Connector operation a token can use SHALL be unchanged.

#### Scenario: A token cannot move it
- **WHEN** a request with a personal access token, that does not change the kind to `none` or `oauth2`, moves a credentialed Connector to another origin, with or without a new credential
- **THEN** the response is `403` and nothing is written

#### Scenario: Other edits by token still work
- **WHEN** a request with a personal access token changes the name, the path on the same origin, or only the credential (naming
  the stored address)
- **THEN** it succeeds

### Requirement: A pending Connector keeps its address
The system SHALL refuse, with a 400-class error, an update that moves a pending Connector to another origin, whatever auth kind
the update names and whoever asks. This comes before the other rules about a move.

#### Scenario: The completion link keeps its address
- **WHEN** an owner moves a pending Connector to another origin, with or without a change of `authType` to `none`
- **THEN** the update is refused, and the completion link still completes the Connector at its stored address

### Requirement: Client-credentials Connectors guard their update and rotation
For a Connector whose auth type is `oauth2_client_credentials` or `oauth2_authorization_code`, the update operation SHALL refuse a change to its sign-in settings or to the origin of its base URL, and the credential rotation operation SHALL additionally accept new sign-in
settings (`clientCredentials` or `authorizationCode`, the one of its own type), applied atomically with the new secret. It MUST name the token URL the secret is for, by new sign-in settings or by the expected token URL, as it names the base URL. For every other auth type the rotation operation MUST refuse
those fields with `400`. See `rest-oauth2-client-credentials` and `rest-oauth2-authorization-code`.

#### Scenario: Rotation of another auth type refuses the extra fields
- **WHEN** an owner sends sign-in settings or an expected token URL to the rotation operation of a `bearer` Connector
- **THEN** the answer is `400` and nothing changes

#### Scenario: Settings of the other sign-in type
- **WHEN** an owner sends `clientCredentials` for an `oauth2_authorization_code` Connector, or `authorizationCode` for an `oauth2_client_credentials` one
- **THEN** the answer is `400` and nothing changes

#### Scenario: Rotation with only a new secret
- **WHEN** an owner sends a new secret with the expected base URL and the expected token URL, both still the stored ones
- **THEN** the secret is replaced and the settings and base URL stay as they were

#### Scenario: The secret must name both addresses
- **WHEN** a rotation of such a Connector leaves out both ways to name the base URL, or both ways to name the token URL
- **THEN** the answer is `400` and nothing changes

#### Scenario: An address changed meanwhile
- **WHEN** the expected base URL or the expected token URL is no longer the stored one
- **THEN** the answer is `409` and nothing changes

#### Scenario: An access token cannot move either address
- **WHEN** a request made with a personal access token names a base URL, a token URL or an authorization URL on another origin than the stored one
- **THEN** the answer is `403` and nothing changes
