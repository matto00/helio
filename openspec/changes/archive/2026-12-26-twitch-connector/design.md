## Context

Closest patterns on main (aa1568811): the Google Sheets grant (`services/googlesheets/`, HEL-492) for the sign-in half, and the `s3` /
`bigquery` kinds for the source half. Sheets is a `rest_api` Connector; Twitch cannot be one, because an offline channel must read as one
row and every dataset has a schema that does not depend on the reply.

### Twitch facts

Every page below is under `https://dev.twitch.tv/docs/` and was read on 2026-12-25.

| # | Fact | Page, date read |
| --- | --- | --- |
| F1 | `GET https://id.twitch.tv/oauth2/authorize` takes `client_id`, `redirect_uri`, `response_type=code`, `scope`, `state`, `force_verify`. PKCE is supported (`code_challenge`, `code_challenge_method=S256`) | authentication/getting-tokens-oauth, 2026-12-25 |
| F2 | `POST https://id.twitch.tv/oauth2/token` takes a form body; a confidential client also sends `client_secret`. The reply's `scope` is an array in one example and a string in another | authentication/getting-tokens-oauth and authentication/refresh-tokens, 2026-12-25 |
| F3 | `expires_in` is in seconds (examples are about 4 hours) | authentication/refresh-tokens, 2026-12-25 |
| F4 | "Because refresh tokens may change, your app should safely store the new refresh token". "refresh the access token in one thread, which then distributes the new access token to the other threads" | authentication/refresh-tokens, 2026-12-25 |
| F5 | An invalid refresh token is `400 {"message": "Invalid refresh token"}` in the example and `401` in the prose | authentication/refresh-tokens, 2026-12-25 |
| F6 | Apps that call the API and maintain an OAuth session must validate "when it starts and on an hourly basis thereafter"; audits may end in "revoking the developer's API key". No exception for server-side apps is stated | authentication/validate-tokens, 2026-12-25 |
| F7 | `GET https://id.twitch.tv/oauth2/validate` answers `client_id`, `login`, `scopes`, `user_id`, `expires_in`; an invalid token is `401 {"message": "invalid access token"}` | authentication/validate-tokens, 2026-12-25 |
| F8 | `POST https://id.twitch.tv/oauth2/revoke` takes `client_id` and the access `token`; 200, 400 or 404 | authentication/revoke-tokens, 2026-12-25 |
| F9 | `GET https://api.twitch.tv/helix/streams?user_id=` needs no scope and "Returns only the streams of those users that are broadcasting" | api/reference/streams, 2026-12-25 |
| F10 | `GET /helix/channels/followers?broadcaster_id=` needs `moderator:read:followers`; without it only `total` comes back; newest first; at most 100 a page | api/reference/channels, 2026-12-25 |
| F11 | API calls carry `Client-Id` and `Authorization: Bearer`. A 429 carries `Ratelimit-Reset` (Unix seconds). Limits are per client id per user per minute. "If you receive HTTP status code 503 (Service Unavailable) error, retry once" | api/guide, 2026-12-25 |
| F12 | "An application must request only the scopes required by the APIs that their app calls" | authentication/scopes, 2026-12-25 |

**Not verified from a public page; written down, not assumed:**

- U1. Whether this flow's refresh tokens are single use. "One time use only" is said of the device-code flow only. We design as if they are.
- U2. That an offline channel gives an empty `data` array. It is our reading of F9. The reader accepts an empty array and nothing else as offline.
- U3. Any rate limit on `/oauth2/validate`. None is stated.
- U4. The logo rules. `brand.twitch.com` and `legal.twitch.com/legal/trademark/` returned navigation only (2026-12-25). So no logo is used.
- U5. The Developer Services Agreement (`legal.twitch.com/legal/developer-agreement/`, navigation only, 2026-12-25), so any retention or deletion
  duty in it is unknown. The owner reads and accepts it; nobody accepts it for them. docs/feature-flags.md makes U4 and U5 steps before the flag goes on.
- U6. The answer to a refresh with a wrong client secret. Handled by keeping the grant on anything but F5's message.

## Goals / Non-Goals

Goals: the ticket's acceptance criteria and driver rulings. Non-goals: see proposal.md.

## Decisions

### D1. A new kind `twitch` on the `http` transport, auth type `oauth2`, no connector row
Config: `{dataset, broadcasterId, channel}`. The client sends only `dataset`; the server fills the other two from the caller's grant at create.
A read uses the source OWNER's grant. If that grant now belongs to a different Twitch user id, the read is refused with a message naming the
source's channel, so reconnecting with another account never mixes two channels in one source. Create without a usable grant is a `400` that
stores nothing. `infer` and `test` answer a fixed `400` for this kind (its columns are fixed), and so does a config edit: create a new source.

### D2. Datasets and fixed schemas
One Twitch request per read attempt. The schema is a constant per dataset, written at create and refresh, never inferred from rows. Every row
holds every column.

| Dataset | Columns (wire types; `?` nullable) | Rows |
| --- | --- | --- |
| `current_stream` | `channel` string, `live` boolean, `viewer_count` integer, `title` string?, `category` string?, `started_at` timestamp? | always 1; offline: `false`, `0`, nulls |
| `channel_totals` | `channel` string, `follower_count` integer | always 1 |
| `recent_followers` | `follower_name` string, `followed_at` timestamp | newest first, at most 100 |

A 2xx reply without the expected fields is a curated failure, never a guessed row (a missing `total` is not zero followers). A channel with no
followers gives zero rows with the same schema. `channel` is the login recorded in the source's config, live and offline alike, so a rename on
Twitch does not change it between reads.

Follower names and titles are other people's free text. U+0000, U+FFFF and unpaired surrogates (which storage cannot hold or give back, the rule
`WebhookPayloadReader.storableText` states) are replaced with U+FFFD, so one viewer's name can never break the source. A count must be a whole,
non-negative number that fits a 64-bit integer and a time must be a real one; otherwise the reply is one Helio cannot read.

### D3. Grant storage (V171, additive)
`twitch_grant_states` mirrors `google_sheets_grant_states`. `twitch_grants` has one row per user: `user_id` (primary key, cascade),
`twitch_user_id`, `login`, `scopes`, `refresh_credential_id` and `access_credential_id` (nullable, to `connector_credentials`, `ON DELETE SET
NULL`), `access_expires_at`, `last_validated_at`, `validation_attempted_at`, `validation_claim_id`, `validation_claimed_until`, `refresh_lease_id`,
`refresh_lease_until`, `created_at`, `updated_at`. Tokens exist only as `connector_credentials` rows `twitch:refresh` and `twitch:access`
(envelope-encrypted). RLS is enabled and forced, with an owner policy holding USING and WITH CHECK. V171 grants `SELECT, UPDATE` on `twitch_grants` to
`helio_privileged` explicitly (as V170 and V116 do), for the background claim of D6: a missing grant would show only in production. No other
table is granted to it here. `refresh_credential_id IS NULL` means "reconnect needed": the row and its login stay so that later
messages can still say so. V171 also widens the `data_sources` source type check: V170's list (with `webhook`) plus `twitch`.

The grant table and repository are not shared with Sheets: they differ in channel identity, lease, validation and the reconnect state. The state
store is shared: one class that takes the table name, with `GoogleSheetsGrantStateRepository(ctx)(ec)` kept as a thin class over it, because Sheets specs construct it. The Sheets specs stay
unedited, except the exact flag maps in `FeatureFlagSheetsRoutesSpec`, which gain `twitchSource`.

### D4. Connecting
`POST /api/twitch/oauth/start` (session only; a PAT is `403`), `GET` and `DELETE /api/twitch/oauth`, and the public
`GET /api/twitch/oauth/callback`, which redirects to `/home?twitch=<status>` with `no-store` and `no-referrer`. As Sheets does, the flag is checked first,
except on disconnect. The consent URL asks for `moderator:read:followers` only (F10, F12), with `state`, PKCE S256 and `force_verify=true`, so the
user sees which account they connect. After the exchange `/validate` gives the user id, login and scopes. The grant is stored only if `client_id` is
ours and the scope is present. Two simultaneous first grants: insert the row `ON CONFLICT DO NOTHING`, lock it, then point it at the new credentials
and delete the ones it pointed at. The last one wins and no credential is orphaned.

### D5. Single flight for refresh, across instances
Sheets calls Google before it takes a lock, which is safe there and not here. Here a database lease is held from before the call to Twitch until the
new tokens are written:

Every time rule in D5 and D6 is judged by the database clock, in SQL, never by a backend's. An access token counts as expired 60 s before `access_expires_at`, so one that was just refused is expired for everyone at once.

1. Every successful refresh stores BOTH tokens as new credential rows and deletes the two rows they replace, in one transaction. So
   `refresh_credential_id` also names the token generation. A reply with no `refresh_token` keeps the old token, stored again as a new row.
2. Claim, in one short statement judged by the database clock: set `refresh_lease_id` and `refresh_lease_until = now() + 30 s` where
   `refresh_credential_id` is the one just read and no unexpired lease exists. No transaction or connection is held during the HTTP call.
3. The holder calls Twitch (10 s limit for lookup and request, at most 5 s more for `PinnedExchange`'s teardown), then stores the new tokens and clears the
   lease, where `refresh_credential_id` is still the one it started from. A failed store is retried twice. That is 15 s and three short writes inside a 30 s lease.
4. Everyone else polls the row every 250 ms, for as long as their own read's deadline allows. The wait ends when:
   - the generation changes: use the new token;
   - the lease this waiter saw is cleared with no change: that refresh failed, so the waiter fails as "unavailable" with it, and does not send another;
   - another read's live lease has taken its place (a dead holder's expired one, or a failed one already followed by a new read): wait on that one;
   - the grant is gone or needs a reconnect: say so;
   - the lease has expired: claim it.
   A credential row that vanishes between reading the grant and decrypting it means the grant changed: read the grant again.
5. A read whose deadline passes stops waiting, but a refresh that was sent always runs on to its store.
6. If the grant was removed or replaced meanwhile, the new access token is revoked (best effort) and not used.

**Process death** between Twitch's answer and the store: the lease expires, the next read claims it and sends the old refresh token once. If Twitch had
rotated it, the answer is F5 and the grant becomes "reconnect needed", where no read calls Twitch any more. So it ends there and never loops.

**Refresh answers.** A 400 or 401 whose message is "Invalid refresh token" means revoked: both credentials are deleted and the row is marked
"reconnect needed", only if it still holds the refused generation. Any other failure (another message, 403, 429, 5xx, timeout) releases the lease, keeps the
grant and reads as "unavailable", so a wrong client secret can never destroy users' grants.

Rejected: `SELECT ... FOR UPDATE` around the call (holds a pool connection for seconds) and an in-process lock (two instances).

### D6. Validation (F6)
- **Claimed, one grant at a time.** A check first claims its grant in one statement: a new `validation_claim_id`, and `validation_claimed_until = now() + 60 s`, where
  the last validation is over 55 minutes old and no unexpired claim exists. The claim is taken when a worker is ready to send, never queued. The
  validate call has a 5 s limit plus at most 5 s of teardown, so a claim outlasts its check about six times over and two instances never validate one token twice.
- **Finished checks release their claim, whatever the outcome.** The result is written only where `validation_claim_id` and `refresh_credential_id` are still the
  ones the check started from. So a late 200 for an account the user has since replaced changes nothing. The claim itself is released by its id alone, and a 200's result is
  written by the same statement that releases it, so no waiter can see the one without the other. On a 401 the statement that
  releases the claim also sets `access_expires_at = now()` (same generation check), so everyone sees at once that the token is dead, and then the refresh takes its own lease. Storing a new grant clears the old one's claim and lease.
- **On read.** The backend is not always running, so a stored token last validated over 55 minutes ago is validated before it is used. If another check holds the claim, the
  read polls the row every 250 ms. On each poll the first rule that fits decides:
  1. the grant is gone or needs a reconnect: say so;
  2. the access token is expired (which includes a 401 just found): go to D5, that is, claim the refresh or wait for the one in progress;
  3. `last_validated_at` is fresh, by this check or a new generation: use the token;
  4. the claim this read saw is cleared, or another read's claim has replaced it: that check got no answer from Twitch, so fail as "unavailable" with it;
  5. the claim has expired: claim it;
  6. otherwise keep waiting.

  A read that starts after a failed check finds no claim and makes its own check at once.
- **In the background.** `TwitchTokenValidationActor` (shaped like `RunHeartbeatActor`) starts a pass 60 s after the last one ended. Four workers each claim one due
  grant (`FOR UPDATE SKIP LOCKED LIMIT 1`), check it and repeat, until none is due or the pass has made 50 claims. Due means an unexpired access token, last
  validated over 55 minutes ago and not attempted in the last 5 minutes, ordered by last attempt, so grants that keep failing cannot starve the rest. After a boot the
  backlog drains at 50 a minute at most, not in a burst. The claim runs on the privileged pool and returns the user id; everything else runs in that user's context.
- **Who is checked.** Only grants whose owner's tier has `twitchSource` on (the claim joins `users.tier` to the tiers the flag is on for). With no Twitch settings, or the flag off for
  every tier as shipped, a pass makes no query and no call. Reason: off means nothing is sent to Twitch on the user's behalf, their token is not used, and it expires by itself in about 4 hours. If the
  flag comes back, the check on read covers the first use.
- **Outcomes.** 200 records the time and the current login on the grant. F7's 401 leads to one refresh attempt (D5) by whoever made the check, the background worker included, and only F5's answer to that attempt means "reconnect
  needed". If that refresh fails for another reason, the grant is simply one with an expired token: no longer due, and refreshed by the next read. A network failure, 5xx or any other answer keeps the grant and leaves it due.
- **Idle grants.** An expired access token is never used again and is not validated, so an idle grant goes quiet after about 4 hours (F3). The next read refreshes it.
- A refresh and a new grant count as a validation.
- **Volume for 1,000 connected users.** At most one check per grant per 55 minutes: 1,000 / 55 = about 18 a minute, about 1,100 an hour, and only while all
  1,000 tokens are unexpired. A user with no reads costs about 4 checks after their last refresh, then none. Capacity per instance: up to 50 a minute (about 2,700 grants in
  55 minutes) when Twitch answers quickly; about 16 a minute (about 880) if every call takes the full 10 s. The check on read covers any grant the background is late for.

### D7. Reads
`TwitchHttp` sends every request, to both hosts, through `PinnedExchange.resolve` and `PinnedExchange.apply` (HEL-2253): egress guard, pinned address, one
deadline for connect, headers and body, redirects never followed, body at most 256 KB. It returns the status, the named headers and the body, and logs only a
request label with a status or exception class. The two hosts are constants. Specs replace them through constructor parameters; there is no
environment variable for them, because one could send the client secret elsewhere.

`TwitchConnectorDriver` checks the owner's flag, then the grant, under one 15 s deadline (below Pekko's 20 s request limit) covering the lease wait, refresh, validation,
retries and read. The caller is answered by a race against that deadline, as the BigQuery driver does it, because `PinnedExchange` may answer up to 5 s after its own limit. Then:

- 401: refresh once and retry once. A second 401 fails as "unavailable"; only a refused refresh means "reconnect".
- 429: wait until `Ratelimit-Reset` (else 1 s, then 2 s), at most 2 retries and 5 s of waiting in all. A longer wait is reported at once.
- 503: one retry after 1 s (F11). Any other status is a curated failure.

**Where messages show.** A run keeps a driver's text only if `SourceReadLimits.isLimitError` recognises it, and otherwise says "Pipeline execution failed". So every message below lives in one
`TwitchMessages` object whose `isMessage` is called by `isLimitError`, as `MultiObjectMessages.isMessage` is; the texts with a variable part (rate limit, wrong account, channel names) are matched by a fixed prefix. A manual,
scheduled or automatic run, a dry run, a step preview, a source preview and a refresh then all show the message itself, with the source's name in front where they already add it. A create whose first read
fails keeps the source and carries the text in `fetchError`.

**Statuses on direct requests.** The user can act on, or must wait out, these, so they are `422`: not connected, reconnect, wrong account, rate limited, turned off. These are Twitch failing, so they are `503`: "Twitch is unavailable"
(timeout, network failure, 5xx, any other status, a second 401) and "Twitch sent an answer Helio could not read" (D2). How: `TwitchMessages.isUpstream` names those two, and `SourceReadLimits.isBusyError` calls it.
That one function decides the status on both ways to an answer: `SourceReadRefusal.fromConnectorError` for a driver's text (source preview, refresh), and the `busy` flag of `SourceReadLimitException` for a read through the engine (sample, dry run, step
preview). It adds the existing `Retry-After: 10`, which fits a short outage. A run looks only at the exception type, so it shows the text either way. `502` was not chosen: the engine's exception can carry only "limit" or "busy", so it would
need a third state in shared code. Both calls go on existing lines of `SourceReadLimits.scala` (397 lines), which therefore does not grow; its comments that say "two busy refusals" are corrected.

Messages are fixed text and never quote a Twitch reply: not connected; "Twitch access was revoked or expired: reconnect your Twitch account"; "Twitch is limiting how
often Helio can read. Try again in about N seconds"; "Twitch is unavailable right now; try again shortly"; "Twitch sent an answer Helio could not read; try again shortly"; wrong account; and "Twitch is turned off for this
account. The source and its data are kept."

### D8. Disconnect, account deletion and follower data
- **Stored:** display name and follow time of at most 100 people per read. The source itself stores no rows. A pipeline that reads it keeps rows in its node snapshots (replaced by each
  run), in Output history points (30, 90 or 365 days by tier), in full-payload history (`PayloadHistoryConfig`: none on free, 7 days on beta, 30 days on owner), and, if the user adds an
  `upsertsource` step, in a dataset the user owns until they delete it. Follower ids and logins are dropped.
- **Disconnect** deletes the grant and both credentials in one transaction, then asks Twitch to revoke the access token (best effort, 5 s; the answer is `204` either way).
  Rows already saved stay until the user deletes the whole pipeline (or the dataset) that holds them; history copies also expire, as with every connector.
- **HEL-2265** (on main, not part of this change) makes deleting a pipeline delete its `node_snapshots` rows, which before it outlived the pipeline and the user. **`twitchSource` must not
  be on in a release without HEL-2265**: docs/feature-flags.md says so.
- **Limit (HEL-2272, a separate bug):** deleting only a step, an Output or one of several sources still leaves saved rows until the whole PIPELINE is deleted. So the form, the docs and this
  design promise that saved rows go when the pipeline is deleted, and nothing wider.
- **Deleting the Helio account.** Helio has no account deletion today (HEL-562 is that ticket), and `DELETE FROM users` is refused by the database while the user owns a pipeline,
  Output, dashboard, panel or alert row (`NO ACTION` keys, pinned by `V119OwnerFkMigrationSpec`; the full list is in docs/user-reference-inventory.md). The test users own none of the others. This change does not alter those keys. What it guarantees, and tests:
  1. a user with a grant and Twitch sources but no pipeline is deleted, and the cascade leaves no grant, state, credential or source row;
  2. for a user whose pipeline has saved follower rows, deleting their pipelines and then the user leaves no snapshot, history, source, grant, state or credential row.
     This one rests on HEL-2265 (`TwitchAccountDeletionSpec`: a real run saves follower rows, the pipelines are deleted through their route, then the user row).
  So HEL-562 needs nothing Twitch-specific. docs/user-reference-inventory.md cites HEL-1301 for account deletion by mistake (lines 5 and 113); this change corrects both to HEL-562. Twitch is not called; the token expires by itself.
- The form says, before connecting and at disconnect, that the names belong to other people, that anyone a dashboard is shared with sees them, and that saved rows stay.
- docs/user-reference-inventory.md and docs/secrets-inventory.md get the new tables, credentials and client secret.

### D9. Settings and flag
`TWITCH_CLIENT_ID`, `TWITCH_CLIENT_SECRET` and `TWITCH_REDIRECT_URI` are optional, never `requireEnv`. `twitchSource` is off for every tier, and resolves off unless
those three and `CONNECTOR_MASTER_KEY`/`_ID` are set. Without `HELIO_APP_URL` Connect answers `503 TWITCH_UNAVAILABLE`. No deploy file changes: naming a secret that does
not exist would break the deploy. docs/feature-flags.md lists the owner's steps (a release with HEL-2265, register the app, check U4, read U5, add the settings, then the flag) and names HEL-2272 as something to know first.

### D10. Tile, form, MCP
The brand: `twitch`, "Twitch", generic icon `radio`, `LogoUsage.NoThirdPartyMark`. It comes after the last brand whose id is its kind (`s3`, or `webhook` once HEL-604 lands) and directly before
`google_sheets`, which stays last, because the registry's order rule puts every such brand before the others. The logo rules are met by not using the logo.
`ConnectorBrandRegistry.violations` today requires an `oauthProvider` and a pinned base URL on every `oauth2`-only brand. That is right for a brand whose sources read through a Connector,
and the frontend reads a brand's `oauthProvider` as "creates an oauth2 Connector", which Twitch does not. So the provider rule is narrowed to brands of kind `rest_api`; a brand whose own kind holds the grant
must not name a provider. A `rest_api` `oauth2` brand with no provider is still refused. The `ConnectorAuthType.OAuth2` comment and the README line that say "`google_sheets` only" are updated. The form has the connect panel, a
dataset choice with a line on what each returns, and Create, enabled once connected. The provider-neutral parts of the Sheets grant hook, panel and return record are extracted
and used by both; Sheets behaviour is unchanged. MCP: Sheets does have a create tool; Twitch gets none in this ticket (reported as a follow-up). The existing read
tools list and read `twitch` sources, and `list_connector_types` shows the kind.

## Risks / Trade-offs

- A process death, or a refresh reply lost to a timeout or network failure, after Twitch rotated a token costs the user a reconnect. The 10 s limit makes the second case rare.
- A lease holder that stalls past 30 s lets a second refresh start. Its call ends within 15 s, so this takes a long pause. The generation check still leaves one winner.
- Turning the flag on in a release without HEL-2265 would leave follower names behind when a pipeline is deleted (D8). The owner's checklist in docs/feature-flags.md puts that release first.
- Until HEL-2272 is fixed, removing a step, an Output or one of several sources leaves that part's saved rows until the pipeline is deleted (D8).
- With the flag off for a user, an unexpired token goes unchecked for up to about 4 hours (D6). It is not used in that time.
- A rate-limited read gives up after about 5 s, while the bucket may take a minute. One read is one request, and the limit is per user, so this should be rare.
- HEL-604 and HEL-587 edit the same enumeration files. Merge main before the final gate and take the spec texts from main then.

## Migration Plan

V171, re-checked on origin/main right before the merge. It lists `webhook`, which is harmless before V170 lands. Rollback: delete `twitch` sources, restore V170's check, drop the two tables.

## Open Questions

None block the build. U4 and U5 are the owner's, before the flag is turned on.
