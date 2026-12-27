## Skeptic Report — design gate (round 1, skeptic-design-1.md)

### What I verified (with evidence)

Reviewed at `2769a5ba2caf0b61a19dd82c74e0f735dccecd6b`, by reading code; nothing was run. `prior-reports.sh` answered `READY count=0`.

- **One place for the token (D4).** `buildResolvedRequest`, `fetchPaged` and `inferSchemaForResolvedConnector` in `RestApiConnectorDriver` all go
  through `RestConnectorResolver.credentialFor`. Holds.
- **Every page (AC 2).** `RestPagedFetch` builds each page and the probe from the first request (`first.withUri`), so the header and the redaction
  attribute travel along. Pages on another origin are refused. Holds.
- **Repeat after a 401.** `RestRetrier` does not treat 401 as retryable. An unpaged read's `ReadTimeLimit` and `RestPagedFetch`'s deadline both start after the
  credential is resolved, so a repeat needs the remaining time passed to it. The design says so.
- **Token fetch (D2).** `PinnedExchange.resolve` and `apply` exist as described. The teardown bound is 5 s, so the separate race at 8 s is needed and is stated.
- **Connection test.** `issueTest`'s 15 s timer starts after `buildResolvedRequest`. D4's rule that the token fetch counts against the 15 s is needed and is stated.
- **Errors (D6).** `EngineSourceLoadOps:114`, `SourceReadRefusal` and `PipelineRunTerminalWrites` classify by `isLimitError` and `isBusyError`. `CreateSourceEnvelope` puts any
  `Left` in `fetchError`. The mapping holds. `SourceReadLimits.scala` is at 397 lines, as stated.
- **Rotation (D5).** `rotateCredential` inserts a new row, repoints and deletes the old row on the locked Connector row, so the row id is a valid version key and an
  old secret cannot be read after a re-key. Holds.
- **Change to `none` on a completed Connector.** `ConnectorCredentialRetirement` decides on the locked row and deletes the secret. Holds.
- **Change to `none` on a pending Connector.** Does not hold; see Change Request 1.
- **Rolling deploy (D1).** `buildAuthHeaders` ends in `case _ => Nil`, so an old instance sends no header for the new type. Holds.
- **Coverage.** Each of the eight acceptance criteria maps to a decision and a task. No placeholders. The contract updates are planned.

### Stated selection criterion

"It holds a secret, so it must not inherit `oauth2`'s secret-free rules." and "Rejected: `oauth2` plus a grant field. Every existing `== "oauth2"` check would have to be
found and split, and a missed one deletes a secret." (D1)

### Verdict: REFUTE

(Steps 3 and 4 of Change Request 1 were reworded after the verdict to describe this change only. The verdict and the required revisions are unchanged.)

### Change Requests

1. **D5 and D7: a pending Connector can be switched to `none` while its completion link is live, which defeats the protection D7 promises.**

   D7 says of the origin shown to the person: "D5 makes it impossible to change between the lookup and the submit." That is not true of the design as written. D5 fixes the block and the base-URL
   origin on a pending Connector, but it also lets the auth type change "from this type to `none`" and does not exclude pending ones. The sequence is:

   1. The API caller creates a pending client-credentials Connector with a legitimate token URL and hands over the link. The page says "Helio will send this secret to <origin>".
   2. The caller patches the Connector to `authType: "none"`. It is pending, so there is no secret to retire: `ConnectorCredentialRetirement.update` takes `case None => plain`. The completion token stays valid.
   3. The person submits the client secret. The design adds no check of the auth type, block or origin at the bind step, so the secret is now bound to a Connector that is no longer of this type.
   4. None of D5's protections apply any more, because they are all "for this type", so nothing in this design keeps the secret at the origin the person was shown.

   This breaks AC 7 for the person D7 sets out to protect, who did not choose the address.

   Required:
   - State in D5 that a **pending** client-credentials Connector cannot change its auth type at all, `none` included (`400`), and that this is checked on the locked row like the other PATCH
     rules. Alternatively, make the bind step refuse, on the locked row, unless the auth type, block and origin are still those the link described. Either way, correct D7's sentence so it names the rule it rests on.
   - Update the spec: "The auth type MUST NOT change into this type, nor from it to anything but `none`" needs the pending exception, with a scenario (patch a pending one to `none`: `400`, and the link still
     binds the secret to the described settings).
   - Add the test and a mutation for it to tasks 6.2 and 6.4, including the interleaving lookup, PATCH, submit.

### Non-blocking notes

- **D3, false statement about freshness.** "A token that is fresh when a read starts stays valid through its last page, unless its whole life is shorter" does not follow from
  `margin = min(longest read, half its life)`. The longest read is 180 s (60 s request plus the 120 s maximum wait), so any life under 360 s can leave less than that. With a life of 200 s the margin is
  100 s, less than the 120 s a paged read may take; a 401 on a later page then fails the read, because D4 does not repeat after a completed page. The trade-off is acceptable, but the sentence should give the real bound (twice the longest read).
- **D3, "newer" has no definition.** A version is a random row id plus settings, so the cache cannot order two versions. A read that loaded the row before a re-key and asks the cache afterwards will replace the newer
  entry under "an entry of another version is replaced". That is harmless: the old credential row is gone, its fetch fails, and the next read fetches again. Say what is guaranteed (a completion touches only the
  entry it was started for), so the test does not assert an ordering that cannot exist.
- **D4, joined fetches.** Say whether a read that joined another read's fetch counts as "fetched by this same read" for the retry rule.
- **D5, locked-row mismatch.** The answer when the re-check on the locked row fails is not given, for example a rename that races a re-key. Name the status and message.
- **D5, rotation with only `credential`.** If another re-key commits first, the new secret is paired with settings its sender may not have seen. Both callers are the owner, so this is a remark only.
- **D7, pending request.** The block must reach `ClientCredentialsRules` as raw JSON through the pending route's typed request, or a `clientSecret` inside it is dropped silently instead of giving D1's `400`.
- **D6, placement.** `SourceReadLimits` is in `domain.engine` and will call `OAuthTokenMessages`. Put the messages in the domain (as `MultiObjectMessages` is), not in `services/oauth`.
