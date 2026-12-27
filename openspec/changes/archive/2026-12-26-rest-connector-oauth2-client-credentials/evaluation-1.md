## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit `e32ad369d6f812830ac6ba813588ccfe1bf8e4fd` against live base `ca0b532479c1ac0ace6ec66d132fec6335edfc0f`.

### Phase 1: Spec Review — FAIL

The acceptance criteria are implemented and the task list matches the code. Four statements of `design.md` do not hold in the code:

1. **D4, "the repeat stays inside the read's existing deadline"** does not hold for one read path (change request 1).
2. **D5, "a new secret is bound only if the locked row's type, block and base URL are still those it was validated with"** does not hold for one race (change request 2).
3. **D3, classes that hold a secret print `<redacted>`** does not hold for three request classes (change request 3).
4. **D2, "the form's documentation says so"** (a missing `expires_in` counts as 5 minutes): nothing a user can read says it (change request 5).

Answers to the points that were asked:

- **D3 amendment (redaction strings kept with the token): sound.** The strings live in the same entry as the token, so the bound, the eviction and the removal on refusal apply to both. The expiry timer
  captures the Connector id only and compares the expiry again, so it neither keeps an evicted entry alive nor removes a newer token. The strings are read only by redaction; a fetch always decrypts the stored
  row. What remains after an edit, rotation or delete (at most 24 hours, or until the next read) is stated the same way in the code, `design.md` and `docs/secrets-inventory.md`.
- **D5 destinations.** These hold: create, pending create, PATCH (origin, block, auth type, absent `authType`), completion, a change to `none`, a PATCH or rotation racing a re-key, a stale read, redirects, and paging to
  another origin. No path turns another auth type into this one. The one gap is change request 2.
- **401 repeat.** At most once and never after a completed page, on every path. It is inside the read's limit on single, unpaged, paged and test reads, and not on the inference of an already resolved Connector.
- **Other auth types after the move to `RestSignedReads`: unchanged.** The paging clock starts at the same point with the same budget and the same reported text, the retry clock is not read more often, the connection test
  keeps its inner limit and gets no outer timer, and requests carry no new attribute. The existing driver, paging, rate-limit, redaction and Google Sheets specs pass.
- **`toString` of the request classes.** The rule applies; see change request 3.

### Phase 2: Code Review — FAIL

Gates, run by the evaluator:

| Gate | Result |
| --- | --- |
| `npm run lint`, `format:check`, `typecheck`, frontend build | exit 0 |
| `npm test` | root 1,431 passed; frontend 13,876 passed; 0 failed |
| Backend: every spec this change adds or edits, plus the REST driver, paging, retry, connector, completion, retirement, Google Sheets connector and read-limit specs (44 suites) | 499 passed, 0 failed |
| schema drift, OpenSpec hygiene, Scala quality | clean |
| `e2e/hel595-oauth-client-credentials.spec.ts` | 1 passed |

The full backend suite was not repeated. The executor's shard output was read: every shard exits 0 with 0 failures. The mutation runs each show failing cases for the rule they break.

Two probe specs, run in a throwaway worktree of the reviewed commit, failed and show the defects below:

- **Repeat time.** Request limit 2 s; the API answers each request after 1.5 s, 401 to the cached token. `inferSchema` stays inside the limit. `inferSchemaForResolvedConnector` answers successfully after 3,037 ms.
- **Rotation race.** The service's first read sees the Connector pending and it is completed before the write. A rotation with a secret, base URL B and token URL B answers success. The row then holds the new secret with
  base URL A and token URL A.

No file passes 400 lines. No inline qualified names, no dead code. Tests are behavioural: real sockets, real Postgres, real lock contention.

### Phase 3: UI Review — FAIL

Checked in the running app with its own browser: 1440, 1100, 768 and 390 px in light, 1440 and 390 px in dark. Create, server refusal, edit, change of sign-in settings, completion and the list all work. No horizontal overflow
at any width, no page error, and no console message except the browser's line for the two deliberate `400` answers. The secret field is a password field, forms submit from the keyboard, Save stays disabled
without the secret, and a 120-character client ID wraps on the completion page at 390 px.

One defect: change request 4.

### Overall: FAIL

### Change Requests

1. **Bound the repeat of the resolved-Connector inference.** `RestApiConnectorDriver.inferComposed` (`RestApiConnectorDriver.scala:219`) calls `signInRepeat` with its defaults (`mayRepeat` always true, no `timeLeft`), and the second
   `issuePage` gets a full new `requestTimeout`. Use the same limit as `signedFirstPage`: one `ReadTimeLimit(requestTimeout, ...)`, `mayRepeat` and `timeLeft` from it, and `bodyTimeout` from what is left on the repeat. Sharing that
   code between the two is better than copying it. Add the read to the driver spec's list of reads, and add a case that a repeat ends within `requestTimeout`, for this read and for `signedFirstPage`.

2. **Refuse a rotation of a pending client-credentials Connector before the unchecked write.** In `ConnectorEntityService.rotateCredential`, a stored client-credentials Connector that is pending falls through to `case _`
   (`ConnectorEntityService.scala:237`). `ConnectorRepository.rotateCredential` reads the row again; if the completion landed in between, it stores the secret without the D5 comparison and drops the request's `baseUrl` and `clientCredentials` with
   a success answer. Answer the existing pending refusal directly when `isStored(c)` and `c.isPending`, so that no Connector of this type reaches the unchecked write. Add a spec for that race.

3. **Print `<redacted>` from the request classes that carry the client secret.** `design.md` D3 states the rule without an exception, and these are the classes through which the client secret enters:
   `CreateConnectorRequest`, `RotateConnectorCredentialRequest` and `CompletionRequest` (its `token` too) in `ConnectorEntityProtocol.scala` (lines 66, 87, 119). Override `toString` so that none of them prints the credential or the completion token, and
   add them to `RestSignInPrintingSpec` or a sibling. No place that prints them today was found; this is the stated rule, not a leak.

4. **Do not show an API path to a user of the edit form.** After the base URL is moved to another host, Save stays enabled, and the form then shows "... use PUT /api/connectors/:id/credential with the new settings and the
   secret" (all widths, both themes). `DESIGN.md:93` asks for plain-language copy. `EditConnectorModal.tsx` already computes `movesOrigin`: disable Save while it is true (line 123), since the hint under the field names the button
   to use, or show that hint's text instead of the server's. Add a Jest case.

5. **Tell the user about the 5-minute default, or drop the claim.** `design.md` D2 says the form's documentation states that a missing `expires_in` counts as 5 minutes. Neither the form nor any document does. Add one short sentence where a user or an API
   client reads it (the Token URL hint or the helio-api-contract entry), or correct the sentence in D2 to say where it is documented.

### Non-blocking Suggestions

- `ConnectorEntityService.scala:4`: a space is missing after the comma in `ConnectorAuthShape,ConnectorBrand`.
- A repeat builds a new `RestRetrier`, so it ignores the source's `minIntervalMs` since the refused request and starts a new retry count. The time limit still bounds it. Worth a comment or one shared retrier.
- In the edit form the read-only sign-in fields look the same as the editable Name and Base URL. This is left to the visual review.
