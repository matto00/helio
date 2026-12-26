## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed at `9feb19930b6e5ec81414c9afddac70db80394c19` against base `92dcc42bf` (resolved live).

### What I verified (with evidence)

**Acceptance criteria**
- **A move needs the credential again, or removes it; a path change keeps it.** Met. `ConnectorAddressWrites.patch` decides on the row locked
  `FOR UPDATE`, as D2 says; `rotate` writes address and credential in one transaction and deletes the old row.
- **Clear message; the form asks.** Met in the running app: the field appears for another origin, names it, and Save is off while it is empty;
  a path change does not ask.
- **Access tokens.** D5 is implemented as written (`403` with a real token). See change request 1 for what its reasoning leaves out.
- **Neighbours.** I listed every place that reads a stored credential (`decryptForUse`: the REST resolver, S3, GCS, BigQuery, Google Sheets) and
  every writer of a Connector row, and found none missing from `neighbours.md`. The S3, GCS and BigQuery address is create-only, the Sheets
  address is pinned, webhook sources send nothing out.
- **Red first.** The two fakes record the header each received. The red run fails 22 tests. The seven mutation runs fail 4, 2, 2, 1, 2, 2 and
  1 tests, each the ones that name the removed rule.

**D1 to D8 against the code.** D1, D2, D4, D5, D6, D7 and D8 match. D3 is implemented as written, but the reason it gives does not hold.

**Round 1's change request** is done for the shipped form: every `PUT` carries the address the form showed, and a different stored one is `409`.

**Unusual addresses** in the running app: a trailing dot, another host after `@`, a backslash and an address without a scheme are refused; port
`0` and user info on the same host count as the same origin, and are sent there.

**UI.** Edit form, "Replace credential" and the completion page at 1280 and 390 px, light and dark: shared components and tokens, consistent with
the Add form and the sign-in card. A 160-character host wraps on the completion page with no sideways scroll. No console errors.

**Full backend suite** (run by the orchestrator): legs 0 and 1 passed, 2768 and 3402 tests, 0 failed. Later legs were still running, so they
are not part of this verdict. `ConnectorOriginRoutesSpec` had not run in the finished legs; I read its targeted green run.

The backend ran from the compiled classes with `java`, on the lane database. Both processes are stopped and the test user is deleted by id.

### The driver's question: accept or refuse a rotation without `expectedBaseUrl`?

**Refuse it, when the request names no address at all** (neither `expectedBaseUrl` nor `baseUrl`), with a "reload the page" message.
- D3 accepts it because "only a signed-in session can move a credentialed Connector, so a difference between what an older page shows and what is
  stored needs the owner's own second session". A further case was found and is
  covered by a test.
- An older page ages out in days. A script does not, and no person sees an address when it runs.
- The cost is small and is lowest now. An older page shows the server's message as it is, so one reload fixes it. A script adds one field.
  helio-mcp has no tool for this route. Once the optional form is released, tightening it later is a second change for the same callers.
**The completion page is different: accepting is right.** A pending Connector cannot move, whoever asks, and `PUT` refuses it, so an older page's
submit can only go to the address the link was made for. I submitted an older page's body: `204`, at the stored address.

### Verdict: REFUTE

One narrow change to the API; everything else ships as it is.

### Change Requests

1. **A credential replacement must say which address it is for.** `ConnectorEntityService.rotateCredential` (the
   `expectedBaseUrl.getOrElse(existing.baseUrl)` for the locked comparison) accepts a request that names none, so the goal "a stored credential is
   only sent to the origin it was entered for" does not hold for older pages and scripts.

   Required: a `PUT /api/connectors/:id/credential` with neither `expectedBaseUrl` nor `baseUrl` gets a `400` and writes nothing, in a session and
   with a token. The text should help both readers, for example: `Say which address this credential is for: reload the page and try again, or send
   expectedBaseUrl with the connector's base URL`. A request with `baseUrl` alone names its destination and may stay accepted. Keep the more
   specific answers for an absent, `oauth2` or pending Connector.

   Tests, red first: the case "accept a request that names no expected address" becomes a refusal with row and credential unchanged, for a session
   and a token; one case for a Connector whose address changed since the caller last read it.
   Give `expectedBaseUrl` to the existing callers in the specs.

   Texts to correct: D3 (the paragraph "Why `expectedBaseUrl` is optional", and "absent, the row is compared with ..."), the requirement "The
   address and its credential change together" with its scenario "A request that names no expected address", the token scenario "only the
   credential", task 6.2, the API reference entry, the README and scaladoc lines, and the PR body ("Requests without these fields work as before";
   add scripts that replace a credential to who is affected).

   If the owner prefers to keep accepting it, that is a product decision to record as such; the reason in D3 must be corrected in either case.

### Non-blocking notes
- With the field needed, comparing by origin (`SecretDestination.sameOrigin`) instead of as text would be enough for the goal, and would spare a
  script a `409` after a path-only edit. As text is also fine.
- evaluation-5.md's note on the message after a `409` ("reload and try again" although the form has already read the address again) stands.
