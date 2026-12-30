## Context

See proposal.md. Files: `EditConnectorModal.tsx` (362 lines), `RotateCredentialModal.tsx`, `ConnectorSignInSection.tsx`,
`connectorOrigin.ts`, `AuthDirectives.scala` (`sessionRedirectIdentity`).

## Goals / Non-Goals

**Goals:** the eight points, each red first, then fixed with the cheapest test that sees it.

**Non-Goals:** server-side credential rules (`SecretDestination`, `ConnectorAddressWrites`, `ConnectorEntityService`) are not
touched. No new control or layout.

## Decisions

**D1 Redirect address.** `EditConnectorModal` calls `useRedirectAddress(signsInAtProvider)` and, directly above the read-only
`AuthorizationCodeInputs` (the place it has in the Add form), renders the existing `RedirectAddressField` when ready and the
existing `RedirectAddressPending` otherwise. On a server that is not set up, a Connector that is not pending has it said by the
sign-in section instead (once, and no sign-in is offered; Disconnect stays). `RedirectAddressPending` moves unchanged from `ConnectorCredentialField.tsx` to its
own file so both can use it. Shown for a pending Connector too: the owner of an agent-prepared Connector needs it before the
completion. Alternative, the `redirectAddress` row of `SignInDestinations`: that section is hidden while pending, so rejected.

**D2 Unsaved name.** Sign in leaves the app for the provider. Saving first would store something the user did not ask to save, and
could fail or half-succeed before the redirect. So the name is kept, not saved. `ConnectorSignInSection` gets the unsaved name
(`null` when the name is unchanged or blank) and passes `beforeRedirect` to `grant.connect`. It writes a record through the existing
`returnRecordFor` (own key; values `{connectorId, name}`; bound to the user, 15 minutes, deleted on sign-out, consumed once), in a
new module imported by `store/store.ts` like the Google and Twitch ones. Nothing is written when there is no unsaved name, and an
older record is then removed. On the landing `/connectors?signIn=<status>`, any status, `ConnectorsPage` takes the record and, once
the list is loaded and holds that Connector, opens its edit dialog with the kept name in the field, still unsaved. A Connector that
no longer exists opens nothing. The dialog reopens only when there was an unsaved name; otherwise the landing is as today. The
status toast must stay readable with the dialog open: check in the browser; if a failure toast is covered, it is still there after
the dialog closes (`duration: 0`) and the dialog's own section shows the sign-in state.
If the browser never leaves (address not followed, `redirect` returned false) the dialog is still open and a stale record must
not reopen anything later without a `signIn` landing: it is only read on such a landing.

**D3 Log line.** `sessionRedirectIdentity(callback: String)`; the message is `Session lookup failed on the {} callback ({})`.
Callers pass `Google Sheets`, `Twitch`, `connector sign-in`. Behaviour is unchanged. Twitch had the same wrong text. Scaladoc that
says "Google Sheets ONLY" is corrected.

**D4 Naming an address.** `originOf`, `sameOrigin` and `isAnotherOrigin` share one parser in `connectorOrigin.ts`. The browser's
`URL` rewrites numeric hosts (`010.0.0.1` becomes `8.0.0.1`, also hex, short and single-number forms), while the server keeps the
host as written (`SecretDestination`). When the browser's host is an IPv4 address and the host written in the text (after user info,
before port) differs from it, the written host is used, lower-cased. Everything else stays as `URL` gives it. So the form asks for
the credential whenever the server would, in these cases too, never less often than before. Probe first what Pekko's `Uri` keeps for
such hosts and pin it in `SecretDestinationSpec` (a guard, no production change), with the same rows in the jest spec.

**D5 Credential typed for a move.** Cause: `asksCredential` derives only from "stored origin differs from typed origin". When the
stored address becomes the typed one (reread after a 409, or any list refresh), the question disappears, `handleSubmit` sends
nothing and says "updated". Fix: the form remembers every typed origin it asked for, that is every origin that was another one than
the stored one when typed (`askedFor`). It asks while the typed URL moves the Connector, OR its origin is in `askedFor` and the
stored address is on that origin. Every origin, not only the last: editing a host passes through other origins, and with one
remembered, deleting and retyping one character after a move would forget the typed one and drop the credential again. The
stored-address condition keeps the memory from asking where the move question already answers. While it asks, the credential is required and Save
sends `{credential, baseUrl: typedUrl, expectedBaseUrl: baseline.baseUrl}`. The secret can only go to the origin the hint names, and
the server still compares `expectedBaseUrl`. Typing the shown origin again clears the credential as today.

| stored | typed | askedFor holds | asks |
| --- | --- | --- | --- |
| HOME | AWAY | AWAY | yes |
| HOME | HOME (typed back) | AWAY | no, credential cleared |
| AWAY (moved meanwhile) | AWAY | AWAY | yes, credential kept |
| AWAY (moved meanwhile) | AWAY/other-path | AWAY | yes, credential kept |
| AWAY (moved meanwhile, form untouched) | HOME (as opened) | none | no |

Pending, `none`, `oauth2` and the two sign-in kinds are excluded exactly as today.

**D6 Pending.** For a pending Connector the credential row shows neither mask nor button, for "Change sign-in settings" as well
(the server answers 400 to both). The hint reads "This connector is waiting for its credential.", the first words of the form's
existing pending message. The state is read from the store, so a completion while the dialog is open brings the button back.
A `none` or `oauth2` Connector keeps its own hint.

**D7 Spacing.** `rotate-credential-form` uses the `create-connector-form` stack class (and imports its stylesheet), as the edit and
"Change sign-in settings" forms do.

**D8 CONTRIBUTING.** A fifth step under "Adding a new ACL'd table": a table that belongs to a user needs a seed row in
`everything()` in `scripts/dev-data/selftest/seeds.mjs`, or `scripts/dev-data.selftest.mjs` fails CI's `frontend` job. Verify the
file, function and job name before writing. The self-test is itself the check, so no new test.

## Tests

Jest for every dialog point (extend `EditConnectorModal.address`, `.seenAddress`, `.oauth2` and the ConnectorsPage sign-in specs);
a slice of `connectorOrigin.test.ts` for D4. Backend: the log text for each of the three callbacks, in the existing identity and
callback specs. No new browser test: the one layout point is a shared class, asserted in jest and looked at in both themes at 1280
and 390 px during review.

## Risks / Trade-offs

- A reopened dialog after sign-in is new behaviour, but only for a user who left a name unsaved.
- D5 keeps asking after the address already matches. That is one field more, in a rare race, against a lost credential.
- `EditConnectorModal.tsx` must stay at or below 400 lines, or be split in this PR.
- HEL-2293 edits `GoogleSheetsOAuthRoutes.scala`: keep that change to the one call.

## Planner Notes

Self-approved: keep the name rather than save it (D2, driver's rule), the Twitch log text (D3, same line), the wider numeric-host
rule (D4, same cause).

## Design-gate notes (skeptic-design-1), binding for the build

- N1 (D5): invariant: whenever the credential field is not shown, the credential state is empty. "The shown origin" is the
  baseline's. Case to test: list refreshed to AWAY, baseline HOME, credential typed for AWAY, then HOME typed back: the field goes,
  the credential is cleared, and Save claims nothing about it.
- N2 (D2): the name does not survive a sign-out or a session answered 401; that is by design.
- N3 (D5): when the stored address already is the typed one, the hint drops "This is another address, so" and reads "Enter the
  credential again. It will be sent to <origin>." In all other cases the hint is unchanged.
- N4 (D2): `saveValues` needs a `brandId` that matches its pattern and a local `returnPath`, else it silently saves nothing; an
  older record is removed with `take`.
- N5 (D1): `RedirectAddressPending` needs the stylesheet that holds `.connector-credential-field__note`. Look for a doubled "not set
  up" text beside the sign-in section and at the Retry button's width in the form's column.
