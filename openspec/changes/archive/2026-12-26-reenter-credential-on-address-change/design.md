## Context
A Connector row holds `base_url`, `config` and `credential_id`. `PATCH` writes name, base URL and config; `PUT .../credential` replaces the credential. `PATCH` reads the row without a lock and writes all three columns back, so an edit that names only `name` also writes the base URL it read earlier.

HEL-595 (not merged) adds `SecretDestination.sameOrigin` and an optional `baseUrl` on `PUT .../credential` for its own auth type. This change takes the same shape for every Connector, so the two merge easily.

## Goals / Non-Goals
**Goals:** a stored credential is only sent to the origin it was entered for; address and credential change together; existing Connectors keep working.
**Non-Goals:** migrations; new auth types.

## Decisions

### D1. Origin
`domain/connectors/SecretDestination.sameOrigin(stored, next)`, taken from HEL-595 unchanged: scheme, lower-case host and effective port. It uses the same `Uri` parser the requests use. An address it cannot parse is never the same origin. A base URL whose text is unchanged is not a move, whatever it is.
The object gains one more method, `describe(url)`, the printable `scheme://host[:port]` for messages. For an address that does not parse it returns `its current address`, never the stored text.

### D2. PATCH refuses, it does not clear
"Resulting config" is the config after the edit. The first rule that applies decides, for every caller:

| # | Case | Result |
| --- | --- | --- |
| 1 | The origin does not change | An ordinary edit. HEL-2228 is unchanged: a sent config naming `none` or `oauth2` retires a bound secret |
| 2 | The Connector is pending | `400`, whatever the resulting config and the caller |
| 3 | The resulting config names `none` or `oauth2` | Accepted, by a token too. A bound non-empty secret is retired in the same transaction, also when no config was sent |
| 4 | No non-empty credential is bound | Accepted |
| 5 | The caller uses a personal access token | `403` (D5) |
| 6 | Otherwise | `400` |

- Message of 6: `This connector's credential was entered for <stored origin>. To move it to another address, enter the credential again: PUT /api/connectors/:id/credential with credential and baseUrl`. Refused, because clearing would leave sources failing later with no visible cause. `PATCH` still accepts no credential field, as its spec says.
- Message of 2: `This connector is waiting for its credential, so it cannot move to another address: delete it and create another`. The completion link was made for the stored address, so this rule comes before 3.
- 3 is safe for every caller: the secret is gone before the new address is used. A no-auth Connector therefore still moves freely.
- 4 and 6 look at the bound credential (`holdsSecretAction`), not at `authType`: create accepts a credential under any auth type.

### D3. PUT credential with an address
`RotateConnectorCredentialRequest(credential, baseUrl: Option[String], expectedBaseUrl: Option[String])`. `baseUrl` is trimmed, must not be empty, and passes the same egress check as an update. The new credential, the base URL, the repoint and the delete of the old credential are one transaction on the locked row. Pending and `oauth2` Connectors are refused as today.
**The request says which address the credential is for.** It names `expectedBaseUrl` (the stored address the caller saw), `baseUrl` (the destination), or both. With neither it is `400`, `Say which address this credential is for: reload the page and try again, or send expectedBaseUrl with the connector's base URL`, and nothing is written.
With or without `baseUrl`, the locked row must still have the expected address; otherwise nothing is written and the answer is `409`, `This connector changed while you were editing it: reload and try again`. `expectedBaseUrl`, given, is what the locked row is compared with, as text; with `baseUrl` alone the row is compared with the address read at the start of the request.
**Order of the answers.** The request itself first (`400`: empty credential, an `oauth2` Connector, a request that names no address for a Connector that is not pending, a `baseUrl` that is empty or not permitted); an unknown Connector is `404` before these last three. Then, on the locked row: pending (`400`), a personal access token that would move the Connector (`403`, D5), a changed base URL (`409`). A token learns it may not move the Connector whether or not its view is current.
**Who is affected.** A web page opened before the release shows the refusal as it is, and one reload fixes it. A script that replaces a credential adds one field. helio-mcp has no tool for this route. The completion page (D8) needs nothing: the origin of a pending Connector is fixed, so an older page's submit can only go to the address the link was made for.

#### Edits in sequence
A Connector can be edited several times, in a session or with a token, between the moment its owner reads it and the owner's next action. The rule that holds through any sequence: **a credential is only bound when the request names the address it is for, or when the address cannot have changed** (create, and a pending Connector).

| Edits before the owner acts | What they can change | The owner replaces the credential | The owner moves it | The owner completes a pending Connector |
| --- | --- | --- | --- | --- |
| Remove the credential (a kind that uses none) | The stored secret is retired; the address may change with it | `expectedBaseUrl` or nothing is written | The request names the destination | Not reachable: the Connector is not pending |
| Change the sign-in kind | The kind; the bound credential is kept or empty | As above | As above | A pending Connector keeps its address |
| Move, and move back | The address, only with no stored secret (or by the owner's session, with the credential) | Compared with the address the owner saw: another is `409`, the same one is written | As above | A pending Connector cannot move |
| Delete, and create again | A new Connector with its own id and the address named at create | The old id is `404`; the new one is read before it is edited | The old id is `404` | The old link is refused: it goes with the deleted row |
| Replace the credential with a token | The credential, at the stored address | Compared with the address the owner saw | The request names the destination | Not reachable: the Connector is not pending |
| Complete a pending Connector with a token, then edit it | As for any Connector that has a credential | As above | As above | The link is used up and refused |
| Make another pending Connector | Nothing on this one; the new one has its own id and address | No effect | No effect | The page names the address of the Connector its link was made for |
| Change the name, the headers, the path or the key placement | Not the origin | A changed path is another address as text: `409` | As above | A pending Connector keeps its origin |

No edit returns a Connector to pending: `credential_id` is only ever set, never cleared. So the pending case needs no address from the request.

### D4. Decided on the locked row, only named fields written
`PATCH` locks the row (`FOR UPDATE`, owner-scoped), takes name, base URL and config from it where the request does not name them, applies D2 to it, then writes. The result is a small sealed refusal type that the service maps to a status. Validation of the merged config stays in the service, before the write.
A read takes base URL and credential id from one row, and the old credential row is gone after a `PUT`, so a read can never pair an old credential with a new address or the reverse.
`ConnectorRepository.scala` is near 400 lines: the write goes in its own file.

### D5. Personal access tokens
A token (`user.tokenId` set) cannot move a Connector with a stored credential: `403`, `Moving a connector that has a credential to another address needs a signed-in session, not an access token`, for `PATCH` (D2, rule 5) and for `PUT .../credential` with a `baseUrl` on another origin while a non-empty credential is bound. Tokens are for scripts and agents, which never handle a credential (the same line as HEL-1858 and HEL-1995).
Affected: only scripts that change the origin of a credentialed Connector. Not affected: name, path, header and config edits, an edit whose resulting config is `none`, credential-only rotation, no-auth Connectors, and helio-mcp, which has no tool that edits a Connector.

### D6. Edit form
**When it asks.** The typed base URL parses, is on another origin than the stored one, and the form's existing `canRotate` holds (`authType` is neither `none` nor `oauth2`; a missing or unknown one counts, as it does for the placeholder today). Then the masked placeholder and "Replace credential" give way to an empty password field, required, with the hint `This is another address, so enter the credential again. It will be sent to <new origin>.` Going back to the stored origin restores the placeholder and clears what was typed. Save is disabled while the field is empty.
**What Save sends.** Only what differs from the values the form opened with: `name`, `baseUrl` and the headers each on their own, so a form opened earlier cannot move a Connector back. For a move: first a `PATCH` with the changed name or headers, if any and without `baseUrl`, then one `PUT` with `credential`, `baseUrl` and `expectedBaseUrl`. Nothing changed means no request and the form closes as after a save.
**The address the person saw.** Every `PUT` from the form, the move and "Replace credential", sends `expectedBaseUrl`: the stored base URL the form is showing, which is the value it opened with (or saved itself). The store can change under the open dialog (another part of the app reads the list again), so the value is never taken from the store at submit. "Replace credential" names it: `It will be sent to <origin>.` After a `409` the form reads the list again: the stored address shown, and sent next, is the fresh one, and what was typed stays (a Base URL field the person did not edit shows the fresh address). When the address read differs from the one shown, the form's message replaces the server's "reload" text: `This connector's address changed to <address>. Check it, then try again.`
**After a failure** the form stays open with the message and what was typed. It reads the stored Connector from the store, as HEL-595's form does, so a second Save sends only what is still different.
**The server knows better.** The two parsers can disagree on rare addresses. If the server refuses a move the form did not recognise (a `400` or `409` on a `PATCH` that carried `baseUrl`, with `canRotate`), the message is shown and "Replace credential" sends the typed base URL with the credential, so there is no dead end.
**Pending.** The form shows `This connector is waiting for its credential, so it cannot move to another address. Delete it and create another.` and Save is disabled for such a move.
The comparison (`sameOrigin`, `originOf`, in `connectorOrigin.ts`) only decides what to show; the server decides what is accepted. DESIGN.md tokens and shared components; both themes; desktop and 390 px.

### D7. Neighbours
| Path | Result |
| --- | --- |
| SQL source: host, port, user, password | Not editable after create (`SourceConfigEditService.CreateOnly`). No change |
| SQL source: `tlsMode` | Editable with the password kept. No change here: host and port stay the ones the password was entered for, both modes still encrypt when the server offers it, the setting is an explicit documented choice, and the assistant may only turn verification off when the user asks (HEL-2011) |
| S3, GCS, BigQuery source config | Not editable: create a new source. No change |
| REST source pointing at another Connector or URL | `connectorId` and `url` are create-only. No change |
| REST source endpoint that names another host | `joinUrl` keeps the Connector's authority; pinned by `RestRequestComposerJoinUrlAuthoritySpec` |
| Redirects | Never followed; a 3xx is an error (`RestRequestIssuer`, `GuardedObjectFetch`) |
| Next-page links | A page on another origin is refused before the request (`RestPagedFetch`) |
| Default headers | Declared not secret, shown in the form and returned by `GET`; credential header names are refused. They follow the Connector. No change |
| Pending Connector and its completion link | Origin fixed while pending (D2), and the completion page names it (D8) |
| Patch sets, proposals | They create sources and Connectors, they never edit a Connector |
| Dashboard import, pipeline duplicate | They carry no Connector and no credential |
| Google Sheets sign-in | Base URL pinned to one address, on save and on each read |
| Source migration to Connectors | Address and credential come from the same source |

Every row is confirmed with a citation or a test during execution, and the results go in the change's `neighbours.md`.

### D8. The completion page names the address
The person who completes a pending Connector should see where the credential goes. `POST /api/connectors/completion/lookup` returns one more optional field, `destination`: the origin of the stored base URL (scheme, host, port; no user info, path or query), from one method of `SecretDestination` that returns an `Option[String]` and that `describe` uses too. It is absent when the stored address does not parse. The page shows it above the field: `Helio will send this credential to <destination>.`; without the field that line is absent.
D2 keeps the origin of a pending Connector fixed, so what the page shows is still true at the submit. The lookup answers only the holder of a valid completion token, as today, and every refusal stays the same single answer. The existing rule that a pending Connector discloses no credential and nothing a person is supplying still holds: the address is part of the Connector's own identity, and the person asked for the credential needs to know where it goes. A long host wraps at 390 px, and the line is tied to the input with `aria-describedby`.
HEL-595 returns the token URL and client id for its type, where the secret goes to the token URL. Whoever merges second makes `destination` the token URL's origin for that type, and keeps one sentence, so the page names one address once.

## Risks / Trade-offs
- A script using a token to move a Connector gets a `403`. → Named in the PR and the API reference.
- Two requests when the name and the address change together. → The name is saved first; a failed second request loses nothing and is shown.
- HEL-595 edits the same files. → Same names, field order and signatures; its own branch in `updateChecked` runs first. Whoever merges second drops its refusal of `baseUrl` on `PUT` for other auth types and its own `sameOrigin` in `clientCredentials.ts`.

## Migration Plan
None. No stored data changes. Rollback is a revert.

## Open Questions
None.
