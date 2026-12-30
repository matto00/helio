- `frontend/src/features/connectors/connectorOrigin.ts` — one parser; a numeric host is named as written (D4)
- `frontend/src/features/connectors/hooks/useAskedCredential.ts` — new; remembers the origins a credential was asked for, holds nothing while the field is hidden (D5, N1)
- `frontend/src/features/connectors/ui/EditConnectorCredential.tsx` — new; the credential row moved out of the edit form, with the pending state and the N3 hint (D5, D6)
- `frontend/src/features/connectors/ui/EditConnectorModal.tsx` — uses the two above, shows the redirect address, takes `initialName` (D1, D2)
- `frontend/src/features/connectors/ui/RedirectAddressPending.tsx` — new; moved unchanged from `ConnectorCredentialField.tsx` (D1)
- `frontend/src/features/connectors/ui/ConnectorCredentialField.tsx` — imports the moved component
- `frontend/src/features/connectors/signInReturnState.ts` — new; the kept-name record through `returnRecordFor` (D2)
- `frontend/src/features/connectors/ui/ConnectorSignInSection.tsx` — writes the record as the browser leaves (D2)
- `frontend/src/features/connectors/hooks/useSignInReturn.ts` — reads the record on a `?signIn=` landing (D2)
- `frontend/src/features/connectors/ui/ConnectorsPage.tsx` — reopens the edit form once the list holds the Connector (D2)
- `frontend/src/store/store.ts` — imports the record module so sign-out clears it (D2)
- `frontend/src/features/connectors/ui/RotateCredentialModal.tsx` — the shared form stack (D7)
- `backend/src/main/scala/com/helio/api/http/AuthDirectives.scala` — `sessionRedirectIdentity(callback)`, scaladoc (D3)
- `backend/src/main/scala/com/helio/api/routes/{googlesheets/GoogleSheetsOAuthRoutes,sources/ConnectorSignInRoutes,twitch/TwitchOAuthRoutes}.scala` — pass the callback name
- `CONTRIBUTING.md` — fifth step for a new table: the self-test seed row (D8)
- Tests: `connectorOrigin.test.ts`, `ConnectorsPage.signInName.test.tsx`, `EditConnectorModal.{movedCredential,redirectAddress}.test.tsx` (new); `signedInAuth.testSupport.ts`; a signed-in `auth` slice added to the older ConnectorsPage and sign-in specs, which the page now reads
- Backend tests: log text per callback, numeric-host guard rows; `CorsExposeApiBase` and `TwitchFixture` gain a `broken-session` cookie

## After evaluation 1

- "Not set up" is said once: `EditConnectorModal` passes `notSetUp` to `ConnectorSignInSection`, which shows the grant as unavailable (no Sign in; Disconnect stays), and renders the form's own sentence only for a pending Connector. A case per sign-in state and one for a click made before the address answered, in `EditConnectorModal.redirectAddress.test.tsx`.
- `design.md` D1 and D5 say what the code does; `CONTRIBUTING.md` step 5 keeps the code span on one line.

The second red commit (`44718b6c5`) was also made with `git commit -n`, after the hook refused it with exactly the three new cases failing (14395 passed). Raw output of the focused run: `red-run/jest-not-set-up.txt`.

## Skipped hooks

The red commit (`47107a1a9`) was made with `git commit -n`: its tests fail on purpose, and the hook had already refused it for formatting (fixed before committing). `red-run/jest.txt` is the raw jest output. `red-run/sbt.txt` holds only the `[info]`/`[error]` lines of the sbt run, written by redirect; the full log was 8.5 MB.

The `sbt.txt` guard rows (numeric hosts, the Google Sheets log line) pass before the fix; the Twitch and connector sign-in log lines fail.

## Probe: numeric hosts

`SecretDestinationSpec` "a numeric host" passed against unchanged production code: Pekko keeps `010.0.0.1`, `0x7F.0.0.1` (lower-cased), `2130706433` and `127.1` as written.

## Difference from D5

The form remembers every origin it asked for, not only the last, and uses that memory only while the stored address is on the typed origin. With only the last one, editing the host after a move (one character deleted, then typed again) overwrote it, and Save then said "updated" without the credential.

## Files named above in short form, by full path

- `backend/src/main/scala/com/helio/api/routes/googlesheets/GoogleSheetsOAuthRoutes.scala`
- `backend/src/main/scala/com/helio/api/routes/sources/ConnectorSignInRoutes.scala`
- `backend/src/main/scala/com/helio/api/routes/twitch/TwitchOAuthRoutes.scala`
- `backend/src/test/scala/com/helio/api/ConnectorSignInReadSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleSheetsOAuthIdentitySpec.scala`
- `backend/src/test/scala/com/helio/api/routes/twitch/TwitchConnectSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SecretDestinationSpec.scala`
- `backend/src/test/scala/com/helio/testsupport/CorsExposeApiBase.scala`
- `backend/src/test/scala/com/helio/testsupport/twitch/TwitchFixture.scala`
- `frontend/src/features/connectors/connectorOrigin.test.ts`
- `frontend/src/features/connectors/ui/AuthorizationCodeConnector.test.tsx`
- `frontend/src/features/connectors/ui/ConnectorsPage.folders.test.tsx`
- `frontend/src/features/connectors/ui/ConnectorsPage.signIn.test.tsx`
- `frontend/src/features/connectors/ui/ConnectorsPage.signInName.test.tsx`
- `frontend/src/features/connectors/ui/ConnectorsPage.signInReturn.test.tsx`
- `frontend/src/features/connectors/ui/ConnectorsPage.test.tsx`
- `frontend/src/features/connectors/ui/ConnectorsPage.testConnection.test.tsx`
- `frontend/src/features/connectors/ui/EditConnectorModal.movedCredential.test.tsx`
- `frontend/src/features/connectors/ui/EditConnectorModal.redirectAddress.test.tsx`
- `frontend/src/features/connectors/ui/signedInAuth.testSupport.ts`
