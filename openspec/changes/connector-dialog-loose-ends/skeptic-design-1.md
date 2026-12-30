## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at bb2a5dafcfc738aab9ccf78e1e2f2752346d17bf; the change folder is untracked. `prior-reports.sh` answered `READY count=0`.
Checked by reading code and running small probes. No test suite was run and no dialog was opened at this gate.

### What I verified (with evidence)

- **All eight points exist in the code.**
  - Return address: `EditConnectorModal.tsx` renders `AuthorizationCodeInputs` without any redirect address.
  - Unsaved name: `ConnectorSignInSection.tsx` calls `grant.connect()` with no `beforeRedirect`.
  - Log text: `AuthDirectives.scala` has "Google Sheets callback" fixed in the shared `sessionRedirectIdentity`. It has three callers (Sheets, Twitch, connector sign-in), so the Twitch claim is right too.
  - Seed row: the "Adding a new ACL'd table" list in `CONTRIBUTING.md` has four steps and no seed row.
  - Numeric host: `new URL("https://010.0.0.1/").origin` is `https://8.0.0.1` (Node probe). Hex, short and single-number forms are rewritten as well.
  - Dropped credential: after a 409, `readAgain` puts the typed address in the store and in `baseline`. `urlChanged` and `asksCredential` become false, `patch({})` returns the connector and the form says "updated".
  - Pending: the credential row is gated on `canRotate` only. The server answers 400 for both kinds (`PendingRotationMessage`, `ConnectorEntityService.rotateCredential`).
  - Spacing: `rotate-credential-form` has no stack class.
- **D1.** `RedirectAddressPending` is a private function in `ConnectorCredentialField.tsx` and can move. `useRedirectAddress(enabled)` takes the flag as planned. `SignInDestinations` is rendered only when not pending, so the rejected alternative is described correctly.
- **D2.** `connect(beforeRedirect)` runs the callback after start succeeds and before leaving. `returnRecordFor` has the owner binding, 15 minutes, sign-out reset and single use that the design claims. The callback always lands on `/connectors?signIn=`, and the edit dialog is the only place that starts a sign-in.
- **D4.** Keeping the written host only makes origins differ more often, never less, so the form cannot ask less than today. The Pekko behaviour is still an assumption; task 1.1 probes it before the fix.
- **D5.** The second Save sends `{credential, baseUrl, expectedBaseUrl: baseline}`. The server accepts a base URL equal to the stored one with a matching expected URL, so the design's flow works without a server change. C1 holds.
- **D7.** `.create-connector-form` is a flex column with `--space-4`, the class the edit form uses.
- **D8.** `everything(user)` is in `scripts/dev-data/selftest/seeds.mjs`. `npm run selftest:dev-data` is `ci.yml` line 238; the `frontend` job begins at line 79.
- **Specs.** `openspec validate connector-dialog-loose-ends --strict` says valid. The two MODIFIED requirements keep every existing scenario. Every ticket point has a task and a test.

### Stated selection criterion

"the cheapest test that sees it" is the only general criterion, and it is for the tests. For the approaches: D1 rejects the alternative because "that section is hidden while pending, so rejected"; D2 because saving first "would store something the user did not ask to save, and could fail or half-succeed before the redirect". No single overall criterion is stated.

### Verdict: CONFIRM

The plan is sound enough to build. The notes do not need another design round. Notes 1 and 2 will be checked at the final gate.

### Non-blocking notes

1. **D5, one state the table leaves out.** Stored AWAY (list refreshed, no 409 read in this form), `baseline` still HOME, a credential typed, and the user types HOME back. The `askedFor` definition makes HOME the asked origin. The sentence "Typing the shown origin again clears the credential as today" says it is cleared, but today's check compares with the store (`sameOrigin(connector.baseUrl, value)`), so it would not clear. A literal build can then hide a filled credential after the next 409 and say "updated", the fault being fixed. This is rare: it needs a store refresh other than `readAgain`, such as the name PATCH that precedes the move. The spec settles it: the form SHALL never report a save that dropped a credential entered in it. Build to that invariant (whenever the field is not shown, the credential state is empty; "shown origin" means `baseline`), and add this row to the 4.3 tests.
2. **D2, "any outcome" is too wide in the spec.** A sign-out or a session answered 401 deletes the record by design, so the `signed_out` landing normally cannot reopen the form. Add "unless the user was signed out meanwhile" to the requirement, so spec and code agree.
3. **D5 hint text.** In the "moved meanwhile" rows the hint would still say "This is another address", which is then untrue. Prefer a wording that holds in both cases and still names the origin.
4. **D2 details.** `saveValues` also requires a `brandId` matching its pattern (it silently saves nothing otherwise) and a local `returnPath`. The module has no delete function; removing an older record means calling `take`.
5. **D1 details.** The moved component needs the stylesheet that holds `.connector-credential-field__note`. On a server not set up for signing in, `SIGN_IN_NOT_SET_UP` can show twice in the edit dialog once "Sign in" is also pressed. Look at that state, and at the Retry button's width in the flex column, during review.
