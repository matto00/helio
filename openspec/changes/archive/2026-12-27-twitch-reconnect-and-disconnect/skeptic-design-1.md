## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD eafddcf19; the plan artifacts are uncommitted in the worktree. No server, sbt or jest was run. `prior-reports.sh` answered `count=0`.

### What I verified (with evidence)

- **The two gaps are real.** `TwitchMessages.scala` `NotConnected`, `Reconnect` and `wrongAccount` name no place. `TwitchSourceForm.tsx`
  returns null with the flag off, and it holds the only Disconnect. `TwitchOAuthRoutes.statusRoute` is inside `whenOn`; `disconnectRoute` is not.
- **D1.** All read refusals come from `TwitchConnectorDriver.withAccess`, which uses only these constants. The `400`s of create are the two constants in
  `SourceTwitchOps`, so separate create texts are possible without touching reads. `isMessage` matches the wrong-account text by prefix, and the
  new text keeps the prefix "This source reads the Twitch channel ". No other source file holds a copy of the read texts (git grep).
  "The source's owner" is true for both kinds of reader: a read always uses `source.ownerId`'s grant.
- **D2.** Opening the status route is safe: `TwitchGrantService.status` is one RLS-scoped row read with no Twitch call or decryption. The routes are
  built even without Twitch settings (`TwitchWiring`), so an unconfigured server answers 200, not 404. `broadcasterId` is the right comparison:
  the driver refuses on `twitchUserId != config.broadcasterId`, and validation can rewrite `login`. The frontend source config already has `broadcasterId`.
- **D3.** `useSourcePreview.load` clears the error before each attempt, so a repeated failure can be seen as a new one. A read that finds a revoked
  grant runs `markReconnect` before it answers, so a status read afterwards finds "reconnect needed". The page's only refresh is in `EmptySchemaAffordance`.
- **D4.** `/sources/:id` exists and waits for the source list, with a not-found state. `useOAuthReturn` spends the record once and clears silently with
  the flag off. Building the path from a UUID-checked id leaves no free URL.
- **D5.** `ConfirmInline.ignoreRepeatClicks`, `SettingsSection` `id` and `useScrollToHashSection` exist and work as described. DELETE is untouched.
- **Spec deltas.** Both MODIFIED requirements match a requirement name on main and keep its existing scenario. `openspec validate --strict` says valid.
  The status, disconnect and create requirements on main do not contradict the deltas.
- **Coverage.** AC1: D1, D3, D4 / tasks 1.1-1.3, 2.x, 4.1. AC2: D2, D5 / tasks 1.4-1.5, 3.x, 4.1. AC3: task 4.2. Each driver constraint in `ticket.md`
  has a decision. No migration is needed. Contract, fixture, API skill and flag docs are in the tasks.
- **Size.** `SourceDetailPanel.tsx` is 352 lines and `SettingsPage.tsx` 146.

### Stated selection criterion

none stated as one overall criterion. Local reasons given, quoted: for the place, "Saying "the source's owner" keeps the text true for the owner and
for an editor of a shared pipeline, who has no source page and no button."; for opening status, "Rejected: a `twitchConnected` field on `/me` (a
query on every page load for everyone)."; for the id, "comparing logins in the browser would ask a user who only renamed their channel to reconnect."

### Verdict: CONFIRM

### Non-blocking notes

1. **Keep browser specs off the real Twitch by the shape of the inserted grant (D7, C1).** D7 names only the consent page, but the e2e backend uses the
   real Twitch hosts. A real `DELETE` revokes at id.twitch.tv when the grant has a readable access token, and a preview over a usable grant can refresh or
   validate. State in the spec file's header: insert the grant with `access_credential_id` NULL (plus a placeholder refresh credential row for
   the "connected" state, or none for "reconnect needed"), and never press Preview over a usable grant without stubbing it. The Twitch source must be inserted too, because create reads Twitch.
2. **`POST /api/twitch/oauth/start` must be stubbed as well (D7).** `scripts/e2e-backend.sh` blanks `HELIO_APP_URL`, so the real route answers 503. The
   stub must return a `https://id.twitch.tv/` URL, or `startTwitchGrant` refuses it. Say in the test that start is stubbed.
3. **Spec and design differ on a failed status read in Settings.** The spec says a user without a grant "SHALL see no such section"; D5 shows it with Retry
   when the status is unknown, and under Risks every Settings visitor sees it during a deploy. Add the exception to the requirement, and treat a
   `403` from an old backend as "show nothing", which removes the deploy case for users who never connected.
4. **`OAuthGrantPanel` cannot be reused as it is for the notice (D6 against D3).** For `connected` it always draws Disconnect, and D3 has none on that page; the
   wrong-account row is exactly that state. For `loading` it draws "Checking your Twitch connection", and D3 shows nothing. It needs an
   option, or the notice draws its own button. Sheets must not change (C5).
5. If `broadcasterId` is missing from a status answer (an older backend), the notice should not claim a wrong account.
6. In Settings, "Twitch is disconnected." should follow the DELETE's success. `useOAuthGrant.disconnect` then re-reads the status, and a failure of
   that second read would otherwise show "Could not check your Twitch connection." after a disconnect that worked.
7. The `sourcePage` record has no `returnPath`, but `parse` rejects a record without one and `useOAuthReturn` navigates to `record.returnPath`. Read the new shape
   before that check, and only for Twitch, so the Sheets reader keeps its two shapes.
