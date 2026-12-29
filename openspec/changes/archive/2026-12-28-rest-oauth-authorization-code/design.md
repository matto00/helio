## Context

HEL-595 added `oauth2_client_credentials`: a settings block in `connectors.config`, the client secret as the Connector's encrypted credential,
`OAuthTokenClient` for the token URL, `ClientCredentialsConnectorOps` and `ConnectorSignInWrites` for the address rules, one repeat after a
401 (`RestSignInRepeat`), and the agent handoff through the completion link. HEL-2257 added Twitch: a user-bound state store, a grant per user, a
database lease for refresh, and a callback route on the API that redirects back to the app. Google Sheets has the state store, the same kind of
callback and a grant per user.

What is really the same is shared:

| Part | Shared how |
| --- | --- |
| Token request: guarded client, deadline, reply limits, client authentication | `OAuthTokenClient` gains two grant types |
| Settings validation, address rules, checked writes, 401 repeat, redaction, agent handoff | the HEL-595 classes, generalised over two settings types |
| State and PKCE values, their lifetime, the JDBC write that keeps a verifier out of SQL logs | taken out of `OAuthGrantStateStore` into a small helper that both stores use |
| Who the callback is answering | `AuthDirectives.sessionRedirectIdentity`, as it is |
| Refresh lease | Twitch's algorithm (its D5), written again. In Twitch it is interleaved with hourly validation and keyed by user; pulling it apart would rewrite Twitch, which this ticket excludes |

Twitch and Sheets behaviour does not change and their specs stay unedited.

**Owner's answers** (given by form on 2026-12-28 and relayed by the driver): no feature flag; the return address is
`https://api.helioapp.dev/api/connectors/oauth/callback`, with its setting in both deployment setups; agents can prepare this type through the completion link,
and only the person can sign in.

## Goals / Non-Goals

**Goals:** the acceptance criteria in `ticket.md` and the owner's answers. **Non-Goals:** revoking at the provider, provider presets or discovery, device or
implicit flows, clients without a secret, refactoring Twitch or Sheets.

## Decisions

### D1. The auth type and its settings
Wire value `oauth2_authorization_code`, a type of its own for HEL-595 D1's reason. An old instance reads the unknown type as "no auth header" and
sends no secret. The block, stored as `config.authorizationCode`:

    { "authorizationUrl", "tokenUrl", "clientId", "scope"?, "clientAuth": "basic" | "body" }

Everything but `authorizationUrl` follows HEL-595 D1's rules, through the same field validators (unknown keys are a `400` naming the key). The
client secret is the request's `credential` and is required.

`authorizationUrl`: absolute `https`, a printable origin, no user-info, no fragment, at most 2,048 characters. The browser goes there, not the
server, so there is no egress check. A query is allowed and kept (RFC 6749 section 3.1), because providers need fixed extras there, such as Google's
`access_type=offline` or Auth0's `audience`. A parameter Helio sets itself, or one that could replace the request, is a `400` in any letter case:
`response_type`, `client_id`, `redirect_uri`, `scope`, `state`, `code_challenge`, `code_challenge_method`, `response_mode`, `request`, `request_uri`. Names are
compared after percent-decoding, so `redirect%5Furi` is refused too. The query is split on `;` as well as `&`, since some servers read `;` as a
separator.

### D2. The redirect address and its setting
One address for every Connector: `HELIO_API_URL` + `/api/connectors/oauth/callback`. In production that is
`https://api.helioapp.dev/api/connectors/oauth/callback`.

`HELIO_API_URL` is a new optional setting: the public origin of the API, the counterpart of `HELIO_APP_URL`, parsed by the same rules (an absolute `https` origin;
`http` for localhost only; no path, query or user info). A general origin was chosen over another `..._REDIRECT_URI` because the path then stands in one place, the
code, and cannot be mistyped in a deploy file, and the next provider sign-in needs no new setting. `GOOGLE_SHEETS_REDIRECT_URI` and `TWITCH_REDIRECT_URI` stay as they are.
Nothing is derived from a request, so a forged `Host` changes nothing.

It is an address, not a secret. This change adds `HELIO_API_URL=https://api.helioapp.dev` to `.github/workflows/cd-backend.yml` (the `--update-env-vars` list) and
`infra/deploy-backend.sh` (`--set-env-vars`, which replaces the whole list), so the first release works with no manual step. No workflow permission changes. It is
documented in the helio-env-vars skill.

**When it or `HELIO_APP_URL` is missing** (a local or self-hosted server) the backend starts as before, with one WARN naming the setting. Creating the type, preparing it for an agent, start and the
callback answer `503 SIGN_IN_UNAVAILABLE`. The form still lists the choice; choosing it shows "Signing in to a provider is not set up on this server. The server needs
HELIO_API_URL and HELIO_APP_URL." instead of the fields, and Create is off. A sign-in made earlier keeps working for reads.

`GET /api/connectors/oauth/redirect-address` answers the address, and the forms show it with a copy button. It is public knowledge, so a personal access token may read it.

### D3. Storage (V177, additive)
`connector_oauth_states`: `state` (primary key), `user_id` and `connector_id` (both cascade), `bound_to`, `code_verifier`, `expires_at`.

`connector_oauth_grants`, one row per Connector: `connector_id` (primary key, cascade), `user_id` (cascade), `bound_to`, `generation` (a UUID, new with
every stored token), `refresh_credential_id` and `access_credential_id` (nullable, to `connector_credentials`, `ON DELETE SET NULL`), `renew_at`,
`expires_at` (both null when the provider names no lifetime), `refresh_lease_id`, `refresh_lease_until`, `refused_at`, `refusal_renewed_at`, `signed_in_at`,
`created_at`, `updated_at`.

Both tables ENABLE and FORCE row-level security with an owner policy (USING and WITH CHECK), get indexes on their foreign keys, and grant `SELECT,
INSERT, UPDATE, DELETE` to `helio_privileged` explicitly. The migration creates no type and changes no existing table, so the old version runs beside it.
Tokens exist only as envelope-encrypted `connector_credentials` rows, named `connector-oauth:refresh` and `connector-oauth:access`. Nothing here runs on
the privileged pool: a run uses the Connector owner's context.

**`bound_to`** is the SHA-256 of the authorization URL, token URL, client id, scope and base-URL origin, each length-prefixed. It is the one mechanism that
ties a sign-in to the addresses it was made for. Every use of a state or a grant compares it with the value computed from the Connector row in hand:

- A callback after the settings changed finds no usable state: `invalid_state`.
- A read whose Connector row does not match the grant sends nothing and reads the Connector row once more. If that row differs from the one in hand (settings or base URL), a re-key
  happened meanwhile: "This connector changed while it was being read; try again". If it is the same, the grant was made for other settings (an old instance moved the Connector during a deploy):
  "sign in again", and the Connector shows `needs_sign_in`.

### D4. Signing in
| Route | Who | What |
| --- | --- | --- |
| `POST /api/connectors/:id/oauth/start` | the owner's session | `{authorizationUrl}` |
| `GET /api/connectors/oauth/callback` | the browser, with the session cookie | redirects to `HELIO_APP_URL` + `/connectors?signIn=<status>` |
| `DELETE /api/connectors/:id/oauth` | the owner, by session or access token, as for Twitch and as for deleting the Connector | removes the grant and any open state, `204` |

A sign-in whose state is already spent when the owner disconnects still completes and shows as signed in: it is the owner's own consent of that moment, and they can disconnect again.

Start refuses a personal access token with `403 SESSION_REQUIRED`. The callback reads the session cookie only and ignores an `Authorization` header. So no agent can start or finish a
sign-in. Someone else's Connector is a `404`, another auth type or a pending Connector a `400`. The literal `oauth` routes are matched before `:id`.

Start writes a state for this user, this Connector and its `bound_to`, valid 5 minutes and single use, and builds the authorization URL: the stored URL with its
query kept, plus `response_type=code`, `client_id`, `redirect_uri`, `scope` when set, `state`, and PKCE S256.

**The callback** is mounted in the public tree on its exact path, as Twitch's is, with `sessionRedirectIdentity`. The app is on helioapp.dev and the callback on api.helioapp.dev. The session cookie
belongs to the API's host (host-only, `Secure`, `SameSite=None` in production; `Lax` locally), and the provider's redirect is a top-level `GET`, so the browser sends it. That is how the callback
knows the signed-in browser, exactly as with Twitch. No cookie or a dead one gives `signed_out`, a failed lookup `unavailable`; both without touching the state.

It then spends the state, in one `DELETE ... RETURNING` that also names the user and checks the expiry. Only after that does it load the Connector as its owner, compare `bound_to` and look at
`error`. `access_denied` gives `access_denied`; any other error, or no code, gives `exchange_failed`. The provider's error text is neither shown nor logged. Then it exchanges the code (D5) and stores
the grant: it locks the Connector row, computes `bound_to` again (a mismatch drops the new tokens: `invalid_state`), replaces any earlier grant and deletes its credentials, in one transaction.

Statuses: `signed_in`, `invalid_state`, `access_denied`, `client_refused` (the token URL refused the client id or secret), `exchange_failed`, `storage_unavailable`, `unavailable`, `signed_out`. The Connectors page
removes the parameter and shows a fixed text for a known status and one general text for any other value. `unavailable` also covers a token URL
that is unavailable during the exchange (429, 5xx, timeout, no connection).

**No leak from the callback.** The answer is a `302` with `Cache-Control: no-store` and `Referrer-Policy: no-referrer`, so the address with the code renders no page, sends no referrer and stays out of the history. The
application's own log lines mask every query value (`LogSafeUri`). A code is spent at once, and is useless without the client secret and the verifier.

**Attacks**

| Attack | Answer |
| --- | --- |
| Stolen, foreign, expired or reused state | the state row belongs to one user, lives 5 minutes and is deleted by its first use; a foreign one matches nothing and is left as it was |
| Login fixation: a consent finished in another user's session, in either direction | the state must belong to the user of the browser's own session cookie. A victim who follows an attacker's link has the attacker's state, which is not theirs; an attacker cannot name a victim's state. PKCE's verifier exists only in that row |
| Mixing up two Connectors' providers | the state names the Connector, so the code goes only to that Connector's token URL. A Connector whose authorization URL is another provider's could receive that provider's code; it is useless without that client's secret, so a secret is required, and the page names every origin before the browser leaves |
| An authorization URL that is not https | refused at write, and checked again by start and by the browser code before it navigates |
| A redirect address from the `Host` header | D2 |
| An open redirect from the callback | the target is `HELIO_APP_URL` and a constant path; the only variable is a status from the fixed list |
| The token URL reaches an internal address | `PinnedExchange` with the egress guard, a pinned address, and redirects never followed |
| A huge, slow or malformed token reply | 64 KB, 8 s for the whole call, strict parsing |
| Provider text shown to the user | only fixed texts and status codes |
| An agent sends the person's secret somewhere | D9 |

### D5. The token request
`OAuthTokenClient` gains `exchange` (code, verifier, redirect address) and `refresh`; both send the client authentication HEL-595 has. The existing
`fetch` and its spec do not change. A usable reply is HEL-595 D2's, plus an optional `refresh_token` under the same rules as the access token. `expires_in` that is
missing, unreadable or not positive means **no known lifetime** here, unlike HEL-595's five minutes: several providers issue tokens that do not expire and say
nothing. A lifetime is not capped at 24 hours here; it is capped at 3,650 days (ten years), so that the arithmetic and the database's interval
cannot overflow.

Outcomes of a refresh:

| Reply | Result |
| --- | --- |
| usable | new tokens stored; a reply without `refresh_token` keeps the old one |
| `error` = `invalid_grant` (any 4xx, or in a 2xx body), or `bad_refresh_token` (GitHub's name for it) | the sign-in is gone, only where the generation is still the one sent: both credentials deleted, "sign in again" |
| `invalid_client`, or 401 with no known code | the grant is kept; `OAuthTokenMessages.Refused` |
| `invalid_scope` | the grant is kept; `ScopeRefused` |
| `unauthorized_client`, `unsupported_grant_type` | the grant is kept; a new text (D7), because HEL-595's names the client credentials grant |
| any other 4xx | the grant is kept; the `status` text |
| 429, 5xx, timeout, no connection, unusable reply | the grant is kept; "unavailable" or "could not use" |

A wrong client secret can therefore never destroy a sign-in.

### D6. Reading and renewing
A new seam `AuthorizationCodeTokenSource`, implemented in `services/oauth`, used by `RestConnectorResolver.credentialFor`, the one place every read passes
through (create, preview, sample, refresh, infer, test, dry run, manual, scheduled and automatic runs). The token used is always the **Connector owner's**. A
shared pipeline or dashboard therefore reads with the owner's sign-in, as every other Connector credential does.

Tokens are read from the database for each read and kept in no cache. Every time rule is judged by the database clock:

- `renew_at` = expiry minus min(longest read (180 s), half the lifetime), so a token that starts a read outlives it.
- Before `renew_at`, or with no known lifetime: use the token.
- After it, with a refresh token: renew. Without one: use the token until `expires_at`, then "sign in again".

**One renewal at a time.** Twitch's lease: claim it for 30 s in one short statement where `generation` is the one just read and no live lease exists; call the
token URL holding no connection (8 s, at most 5 s of teardown); store both tokens as new rows, a new `generation`, and clear the lease, only where the
generation is still the one it started from; retry a failed store twice with the same prepared rows. Others poll every 250 ms, up to 10 s from their
start (a direct request has 20 s in all). They use the new token when the generation changes, fail as "unavailable" when the lease they saw is cleared without one, and follow another live
lease. A renewal that was sent always runs on to its store. If the grant was removed or replaced meanwhile, the new tokens are dropped.

**A lost reply.** If the provider's answer is lost, or the process dies before the store, the old refresh token is still stored. The next read sends it once
more. If the provider had not used it up, that works. If it had, the answer is `invalid_grant` and the Connector asks to sign in again; no read calls the
provider after that. It never loops.

**401 from the API.** `RestSignInRepeat` repeats a read once when the refused token was not obtained by that read. For this type `fromCache` is true for a token read as stored, and false
for one this read renewed or waited for. Reporting the refusal is awaited and answers whether a repeat can help. In order:

0. The grant is gone or has ended meanwhile: write nothing, do not repeat; the read ends with the "not signed in" or "sign-in lost" text.
1. The token was renewed or waited for by this read, or this is the refusal of the repeat: keep it, set `refused_at`, do not repeat.
2. The grant has another generation than the token sent: someone renewed it already. Nothing is written; repeat with the current token.
3. Same generation, there is a refresh token, and the access token is already past `renew_at`: its renewal is due or running, for example because another read of the same run was refused a moment ago. Nothing is written; repeat, which joins that renewal as any waiter does.
4. Same generation, there is a refresh token, and no 401 caused a renewal of this grant in the last 10 minutes (`refusal_renewed_at`): expire the access token (`renew_at` and `expires_at` = now), set
   `refusal_renewed_at`, and repeat, which renews it.
5. Otherwise: keep the token, set `refused_at`, do not repeat.

The 10 minutes limit a new renewal caused by a 401. They never forbid a repeat with a newer token, or with one that is about to come. Each write (case 4's, setting `refused_at`, clearing it) is one statement that applies only where the generation is still the one
this read sent, and case 4's statement repeats its own conditions, so of two reads refused together one expires the token and the other finds case 2 or 3. A late `refused_at` can therefore never land on a newer token.

So a source whose endpoint always answers 401 costs at most one renewal in 10 minutes for the whole Connector, never expires a token that was just renewed, and leaves the other sources' token in
place. A read that ends on a refusal has the fixed text of D7, not the API's body.

`refused_at` says that the API's last answer about this token was a refusal. A read that succeeds with a token whose grant had it set clears it (one update, only then); a new token clears it too.

The access token goes only to the origin of the base URL: redirects are never followed and paging refuses another origin, as for every credential. A request
carries the access token, refresh token, client secret and Basic value for redaction, as HEL-595's does.

### D7. Messages
New fixed texts in `OAuthTokenMessages`, so `isMessage` covers them and `SourceReadLimits` needs no edit:

- not signed in: "This connector is not signed in. Its owner can sign in on the Connectors page"
- sign-in lost: "This connector's sign-in was revoked or has expired. Its owner can sign in again on the Connectors page"
- refused by the API: "The API refused this connector's sign-in (HTTP 401). If it keeps happening, its owner can sign in again on the Connectors page"
- client not allowed: "The token URL does not allow this client to sign people in: check the client's settings with the provider, or sign in again"
- changed while being read (D3)

All of them are `422` on a direct request, and appear as they are in a create's `fetchError`, a connection test, a preview, a dry run and every kind of run.
Only "unavailable" is `503`. "Its owner" keeps the text true for an editor of a shared pipeline. HEL-595's own texts do not change.

### D8. Changing the Connector
HEL-595 D5's rules hold for this type as they are, with the authorization URL as a third address:

- `PATCH` refuses a changed block or base-URL origin (`400`). Name, headers and a path on the same origin are ordinary edits.
- `PUT /:id/credential` takes the secret with the new settings (`authorizationCode`) and `expectedTokenUrl`, as `clientCredentials` does for HEL-595, on the
  locked row, `409` on a race.
- A personal access token cannot move any of the three addresses to another origin (`403`). It can still replace the secret for the addresses as they are.
- In the re-key's transaction every open state is deleted and, when `bound_to` changes, the grant and both token rows. When only the secret or `clientAuth` changes, the
  sign-in is kept, because the provider ties a refresh token to the client, not to its secret.
- The auth type changes only to `none`, which deletes secret, settings, states, grant and token rows. No type changes into this one.
- A pending Connector cannot change its addresses, block or type.
- Deleting the Connector locks the Connector row, then the grant row, reads the token ids from it and deletes the token rows, in its transaction, so a renewal that stores at that moment leaves nothing
  behind. Deleting the user cascades.

### D9. The agent path
An agent (a personal access token, or the MCP `create_connector` tool, which uses one) can prepare such a Connector. It gives the public parts only.

1. `POST /api/connectors/pending` accepts the `authorizationCode` block, kept raw until the validator has run, so an unknown key is a `400` naming it, inside the block or beside it. The block, both server-side addresses' egress and
   the three printable origins are checked as at create. A re-mint matches on the whole shape, so another address is another pending Connector.
2. The person opens the completion link. The agent chose where their client secret will go, so before the field the page shows labelled rows, in this order: "You sign in at" (authorization URL's origin), "Client secret goes to" (token URL's origin),
   "Access token goes to" (base URL's origin), then the redirect address to register with a copy button, and last, apart and in monospace, the client ID, the one text the agent chose freely (HEL-595 D7's rule). The three address rows are the field's description for screen readers.
   When any of the three origins or the redirect address is missing (a server that lost its setting) the page offers no field.
3. The lookup answers `authorizationDestination` and `redirectAddress` for this type, beside `destination`, `clientId` and `apiDestination`.
4. Submitting the secret completes the Connector but does not sign in: the person may be signed out or not be the owner. The page then says "Client secret saved. To finish, the connector's owner signs in on the Connectors page in Helio", with a link.
   It never says "ready to use" for this type.
5. The owner signs in as in D4. The section there shows the same three origins again before the browser leaves.

| The agent tries | Answer |
| --- | --- |
| to pass the secret | no parameter takes it; MCP's strict object and denylist, and the route's unknown-key rule, refuse it |
| to start, or finish, a sign-in | `403` on start; the callback reads only a session cookie |
| to change an address between the link and the submit | refused on a pending Connector (D8) |
| to change an address after completion | `403`; the owner needs the secret again, and the sign-in ends |
| to disconnect | allowed, as deleting the Connector is; it ends access and never gives any |
| to read the state, code, verifier, secret or a token | no response holds one, except start's URL, which only a session gets |

What stays with the person: a page can show the token URL's origin but cannot say whether it is honest. That is the same trust HEL-595's link asks for.

The MCP tool takes `authorizationCode` as a strict object without a secret field, refuses it with any other `authType`, and its result says that after the secret the owner still has to sign in.

### D10. What a response shows
`ConnectorMeta` gains `signIn`, present for this type only: `{state: "signed_in" | "needs_sign_in", reason?: "not_signed_in" | "ended" | "refused", signedInAt?}`. `needs_sign_in` means no usable grant (never made, revoked, expired without a
refresh token, bound to other settings) or a set `refused_at` (`refused`). `ended` wins over `refused` when both apply. A refused token is still tried by later reads, and a success brings the state back. The connector list reads all grants in one query.

`ConnectorSummary` (the in-app assistant's workspace context) and MCP's connector entries, which `helio-mcp` builds from `GET /api/connectors`, gain `needsSignIn: boolean`, so an agent does not take the Connector for a usable one. No response carries a token, the state, the
verifier or the secret; start's answer alone carries the state, inside the URL.

### D11. Frontend
- `ConnectorCredentialField` offers "OAuth 2.0 sign-in" with Authorization URL, Token URL, Client ID, Client secret, Scope and the sending method, reusing
  `ClientCredentialsInputs`, and shows the redirect address read-only with a copy button and "Register this address with your provider". The hint on the
  authorization URL says that extra parameters a provider asks for can go in the address. D2 says what it shows on a server without the setting.
- Creating it on the Connectors page opens its edit dialog, where the sign-in section is. After a create inside a source form or the chat the toast says to sign in on the Connectors page.
- The section reuses `OAuthGrantPanel` and `useOAuthGrant`. It names the three origins on labelled rows, shared with the completion page. By state: not signed in (Sign in), ended (what happened, Sign in again), refused ("The API refused this sign-in the last time it was used", Sign in again,
  Disconnect), signed in (since when, Sign in again, Disconnect). Disconnect says that access can also be withdrawn at the provider.
- The "Change sign-in settings" dialog says that saving another address, client id or scope ends the sign-in.
- `ConnectorRow` labels the type "OAuth sign-in" and shows a "Sign in needed" chip for `needs_sign_in`, whatever the reason.
- The browser goes only to an `https:` URL. Nothing is kept in browser storage for the round trip.
- DESIGN.md tokens and shared components; light and dark; 1280 and 390 px; checked in the running app.

### D12. No feature flag
The owner's answer. The type is available with the release, as HEL-595's is.

## As built

- `ClientCredentialsConnectorOps` is now `SignInConnectorOps`, and `ClientCredentialsDestinations` is now `SignInDestinations`: each serves both types.
- `503 SIGN_IN_UNAVAILABLE` is an `AuthRefusal` of a new kind, `NotSetUp`.
- `infra/deploy-backend.sh` sets `HELIO_API_URL` through a variable with a default, as it does `HELIO_APP_URL`.
- The scheduled-run test submits through `pipelineRunService` with the trigger `scheduled`, not through the scheduler's tick.
- `OAuthGrantPanel` gained four optional wording fields: `reconnectLabel`, `keepConnectedText`, `unavailableText` and
  `disconnectWhenUnavailable`. Twitch and Google Sheets set none of them.

## Risks / Trade-offs

- A lost refresh reply costs a sign-in at providers with single-use refresh tokens.
- A holder that stalls for more than 30 s lets a second renewal start; the generation check still leaves one winner.
- Some providers name a dead refresh token with a code of their own. The sign-in is then kept, reads fail with the client text or the status text, and signing in again fixes it.
- A token refused twice within 10 minutes is not renewed again in that time (D6).
- Disconnect does not revoke at the provider, because no revocation address is known. The UI says so.
- 5 minutes for the consent is the existing limit. A slower consent ends in "expired or not recognised", and the user tries again.
- During a deploy, or after a rollback, an old instance does not know the block. Its owner, or a token of theirs, could change the token URL there without the secret; `bound_to` ends the sign-in, but the next sign-in would send the stored secret to the new URL. It
  could also delete the Connector and leave its two encrypted token rows. Both need a Connector made on a new instance minutes before, and an instance about to stop.
- The token exchange cannot run against a loopback fake in the running app, because the egress guard blocks it. Backend specs prove it over real sockets with
  injected resolvers; the app check covers forms, states and texts.
- `scripts/e2e-backend.sh` blanks `HELIO_APP_URL`, so the e2e backend shows the "not set up" case.
- HEL-2266 edits `RestConnectorResolver` and `RestRequestComposer`; edits there stay small and main is merged before the final gate.

## Migration Plan

V177, re-checked on origin/main right before the merge. The two deploy files carry the new setting, so the release needs no manual step. Rollback: an old binary sends no auth header for the type; drop both tables and delete the
`connector-oauth:*` credential rows.
