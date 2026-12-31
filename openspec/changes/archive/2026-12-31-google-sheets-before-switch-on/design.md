## Context

- `RestSignInRepeat.sheetsRefusal` (`domain/connectors/RestSignIn.scala`) replaces the error of an `oauth2` read by a
  fixed text chosen from Google's last HTTP status. Its map holds `400`, `401`, `403` and `404` only. The status rides on
  the request (`RestSignIn.StatusKey`); no reply text is parsed.
- `GoogleSheetsMessages` is the only place for a Sheets text; `isMessage` lets a run show it, `isUpstream` makes a direct
  read answer `503` with `Retry-After`.
- `GoogleSheetsTokenProvider.refused` checks a refused token by refreshing it. It joins calls in one process while a check
  runs, and has no limit over time or across instances.
- The REST sign-in's limit (`ConnectorOAuthRepository.expireAfterRefusal`) is one conditional `UPDATE` judged by the
  database clock, so it holds across instances.

## Goals / Non-Goals

**Goals:** the "Done when" of the ticket. **Non-Goals:** see proposal.md.

## Decisions

### D1: `429` gets a new text, `5xx` the existing one

`GoogleSheetsMessages.TooManyRequests` = "Google Sheets is getting too many requests right now; try again in a few minutes".
A `5xx` ends in the existing `Unavailable`, "Google Sheets is unavailable right now; try again shortly", which is what a
failing token endpoint already says. Two texts, because the causes differ: a `429` is Google's per-minute quota, often
caused by the user's own reads; a `5xx` is a fault at Google. Neither contains "reconnect Google Sheets", so the source's
page does not offer Reconnect.

`isUpstream` becomes true for both, so preview, refresh, sample, infer, dry run, step preview and run answer `503` with
`Retry-After` as they do for `Unavailable`. A connection test keeps `200` with `ok: false` and the text; a create keeps
`201` with the text as `fetchError`.

`sheetsRefusal` maps the status with a function: the four existing codes, `429`, and `500` to `599`. The existing
`Google Sheets refused a read: connector=<id> status=<status>` log line covers the new codes. Any other status keeps
today's behaviour. The last status decides, also when the read ends in another error after such an answer.

The retry of a `429` stays as it is (`rest-source-rate-limit`: a source without `rateLimit` gets the defaults, 3 retries and
at most 60 s of waiting). So a run, dry run, sample or step preview over a busy Google sends up to 4 requests and only then
shows the text, also when it stopped because Google's `Retry-After` was longer than the allowance. A `5xx` is not retried.
Turning it off for Sheets was refused: it is specified and helps with a per-minute quota.

### D2: the check of a refused token is claimed in the database, at most once in 10 minutes

`GoogleSheetsGrantRepository.claimRefusalCheck(userId, accessCredentialId): Future[Boolean]`, one statement in the
user's row-level-security context:

    UPDATE google_sheets_grants SET updated_at = now()
    WHERE user_id = ? AND access_credential_id = ? AND updated_at <= now() - interval '10 minutes'

`refreshIfStillStored` keeps its comparison of the refused token with the stored one, then claims, and refreshes only
when the claim answers `true`. Two instances that see the same refusal run the same `UPDATE`; PostgreSQL serialises them
on the row, the second re-evaluates the condition and changes nothing. The in-process join stays: it saves the lookups of
a burst.

`updated_at` is written by a connect, a reconnect, every stored refresh and now by every claim. So:

- The claim is spent before Google is asked. A refresh that fails, throws or dies with its instance counts too.
- At most one refresh per user in 10 minutes starts from refused reads, on all instances together. This is the REST
  sign-in's guarantee.
- A grant or token stored less than 10 minutes ago is not checked. **This differs from the REST sign-in**, which always
  allows the first check. Effect: when a user removes Helio at Google within 10 minutes of a connect or a refresh, a read
  still ends at once in the reconnect text and the source's page still offers Reconnect, but the status reads `connected`
  until the next refused read after those 10 minutes, or until the token expires. Since every refresh of an expired token
  writes `updated_at`, this window comes back about once an hour for an active user.

Alternative refused: a `refusal_checked_at` column as in V177. It keeps the first check immediate, but needs a migration
(V181) for a delay of at most 10 minutes that changes no message. The driver asked for no migration where possible.
Alternative refused: a time limit in process memory. It does not hold across instances or a restart.

`updatedAt` of `GET /api/google-sheets/oauth` moves with a claim. No client reads it (checked in `frontend/src` and
`helio-mcp/src`); the contract skill says so.

A refresh because the stored token has expired is not a refused read and is not limited; it is unchanged.

### D3: disconnect ends the access at Google

Google's documentation (developers.google.com/identity/protocols/oauth2/web-server, "Token revocation"): POST the token to
`https://oauth2.googleapis.com/revoke`; it may be an access or a refresh token; `200` is success, errors are `400` with an
error code; "Revocation removes all OAuth 2.0 scopes previously granted to a project, invalidating any issued access or
refresh tokens", for every client of the project. So it also ends other Helio accounts on that Google account. The owner
accepted that, with a sentence that says it. Google sign-in uses the same client, so the next sign-in with Google may ask for
consent again; Helio keeps no token of it and nothing breaks. Google also says a revocation can take a while to take effect. Such an account's next refused read ends in the existing reconnect text.

`GoogleSheetsGrantService.disconnect(userId): Future[Boolean]`, `true` when nothing is left to end at Google:

1. `find` the grant. None: `true`, Google is not asked.
2. Decrypt the refresh token (the access token may have expired). If that fails, step 3 still runs and the answer is `false`.
3. `removeIfRefreshCredential` for the grant read in step 1. `false` means it was replaced or removed meanwhile: start
   again at step 1, at most 3 times, then `remove` whatever is there and answer `false`. So the token sent to Google is the
   token of the grant that was removed.
4. `GoogleTokenClient.revoke(refreshToken): Future[Boolean]`, which never fails. `true` for `200` and for an error code
   `invalid_token` (already expired or revoked, for example because the user removed Helio at Google first; Google documents
   that code for its JavaScript library, not for this endpoint). Everything else is `false`: another status, a failed
   connection, 5 seconds without a complete answer.

Helio's copy goes first, so a slow or failing Google can neither keep it nor fail the request; a database failure in step 3
is an error as today and Google is not asked. If the server dies between 3 and 4 the access stays at Google unsaid;
accepted, the other order could leave a grant that no longer works.

The request: form body `token=<refresh token>`, never a query parameter. `RevokeTimeout` 5 s bounds the whole call by a
deadline; it is a constructor parameter so that a spec can shorten it. Its own pool settings (connect and idle timeout equal
to that limit, no retries, `OutboundClientSettings.quiet`) keep a hanging revoke from holding the connections that token
refreshes use. The reply is read up to a small size limit, only for the error code. A failure is one `WARN` with the status
and a plain code, or the exception class: `Google Sheets access could not be ended at Google (...)`.

`revokeEndpoint` is derived from `tokenEndpoint` (last path segment `token` becomes `revoke`), so a spec that points the real
client at a local server can never reach Google through the other address; any other last segment makes the revoke answer
`false` without a request. `StubGoogleTokenClient` overrides `revokeImpl`. A reply after the deadline is cancelled.

The route: `204` when `true`, else `200` with `{"endedAtGoogle": false}` (`schemas/auth/`). `204` stays the ordinary answer,
so a client that checks only for success, or for `204`, works as before in the ordinary case. A `DELETE` repeated after an
unconfirmed one answers `204`: nothing is stored here any more, not "Google confirmed". The flag is not asked, as today.

Alternatives refused: revoke first and delete after (a hanging Google delays the deletion); a background retry (it would have
to keep the token the user asked Helio to delete); an always-`200` body (it breaks the documented `204` for no gain).

### D4: what the user reads

- Beside Disconnect in Settings (inside the existing effect text, after its first sentence) and in Add source (one text line
  in the existing panel, shown whenever its Disconnect button is, also with Reconnect): "If you disconnect, other Helio
  accounts that use the same Google account lose access to Google Sheets too and must reconnect."
- After a disconnect that Google did not confirm, after "Google Sheets is disconnected." in Settings and as a text line in
  Add source: "Helio deleted its copy of the access, but Google did not confirm that it ended. You can remove Helio in your
  Google Account, among the apps connected to it."

Both live in one file under `sources/googleSheets/`, as Twitch's do. The shared code stays provider-neutral:
`OAuthGrantApi.disconnect` may answer a notice (`string | null`, or nothing), `useOAuthGrant` keeps it as `notice` until the
next connect or disconnect (set before the status is read again), `useConnectedAccount` passes it through, `ConnectedAccountRow` puts it in the same `role="status"`
paragraph that takes focus, and `OAuthGrantPanel` renders it and an optional `wording.disconnectNote`. Twitch and the
Connector sign-in set neither, so nothing changes for them.

## Risks / Trade-offs

- Clocks: a connect and a refresh write `updated_at` from the instance's clock, the claim compares with the database's.
  A skew of seconds moves the 10 minutes by seconds. A repeated claim is judged by the database clock alone.
- A `503` instead of a `502` is a contract change; the flag is off for every tier.
- The disconnect request can take up to 5 seconds longer. The button is disabled meanwhile, as today.
- A user who reconnects the same Google account in another tab while the revoke is on its way loses the new access too; the
  next read says to reconnect.
- HEL-2258 edits another test of `GoogleSheetsReadMessageSpec`, and HEL-2258 and HEL-2330 edit the contract skill. All
  three are small; merge main after the release and before the evaluator.

## Planner Notes

- Self-approved: the wording of D1, the reuse of `Unavailable`, no migration.
- Tests that pin today's behaviour change on purpose: `GoogleSheetsReadMessageSpec` "keep a refusal that quotes Google out
  of a run", `GoogleSheetsRefusalSpec` "check again on the next refused read after a check that failed or threw", and
  `GoogleSheetsRefreshSpec` "leave the prior schema intact and answer a curated error when the read fails" (its `502` and
  "500").
- Two token-redaction proofs use a `500` that quotes the reply and would lose their subject: `GoogleSheetsDriverReadSpec`
  (`/broken`) and `GoogleSheetsSourceFlowSpec` "never put the token in a fetch error, even when Google echoes it". Their
  fixture moves to `409`, which still quotes the reply; every `[redacted]` assertion stays as it is.
- Specs that store a grant and check a refused token moments later age the grant with SQL, because a real grant is older:
  `GoogleSheetsRefusalSpec` and `GoogleSheetsSourceFlowSpec` "say to reconnect, quoting nothing, when Google answers 401".
  In "leave a grant that replaced the refused token alone" the RECONNECTED grant is aged before the awaited check, or the
  age rule would hide a missing token comparison.
