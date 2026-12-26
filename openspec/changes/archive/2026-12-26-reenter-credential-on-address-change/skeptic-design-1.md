## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at `ca0b532479c1ac0ace6ec66d132fec6335edfc0f`; the change directory is uncommitted at that commit.

The approach is sound and the right size: refuse on `PATCH`, move on `PUT .../credential`, decide on the locked row. The requests
below are small artifact corrections, not a new design.

### What I verified (with evidence)
- **Earlier reports**: `prior-reports.sh ... skeptic-design` printed `READY count=0`.
- **Today's behaviour**: `ConnectorEntityService.updateChecked` calls `ConnectorRepository.update`, which writes name, base URL and config from an
  unlocked read and leaves `credential_id` alone. Confirmed by reading.
- **Writers of a Connector's base URL or credential**: `create`, `createPending`, `update`, `updateRetiringCredential`, `rotateCredential`,
  `repointPendingCredential` (all in `ConnectorRepository`/`ConnectorCredentialRetirement`). The source paths only create. No other table
  mapping or service writes them. The design covers every one that can change an existing row.
- **Readers**: `RestConnectorResolver` takes the base URL and the credential id from one row, and a missing credential row is an error.
  So a read during a move uses the old pair or fails; D4's claim holds, provided request 3 is applied.
- **Completion race**: `repointPendingCredential` filters on `credential_id IS NULL`, so it serialises with a locked `PATCH`. Either
  order gives a correct answer under D2.
- **Personal access token decision (D5)**: `AuthDirectives` sets `tokenId` for every token caller and clears it for a session, and the
  same check guards token and MFA management. The hosted MCP server works through a token. The decision is reasonable, and it says who is affected.
- **D7, row by row**

  | Row | Finding |
  | --- | --- |
  | SQL host, port, user, password | `SourceConfigEditService.CreateOnly`: correct. `tlsMode` is missing, see request 6 |
  | S3, GCS, BigQuery | Refused in `patch`: correct |
  | REST source to another Connector or URL | `connectorId`, `url` in `CreateOnly`: correct |
  | Endpoint naming another host | `joinUrl` and its authority spec: correct |
  | Redirects | `RestRequestIssuer` accepts 200 to 299 only; `GuardedObjectFetch` the same: correct |
  | Next-page links | `RestPagedFetch.sameOrigin`, also on the page-one probe: correct |
  | Default headers | Returned by `GET`, credential header names refused: the reason holds |
  | Pending Connector | See request 2 |
  | Patch sets, proposals | No Connector edit found in `services/patchsets`: correct |
  | Import, duplicate; migration | No writer found: correct |
  | Google Sheets | `GoogleSheetsRequestGuard` compares the base URL on each read: correct |

- **HEL-595**: `SecretDestination` is as D1 says, and `RotateConnectorCredentialRequest` starts with `credential, baseUrl` there too, so
  the shapes agree.
- `openspec validate reenter-credential-on-address-change --strict`: valid. It does not detect request 1.

### Stated selection criterion
"Clearing would leave sources failing later with no visible cause." (D2, refuse over clear); "This change takes the same shape for every
Connector, so the two merge easily." (Context, the shape of the `PUT`).

### Verdict: REFUTE

### Change Requests
1. **The spec delta leaves the main spec contradicting itself.** `specs/connectors/connector-management/spec.md` only adds requirements,
   but two live ones in `openspec/specs/connectors/connector-management/spec.md` say the opposite:
   - "Connector CRUD lifecycle", scenario "Update non-secret fields": "submits a name or base host/URL change THEN the system updates those
     fields and leaves the stored credential untouched".
   - "Changing the auth kind retires a secret the new kind does not use": "an update that sends no config ... SHALL leave the bound
     credential unchanged". D2 retires a leftover secret on a move that sends no config.

   Add both as `MODIFIED` requirements (whole text, narrowed to the new rule).

2. **Precedence is undefined where the rules overlap.** Give one order in D2/D5 and make the spec requirements agree:
   - *Pending and resulting config `none`*: D2's `none` bullet and requirement 1 say the move "SHALL be accepted"; the pending bullet and
     the last requirement say it is refused. The pending rule must win: the completion link could otherwise still bind a credential
     after the move.
   - *Token, resulting config `none`, non-empty credential bound, another origin*: requirement 1 says accepted, requirement 3 says `403`,
     and D5 lists "a change to `none`" as not affected. Pick one.
   - `proposal.md` says a pending Connector keeps its origin "while its completion link is live"; D2 and the spec say while pending.
     Use the latter.

3. **D3: the check of the locked row must also cover a `PUT` without `baseUrl`.** "Without `baseUrl` the operation is as today" can be read
   as skipping it. Then a credential-only `PUT` that overlaps a move binds a credential entered for the old address to the new one, which
   the added requirement "The address and its credential change together" forbids. State that the locked base URL is compared with the one
   the request read in both cases (`409` otherwise), and add that case to task 2.5.

4. **D6: use the form's existing `canRotate`, not the list `bearer`, `api_key`.** Create accepts a credential under a missing or unknown
   `authType`, as D2 itself says. For those the form shows the placeholder today (`authType` neither `none` nor `oauth2`), D2 refuses the
   move, and D6 never offers the field, so the owner only gets a message naming an API route. Correct D6 and add a frontend test for a
   Connector with no `authType`.

5. **D6: send only what changed.** `EditConnectorModal` always sends `name` and `baseUrl`, and "Without a move, Save works as today" keeps
   that. A form opened before another session moved the Connector then turns a rename into a move back: silently for a no-auth Connector or
   a path change, and as a refusal about the credential for the others. This defeats "a rename cannot restore an older address"
   (`proposal.md`, D4). Send `baseUrl` (and `name`) only when it differs from the value the form opened with, and test it.

6. **D7: add the SQL source's `tlsMode`.** It is in `SqlEditable`, so it can be changed while the password is kept, and the design counts a
   scheme change as a move. The row says "No change" for the SQL source without mentioning it. Either treat it, or record why nothing is
   needed (same host and port, an explicit documented choice, its own consent rule for the assistant). The ticket asks for the reason.

### Non-blocking notes
- `SecretDestination.origin` is private and returns a tuple, but D2's message prints the stored origin. Say where the printable form comes
  from, and what the message says when the stored address does not parse.
- `ConnectorsPage` keeps the edited Connector as a snapshot, so "a second Save repeats only what is needed" needs the form to read the
  stored row from the store after the first request. HEL-595 already does that in the same component; use the same lines.
- The browser and the server parse addresses differently in a few cases (international host names, for example). If the server refuses a
  move the form did not recognise, showing the credential field would avoid a dead end.
- HEL-595 has a branch that refuses `baseUrl` on `PUT` for every other auth type, and its own `sameOrigin` in `clientCredentials.ts`.
  Whoever merges second removes both; worth a line under Risks.
