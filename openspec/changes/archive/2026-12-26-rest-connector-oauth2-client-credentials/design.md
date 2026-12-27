## Context

A REST Connector's non-secret auth shape is `connectors.config` (`ConnectorAuthShape`); its secret is one encrypted `connector_credentials` row.
`RestConnectorResolver.credentialFor` turns the two into the value `RestRequestComposer` sends. `oauth2` there means "the owner's Google Sheets
grant, no stored secret": `ConnectorCredentialUse.namesSecretFreeKind` deletes a bound secret when a PATCH names it, `GoogleSheetsRequestGuard`
refuses it for any other provider, and rotation and pending creation refuse it.

## Goals / Non-Goals

**Goals:** the acceptance criteria in `ticket.md`. **Non-Goals:** its "Out of scope" list.

## Decisions

### D1. A separate auth type
Wire value `oauth2_client_credentials` (`ConnectorAuthType.OAuth2ClientCredentials`). It holds a secret, so it must not inherit `oauth2`'s
secret-free rules. During a rolling deploy an old instance reads the unknown type as "no auth header", so it sends no secret.
Rejected: `oauth2` plus a grant field. Every existing `== "oauth2"` check would have to be found and split, and a missed one deletes a secret.

The settings are one block, and `config` for this type accepts only `authType`, `clientCredentials`, `defaultHeaders`, `brand`, `implicit`:

    "clientCredentials": { "tokenUrl": "...", "clientId": "...", "scope": "...", "clientAuth": "basic" | "body" }

Any other key, at either level, is a `400` that names the key and never its value, so a secret pasted under `clientSecret` is refused instead of
stored in the clear and echoed. `config` with a `clientCredentials` block and any other, absent or non-string `authType` is a `400` too.

- `tokenUrl`: absolute `https`, a host, no user-info, no query, no fragment, at most 2,048 characters; then the same egress check as `baseUrl`
  (`checkCreateTimeEgress`). It may be on another host than the API; that is normal for OAuth.
- `clientId`: 1 to 512 printable ASCII characters. `scope`: optional, trimmed, at most 2,048 characters, only the characters RFC 6749 section 3.3
  allows, separated by single spaces.
- `clientAuth`: default `basic`, the form RFC 6749 section 2.3.1 requires servers to support. `body` is for providers that only read the form fields.
- `baseUrl` must be `https` for this type, because every request to it carries an access token.
- Only kind `rest_api`. The client secret is the request's existing `credential` field and is required.

One pure validator (`ClientCredentialsRules`) is used by create, by the pending path (D7) and by re-keying (D5). Its only seam is the set of allowed URL
schemes, `Set("https")` in production, so that specs can point at a loopback fake.

### D2. Fetching a token
`OAuthTokenClient` (`services/oauth`) sends one `POST`, form-encoded: `grant_type=client_credentials`, `scope` when set. `basic` sends
`Authorization: Basic base64(formEncode(id) ":" formEncode(secret))` (RFC 6749 section 2.3.1 encodes both first); `body` sends `client_id` and
`client_secret` as fields and no such header.

It goes through `PinnedExchange.resolve` and `PinnedExchange.apply`: egress guard, pinned address, one deadline for lookup, connect, headers and body,
redirects never followed (a 3xx is a failure). The scheme is checked again here. The reply body is capped at 64 KB. The whole call has 8 s, and
the caller is answered at 8 s by a race even when the exchange takes its teardown bound longer. The Connector's default headers are not sent.

A usable reply is a 2xx JSON object with a non-empty string `access_token` of 1 to 16,384 characters valid in a header (visible ASCII), and `token_type` equal to
`bearer` ignoring case, or absent (some providers omit it). `expires_in` may be a number or a numeric string. When it is missing, not
positive or unreadable, the token is taken to live **5 minutes**; this is documented for API clients, in the helio-api-contract skill and the description of `clientCredentials` in
`schemas/sources/create-pending-connector-request.schema.json`, not in the form. A value over 24 hours counts as 24 hours.

### D3. Token cache
`ClientCredentialsTokens` keeps tokens in memory, one instance per process, wired in `Main`. Nothing is written to the database or to disk. Two instances each fetch their
own token, which the grant allows.

- One entry per Connector id, holding a version: the credential row id plus the settings block. The credential row id changes on every rotation
  (`ConnectorRepository.rotateCredential` inserts a new row), so an entry of another version is never used and is replaced.
- Single flight: concurrent reads of one Connector and version share one fetch, the failure included. A failed fetch leaves no entry, so the next read asks again.
- A fetch's result completes only the entry it was started for, and so only that entry's waiters. Versions are not ordered: a read that loaded the row before a re-key may replace the entry, but its old credential row is
  gone, so its fetch fails, leaves no entry, and the next read asks again.
- A token is reused until `margin` before its expiry, where `margin` = min(longest read, half its life). "Longest read" is a constant that must be at least the longest a
  single read can run (`RestPagination.TotalTimeout`, and the unpaged read's `requestTimeout` plus the greatest retry wait allowance); a spec
  compares it with those constants. So a token that is fresh when a read starts stays valid through its last page when its life is at least twice the longest read. A
  shorter-lived token can expire during a long paged read; that read fails with the API's 401 (D4 does not repeat after a completed page) and the next one starts with a new token.
  Life is counted from before the request was sent.
- At most 1,000 entries. When full, expired entries go first, then the least recently used.
- The secret is decrypted only when a fetch is needed, by passing the cache a function that decrypts the credential row the Connector named.

**Amendment (made during execution).** An API error can echo the client secret as well as the token, and a hash cannot be used to redact text. So a cache entry also holds the strings to redact: the secret and the value of the Basic header.
No list of spellings is kept, because servers escape and encode in open-ended ways. The text is decoded instead, and then searched literally (`RedactionMatcher`). A view is the text's UTF-8 bytes, each with the source characters it came
from. The first view is the text; three decoders make further ones (JSON unescape; percent-decode with `+` as a space; percent-decode with `+` kept), to a depth of two, so at most 13 views, a decoding that changes nothing being skipped. An
invalid escape stays literal, and one cut off at the very end of the text yields no byte. So do replacement characters at the very end of the text, which is what the 4 KiB body read leaves of a raw character it cut in half. Each protected value, the token included, is searched in every view with Knuth-Morris-Pratt: every occurrence counts, and a prefix of 8 bytes or more
that a view ends with is taken for a value cut off there. Overlapping source ranges become one `[redacted]`; with none, the text is returned as it was. The work is linear in the text and in each value (plus sorting the found ranges), so no
reading limit or step budget is needed. A connection test's message and log excerpt use the same search.

Covered: each value as it is, JSON-escaped (any of its forms, surrogate pairs included), percent- or form-encoded, and any one of these inside another. Not covered: three or more layers; HTML entities; base64 of anything but the Basic
header's own value; and a mix, character by character, of two encodings that no layering of them produces.

The strings live exactly as long as the entry: the same bound, the same eviction and the same removal on refusal. A timer removes the entry at the token's expiry, read or not (the timer holds the Connector
id only). The instance that handles a rotation, a change to `none` or a delete removes the entry as soon as the write has committed, and a fetch then in progress answers its waiting reads and is not cached. Another instance keeps
its entry until its next read of the Connector replaces it, or until the expiry (at most 24 hours). They are used for redaction only, never to fetch a token: a fetch always decrypts the stored row. A request in flight carries them as an in-memory attribute that prints `<redacted>`.

The classes that hold a secret, a token or a request body print `<redacted>` from `toString`.

### D4. Reading with it
A new domain seam next to `ConnectorTokenSource` (whose key is an owner and a provider, not a Connector):

    trait ClientCredentialsTokenSource {
      def token(connector: Connector, settings: ClientCredentialsSettings, secret: () => Future[Either[String, String]]): Future[Either[String, IssuedToken]]
      def refused(connector: Connector, token: IssuedToken): Unit
    }

`RestConnectorResolver.credentialFor` uses it for this type, for the owned, internal, and already-resolved paths, so create, preview, refresh, infer, test, dry run, runs and
schedules are covered by the one place they all pass through. A missing or malformed block in a stored row fails the read with a fixed message. `IssuedToken` says whether
this call fetched it or joined a fetch that was in progress (both count as new for the 401 rule), or found it in the cache. The composer sends the token as it sends a bearer one, and attaches `RestTokenRedaction`, so an API error that echoes the token is scrubbed.

**401.** A request of this type carries an in-memory request attribute (like `RestTokenRedaction`) that the issuer marks when the API answers 401, on a fetch and on a connection test. No
error text is parsed. After a 401 the driver calls `refused`, which drops the entry only if it still holds that token. If that token came from the cache, no page has completed yet, and the
read has time left, the read is repeated once with a new token. A token fetched by this same read is not retried: a new one would be refused too. A 401 is a refusal
before the request was acted on, so repeating a `POST` source is safe. The repeat stays inside the read's existing deadline, and every other status is unchanged.

**Connection test.** Its 15 s limit exists to stay under the server's 20 s request limit. For this type the token fetch counts against the 15 s, and so does the repeat.

### D5. The secret goes only where its owner sent it
The secret is sent to the token URL, and the access token to the base URL. So:

- `PATCH /api/connectors/:id` on such a Connector, pending ones included, is refused (`400`, saying which operation to use) when it changes the `clientCredentials` block or the **origin** of
  `baseUrl` (scheme, host, effective port). A path change on the same origin, a name and default headers stay ordinary edits. The block a PATCH sends must equal the stored one after
  normalisation; a PATCH whose config leaves it out keeps the stored one, as `brand` does.
- `PUT /api/connectors/:id/credential` accepts, for this type only, optional `baseUrl` and `clientCredentials` beside `credential`. Both are validated as at create. The new secret, base URL and config are
  written and the old credential row deleted in one transaction, on the locked row, so no reader can pair an old secret with a new address. For any other type those two fields are a `400`.
- The auth type of a completed Connector can change from this type to `none` only (HEL-2228 then deletes the secret in the same transaction). Every other change into or out of it is a `400`: otherwise a stored
  secret would be sent somewhere, or in a form, its owner did not choose. A **pending** one cannot change its auth type at all, `none` included: its completion link is live, and the secret a person
  submits there must land on the settings the page showed them. To drop a pending Connector, delete it.
- When the stored type is this one, a `config` in a PATCH must name `authType` as a string. An absent or non-string `authType` is a `400`, pending or not: it is never read as `none` and never as "keep". Only the exact string `none` is the
  change to `none`; it also drops the stored `clientCredentials` block, and a `clientCredentials` block sent with it is a `400` (D1). A PATCH with no `config` leaves the type alone.
- A read pairs the settings and the credential id of one `connectors` row. After a concurrent re-key the old credential row is gone, so such a read fails; it can never mix versions.

The origin comparison is one small pure object, `SecretDestination.sameOrigin(stored, next)`, with no reference to this auth type. An address it cannot parse is never the same origin.

The check and the write must agree under concurrency: the PATCH write re-checks origin, block, auth type and pendingness on the locked row, in the same transaction, whenever the stored or the new type is this one. Rotation does the same for a Connector of this type: a new secret is bound only if the locked row's type, block and base URL are
still those it was validated with, also when only `credential` was sent. "Differs" means these compared fields only, never the name, the headers or `updated_at`. A re-key builds the new config from the locked row and replaces only the block, so a
header edit made meanwhile is kept. A change to `none` may move the base URL to another origin in the same PATCH, because the secret is deleted with it. If the locked row differs from the row the
request was checked against, nothing is written and the answer is `409`, "This connector changed while you were editing it: reload and try again".

**Merged with HEL-2274 (2026-12-26).** That change owns `SecretDestination` and the address rules of every Connector with a credential; this type follows them for BOTH of its addresses, the API's (base URL) and the token URL's.

- A rotation must say which addresses the secret is for. For the base URL: `baseUrl` or `expectedBaseUrl`, as for every Connector. For the token URL: `clientCredentials` or `expectedTokenUrl`, a new optional field accepted for this type only
  (`400` for any other). A rotation that names neither of a pair is a `400`. An expected address that is no longer the stored one is a `409` and writes nothing. This replaces "optional" above, and "for any other type those two fields are a `400`" now holds
  for `clientCredentials` and `expectedTokenUrl` only.
- A personal access token cannot move either address to another origin, by PATCH or by rotation (`403`). It can still replace the secret for the addresses as they are.
- The sign-in dialog sends the two addresses it showed as the expected ones.
- The completion lookup's `destination` is the token URL's origin for this type, and `apiDestination` (this type only) is the base URL's. The page names both, because the first gets the secret and the second gets the access token.

**Dropping a cached secret at once.** The instance that handles a rotation, a change to `none` or a delete removes the Connector's cache entry as soon as the write has committed (D3's amendment said the next read does it). Other instances
still keep theirs until their next read of the Connector or the token's expiry, 24 hours at most.

### D6. Errors
`OAuthTokenMessages` (in `domain/connectors`, as `MultiObjectMessages` is, because `SourceReadLimits` calls it) owns the texts, all fixed:

| Cause | Message |
| --- | --- |
| `invalid_client`, or 401 with no known code | Sign-in to the API's token URL was refused: check the client ID, the client secret and how they are sent |
| `invalid_scope` | The token URL refused the requested scope |
| `unauthorized_client`, `unsupported_grant_type` | The token URL does not allow the client credentials grant for this client |
| any other 3xx or 4xx | The token URL answered HTTP <status>: check the token URL and the sign-in settings |
| reply not usable | The token URL sent an answer Helio could not use |
| 429, 5xx, timeout, no connection | The token URL is unavailable right now; try again shortly |
| egress refusal | The token URL points to an address Helio does not connect to |
| incomplete stored block | This connector's OAuth settings are incomplete: edit the connector |

The `error` field is only compared with the RFC 6749 section 5.2 codes. No text from the reply is ever shown or logged: a token endpoint can echo the secret. A log line has the Connector id, the token
host, and a status or an exception class.

Outbound replies are never quoted in the log. Every outbound Pekko connection is built with the HTTP library's illegal-header warnings off, for every
header (`OutboundClientSettings`); headers are parsed as with the defaults, and the server's own request parsing keeps its own settings. A failed
request's line holds the class names of the exception and its causes, with no message and no throwable, and the library's own line for a reply it
cannot read is filtered out (`UnreadableReplyFilter`, on both appenders). The connection test's line names the body's kind with a word from a fixed set; its excerpt of a refusing reply's body, redacted, is the
one part of a reply that is logged.

A run keeps a driver's text only when `SourceReadLimits.isLimitError` knows it, and otherwise says "Pipeline execution failed". So `isLimitError` calls `OAuthTokenMessages.isMessage` (the status
text by its fixed prefix), and `isBusyError` calls `isUnavailable`. The existing mapping then gives `422` for what the user must fix and `503` with `Retry-After` for "unavailable" on preview, refresh, sample
and dry run; source create answers `201` with `fetchError`; the connection test answers `ok: false` with the text. `SourceReadLimits.scala` is at 397 lines and must not grow past 400.

### D7. Agents and the completion page
`POST /api/connectors/pending` and the MCP `create_connector` tool accept the `clientCredentials` block, never a secret. The request keeps the block as raw JSON until the validator has run, so an unknown key inside it is a `400` and is not dropped silently; an unknown key beside it is a `400` for this type too. A re-mint matches on the whole shape, so another token URL is another pending Connector.
For this type the completion lookup's `destination` is the token URL's origin and `apiDestination` the base URL's, both from `SecretDestination.printableOrigin`, and it also returns the client id. The page labels the field "Client secret" and shows, before the submit, three
labelled rows in this order: "Client secret goes to" <destination>, "Access token goes to" <apiDestination>, "Client ID" <id>. The person typing the secret chose none of them. Both address rows are shown also when the two origins are equal.
The two address rows, and only they, are the field's description for screen readers: a description is heard as one run of text, in which nothing would mark the client ID as chosen text. The client ID row is read as its own labelled row.
The rows are a description list, never a sentence: whoever prepared the Connector chose the client ID (up to 512 printable characters), so it stands last, in monospace, visibly apart from Helio's own words, and at most two lines of it are shown, with the whole value on request.
No other text they chose is on the page.
A pending Connector of this type is created only when both addresses have a printable origin (`400` otherwise), and the page offers no field to submit when the lookup lacks one, so a secret is never asked for without both addresses. Between the lookup and the submit it cannot change: D5 refuses a change of the block, of the base-URL origin and of the auth type on a pending Connector, on the locked row.
The MCP tool's zod schema takes the block as a strict object; its denylist stays. Its result is the completion URL, as for a bearer Connector.

### D8. Frontend
- `ConnectorCredentialField` gets the option "OAuth 2.0 client credentials" with Token URL, Client ID, Client secret (password field), Scope (optional) and "Send client ID and secret as" (Basic header / Request body). It is
  used by the create modal and the inline setup, which share one function that builds `config`. The `rest_api` brand lists the type, in the registry, the fallback list and the shared fixture.
- The edit modal shows the base URL as today and the sign-in settings read-only, with one button, "Change sign-in settings". It opens the replace-credential modal, which for this type holds base URL, token URL, client
  ID, scope, method and an empty required client secret, and sends one `PUT`. A base-URL edit to another origin in the edit modal shows an inline hint that points to that button.
- `ConnectorRow` labels the type "OAuth client credentials". The secret lives only in component state for the submit, as today.
- DESIGN.md tokens and existing shared components; light and dark; desktop and 390 px; checked in the running app.

### D9. Who reads with it
The Connector owner's secret and token are used for every read, as for a bearer Connector: a run, a schedule, a grantee's refresh. A viewer or editor of a shared pipeline or dashboard sees rows and the fixed messages above, never the
settings or the token, and cannot point the Connector elsewhere, because every write is owner-scoped.

## Risks / Trade-offs

- A provider that keeps only the newest token valid makes two instances replace each other's; the 401 retry covers it at the cost of extra fetches.
- Deleting a Connector does not revoke an access token already issued; it expires by itself. It is not used again, because every read looks up the Connector first.
- `SourceReadLimits`, `ConnectorBrandRegistry`, the connectors README and the secrets inventory are also edited by HEL-2257 and HEL-604; edits there stay to single lines or separate paragraphs.
- The happy path cannot run against a local fake in the running app, because the egress guard blocks loopback there. ScalaTest covers it over real sockets with injected resolvers; the app check covers forms and error texts.

## Migration Plan

None. Rollback: an old binary sends no auth header for the new type, so those reads fail and nothing leaks.
