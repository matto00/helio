## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed at `fedd71d008b7a3cfb7b26b9d01a1ceccd28d683b` against base `538c5bc97` (resolved live).

### What I verified (with evidence)

**Acceptance criteria**
- **A move needs the credential again, or removes it; a path change keeps it.** Met on the server. `ConnectorAddressWrites.patch` decides
  on the row locked `FOR UPDATE`. In the running app (`api.txt`): a move by base URL alone and a change of scheme are `400`; another path,
  another letter case and `:443` are `200`; a move with `authType` `none` is `200`.
- **Clear message, and the form asks.** Met for the move itself. Message and form read in the running app. Change request 1 is about
  "Replace credential" in the same form.
- **Personal access tokens.** Decided (D5) and met: with a real token, base URL alone, with a `bearer`, empty or unknown config, an address
  that does not parse, and a `PUT` with a base URL are all `403`.
- **Neighbours.** Each row of `neighbours.md` read against the code. `SourceConfigEditService.CreateOnly` holds `connectorId`, `url`,
  `host`, `port`, `user`, `password`; S3, GCS and BigQuery edits are refused; `joinUrl` always ends the authority before the endpoint;
  `Host` is a reserved default header (`400`, `api.txt`).
- **Red first.** The two fakes assert on the headers each received. The five mutation runs fail 4, 2, 2, 1 and 2 tests, each the ones that
  name the removed rule.

**Beyond the listed checks**
- **Writers of a Connector row:** `patch`, `rotate`, `repointPendingCredential` (only when no credential is bound), create and delete. No
  raw SQL writes the table, and no assistant, patch set, proposal, import or undo path calls an update.
- **Comparison and sender agree:** I ran 30 unusual addresses through the compiled `SecretDestination`, the request `Uri` and the JDK
  parser that chooses the connection address (`Probe.java`). Every address accepted as the same origin is also sent to that host; an
  address that one parser refuses is never the same origin.
- **Locks and overlap:** patch, rotate and delete lock the Connector row first, then touch credentials. 60 overlapping writes in the
  running app gave only `200`, `403` and `409`, and left no credential row without a Connector.
- **Reads:** base URL and credential id come from one row, and the old credential row is gone after a move, so a run in progress cannot mix
  them.
- **Pending and completion:** a move is `400`, also with `none`. The lookup of an address with user info, port and query returned
  only `https://<host>:8443`.
- **UI:** edit form, pending message, "Replace credential" and the completion page at 1280 and 390 px in both themes. Shared components
  and tokens, consistent with the Add form, both themes sound. The only console errors are the session check (`401`) of the signed-out
  completion page.
- **Full backend suite** (run by the orchestrator): leg 0 passed, 2768 tests, 0 failed. Leg 1 was still running when I wrote this, so
  legs 1 to 4 are not part of this verdict.

The backend ran from the compiled classes with `java`, on the lane database, because sbt was busy in this worktree.

### Verdict: REFUTE

The server side is sound. One path in the shipped form still ends with a credential saved for another address than the one on screen.

### Change Requests

1. **"Replace credential" can save a credential for an address the form does not show.**
   `frontend/src/features/connectors/ui/RotateCredentialModal.tsx:47-52` sends `{credential}` alone unless a refusal came before it. The
   server compares its locked row only with its own read at the start of the same request
   (`ConnectorEntityService.rotateCredential`, `existing.baseUrl`), so it cannot see that the page is older than that. The page can be much
   older: `ConnectorsPage.tsx:130-134` reads the list only while the slice is `idle`, so a tab keeps the list it first read until a reload,
   also when the user leaves the page and comes back.

   A further case was found and is covered by a test.

   This is against the goal in `design.md` ("only sent to the origin it was entered for") and the added requirement "no read pairs a
   credential with an address it was not entered for". The `409` of D3 exists for this case but covers only the length of one request.

   Required: the request says which address the person saw, and the server refuses when the stored one differs. For example an optional
   `expectedBaseUrl` on `PUT /api/connectors/:id/credential`, which becomes the `expectedBaseUrl` that `ConnectorRepository.rotateCredential`
   already takes, with the same `409` and nothing written. The form sends the stored address it shows, in the plain dialog and in the move.
   The field stays optional, so other callers keep working. Another shape is fine if this holds: a credential typed into the form is
   never saved for an origin other than the one the form showed.

   Tests, red first: a route or service test (the address given differs from the stored one: `409`, row and credential unchanged), and a
   jest test that the plain "Replace credential" sends the address. Update D3, D6, the two spec deltas and the API reference.

### Non-blocking notes
- Do in the same pass if small: the plain "Replace credential" dialog names no address. The completion page and the move hint both do; the
  same sentence (`It will be sent to <origin>.`) fits there. After a `409` the person is told to reload; reading the list again would be
  kinder.
- `ConnectorAddress.css`: the message inside the "Replace credential" dialog does not wrap a long address (also in evaluation-4.md). The
  new `409` makes that message more likely, though it quotes no address.
- The `400` for a move the form did not foresee shows the API route (`PUT /api/connectors/:id/credential ...`) to a person. It is rare,
  because the form normally asks first.
- An added default header may still be shown and sent at the new address (D7, stated and accepted).
