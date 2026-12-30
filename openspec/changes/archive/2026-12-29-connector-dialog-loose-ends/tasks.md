## Standing Constraints

- [C1] No server check on credentials is changed or weakened; a moved Connector still asks for its credential again.
- [C2] Red first: commit each failing run (raw runner output as .txt) before its fix; guards are labelled as guards.
- [C3] One run per code version, through gate-run.sh; at most one full backend suite on the final code.

## 1. Backend

- [x] 1.1 Probe Pekko `Uri` for numeric hosts (leading zero, hex, short, single number); pin the result in `SecretDestinationSpec`
- [x] 1.2 `sessionRedirectIdentity(callback)`: log the right callback at all three call sites; correct the scaladoc (D3)

## 2. Frontend

- [x] 2.1 `connectorOrigin.ts`: one parser that keeps a numeric host as written (D4)
- [x] 2.2 `EditConnectorModal`: remember the origin the credential was asked for (D5)
- [x] 2.3 `EditConnectorModal`: pending Connector shows no mask and no button (D6)
- [x] 2.4 Move `RedirectAddressPending` to its own file; show the redirect address in the edit dialog (D1)
- [x] 2.5 Keep an unsaved name across Sign in: return record, landing, reopened dialog (D2)
- [x] 2.6 `RotateCredentialModal`: the shared form stack (D7)

## 3. Docs

- [x] 3.1 `CONTRIBUTING.md`: the seed row step (D8)

## 4. Tests

- [x] 4.1 Backend: log text per callback (Google Sheets, connector sign-in, Twitch), red first where the text was wrong
- [x] 4.2 Jest: `connectorOrigin` rows, and the Replace credential dialog naming a leading-zero host
- [x] 4.3 Jest: 409 then second Save stores the credential; the same after a list refresh; path edit; typing back clears
- [x] 4.4 Jest: pending bearer, client-credentials and sign-in Connectors offer no button and show no mask
- [x] 4.5 Jest: redirect address in the edit dialog: ready with Copy, pending Connector, not set up, failed read; not asked for other kinds
- [x] 4.6 Jest: unsaved name kept on success and failure landings, never sent before Save; nothing kept when unchanged; other user, expired
- [x] 4.7 Jest: the Replace credential form uses the shared stack class
- [x] 4.8 Mutations for 4.1 to 4.6 recorded in `mutations.md`; lint, type check, format, file length, openspec validate
