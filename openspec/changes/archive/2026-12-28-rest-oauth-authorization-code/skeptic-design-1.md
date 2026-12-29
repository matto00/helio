## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: the uncommitted artifacts of this change on HEAD `6240aa146ab286a43be3b70954845f6253cf0d4c`. `prior-reports.sh` answered `READY count=0`.
D2, D9 and D11 are open with the owner. They are judged only for soundness on the recommended answers, and none is decided here.

### What I verified (with evidence)

Everything below was read in the worktree. No server or test ran. `openspec validate --strict` says the change is valid.

- **Reads have one credential seam.** Every resolved read goes through `RestConnectorResolver.credentialFor` (`signedAs` in `RestSignedReads.scala`, `inferSchemaForResolvedConnector` in
  `RestApiConnectorDriver.scala`). Runs resolve with `Internal` and use `connector.ownerId`, so "a shared pipeline reads with the owner's sign-in" holds.
- **Every writer and deleter of a Connector row is covered.** They are `ConnectorRepository.create/createPending/repointPendingCredential/patch/rotateCredential/delete`, `ConnectorSignInWrites` and
  `ConnectorAddressWrites`. `ImplicitConnectorCleanup` also goes through `ConnectorRepository.delete`. No application code deletes users, and the cascade covers that.
- **Lock order is safe.** Re-key, delete and callback store take the Connector row, then the grant. A renewal store takes only the grant. There is no cycle.
- **State and PKCE.** `OAuthGrantStateStore` spends in one `DELETE ... RETURNING` with the user in the predicate and keeps the verifier out of Slick's logs. The planned helper keeps both. Login fixation in both
  directions is answered by the user-bound state.
- **Lease.** The Twitch algorithm fits: claim, call with no connection held, prepared rows, three attempts, follow another live lease. The lost-reply behaviour is honest and ends.
- **Token client.** `PinnedExchange` gives the egress guard, pinned address, no redirects and one deadline. 8 s and 64 KB match `OAuthTokenClient`.
- **Callback page.** `AppRoutes` renders before `App`'s rehydrate effect runs, so a child effect can replace the URL before the app's first API request. The token-page list, header and service-worker list exist as described.
- **Old instance.** `ConnectorAuthShape.parse` keeps the unknown type and `buildAuthHeaders` sends nothing for it, as D1 says.
- **`HELIO_APP_URL`** is set by `cd-backend.yml`. D2 needs no new variable.
- **Migration.** V175 is the last one in the tree. D3 follows V171's shape, with explicit grants.

### Stated selection criterion
"What is really the same is shared" (design.md, Context), with, for the lease: "In Twitch it is interleaved with hourly validation and keyed by user; pulling it apart would rewrite Twitch, which this ticket excludes".

### Verdict: REFUTE

The structure is sound. Five points would lead an implementer to wrong or conflicting behaviour. All can be fixed in the artifacts.

### Change Requests

1. **D3 gives two outcomes for one condition.** Its second bullet says a read whose Connector does not match the grant's `bound_to` gets "This connector changed while it was being read; try again". Its third bullet says a
   grant left behind by an old instance "reads as 'sign in again'". Both are the same observation: the Connector row in hand and the grant row disagree. Built from bullet 2, a stale grant answers "try again" on every read
   for ever while D9 shows `needs_sign_in`. Built from bullet 3, a harmless race asks for a new sign-in. State how they are told apart, for example: on a mismatch read the Connector row again; if it now matches the
   grant (or differs from the row in hand), answer "changed"; if it is unchanged, answer "sign in again". Add both cases to task 6.1, which today names only "the stale Connector row".

2. **D6 does not say what happens when a freshly renewed token is refused too.** "With a refresh token: expire the access token" applies to any 401 of the current generation. `RestSignInRepeat` calls `refused` after the second
   attempt as well (`drop(next)`), and after a first attempt whose token was not from the cache. For HEL-595 that only empties a memory cache. Here it expires the shared stored token. So one source whose endpoint always
   answers 401 (for example a missing scope) makes every one of its reads renew, and expires the token of every other source on the Connector each time. Each renewal spends a single-use refresh token and risks the lost
   reply that D6 itself names as costing the sign-in. That defeats D6's own rule that one endpoint "must not sign out every source of the Connector".
   Decide and write down:
   - what counts as `fromCache` for this type (renewed by this read, joined another read's renewal, or read as stored);
   - that a token refused right after its renewal is kept and only recorded in `refused_at`;
   - what stops the next read of the same source from renewing again at once.

   The spec scenario "The API refuses a token that can be renewed" needs a sibling for "the renewed token is refused as well", with the number of API and token requests, as HEL-595's spec has. Add a test with two sources on one Connector.

3. **A revoked sign-in with no refresh token still shows as signed in, and nothing uses `refusedAt`.** For a provider whose tokens never expire and come without a refresh token, which D5 supports on purpose, a revocation is visible only as a
   401. D6 then sets `refused_at` and D9 keeps `state: "signed_in"` with `refusedAt`. D10 never mentions `refusedAt`: the row shows only "Sign in needed", and the section has no state for it. The ticket's scope says
   "A Connector shows whether it is signed in or needs signing in again". Specify in D10 and the spec what the row and the edit section show when `refusedAt` is set, and what the agent-facing `needsSignIn` says then. `OAuthGrantPanel` already
   has `showReconnect` for this case.

4. **A reused message is wrong for this type.** D5 says that for `unauthorized_client` "and the other known codes" HEL-595's fixed message "says what to check". That message is `OAuthTokenMessages.GrantNotAllowed`: "The token URL does not allow the
   client credentials grant for this client" (`OAuthTokenMessages.scala:9`, chosen at `OAuthTokenClient.scala:171`). A user of the authorization-code type would be told about a grant they did not configure. Add a text for this type to D7 and
   to `isMessage`, keep the existing one unchanged for HEL-595, and name the mapping in D5.

5. **Standing specs would contradict the change, and no delta is planned for them.**
   - `connectors/connector-management`, "Client-credentials Connectors guard their update and rotation": "For every other auth type the rotation operation MUST refuse those two fields with `400`". D8 makes rotation accept `expectedTokenUrl` for
     this type.
   - `connectors/connector-management`, "Moving a credentialed Connector takes a signed-in session": "Every other Connector operation a token can use SHALL be unchanged", with a scenario in which a token replaces only the credential and "it
     succeeds". D8 answers `403` to create and to every re-key by a token.
   - `mcp-data-source-tools` (`list_connectors`, and the workspace-context fan-out) and `workspace-context-assembly` ("Connectors surfaced in workspace context"): entries carry "only" or "exactly" `id`/`name`/`kind`/`host`. D9 adds
     `needsSignIn`. (They already omit `pending`; put that right in the same text.)
   - `frontend-security-headers` lists the token pages by name, and the new page is not among them.

   Add MODIFIED deltas for these. The proposal's "Modified Capabilities" must list them, and also `rest-api-connector`, which has a delta but is not listed.

### Non-blocking notes

- D5: say that `invalid_grant` deletes the credentials only where the generation is still the one sent, as Twitch's `markReconnect` does. Otherwise a stalled holder's late answer could delete a newer sign-in.
- D4: name the status when `bound_to` no longer matches after the exchange (`invalid_state` seems meant). Tokens just received are then dropped.
- D8: the delete must lock the grant before it reads the two token ids. The cascade removes the grant row, so a renewal that stores in between would leave its new credential rows behind. Task 6.3 should force that order.
- Deploy window: an old instance's PATCH does not know this block, so it could change the token URL without the secret. `bound_to` then stops the grant, but the next sign-in would send the stored secret to the new URL. It is short and
  needs a Connector already made on a new instance. State it in Risks, or bind the secret as well.
- Deploy window or rollback: an old instance that deletes such a Connector leaves its two encrypted token rows. The rollback note covers rows by name; say the same for this case.
- D9: MCP's list is built in `helio-mcp/src/helioApi.ts` from `GET /api/connectors` (`ConnectorMeta`), not from `ConnectorSummary`. It has to derive `needsSignIn` from `signIn.state`; there is no summary field to relay.
- Task 4.3: `shared-test-fixtures/csp-reports/route-patterns.json` also needs the new route (`tokenPages.ts` says so).
- C4: `ApiRoutesTree.scala` is at 394 lines, `Main.scala` at 389, `ApiRoutesPipelineWiring.scala` at 387, `ConnectorRepository.scala` at 361 and `ConnectorEntityService.scala` at 357. Name the splits in the tasks, as 4.2 does for the edit dialog.
- D4: give the callback route the fixed malformed-body answer the completion routes have (`malformedBodyHandler`), so a broken body holding the code is not echoed.
- D6: the server's general request timeout is 20 s. A waiter's 15 s plus the API call can pass it on direct requests, and the user then gets the generic timeout answer. Consider a shorter wait there.
- D10: the "Change sign-in settings" dialog should say that saving a changed address, client id or scope ends the sign-in.
- Risks: some providers name a dead refresh token with their own error code. The sign-in is then kept and the message points at the settings. "Sign in again" could be added to that text as a second thing to try.
