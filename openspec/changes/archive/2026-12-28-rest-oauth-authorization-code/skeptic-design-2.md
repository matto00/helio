## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed: the uncommitted artifacts of this change on HEAD `6240aa146ab286a43be3b70954845f6253cf0d4c`. `prior-reports.sh` answered `READY count=1`; I read that report in full.
No server or test ran. `openspec validate --strict` says the change is valid.

### What I verified (with evidence)

- **Callback and browser session (D4).** `AuthDirectives.sessionRedirectIdentity` reads only the session cookie, ignores `Authorization`, and keeps "signed out" apart from "lookup failed". `SessionCookies.issue` sets no `Domain`,
  so the cookie is host-only on the API's host, with `SameSite=None; Secure` in production and `Lax` locally. Both are sent on a top-level `GET`. `ApiRoutesTree` mounts the Twitch and Sheets callbacks on their exact paths before the
  authenticated tree. The new callback fits the same way.
- **Login fixation.** `OAuthGrantStateStore.consume` has the user in the SQL predicate as well as in RLS. A foreign state matches nothing and stays usable for its owner. The design keeps this and adds the Connector and `bound_to`.
- **Return address (D2).** `HELIO_API_URL` is not used anywhere in the repository today, so the name is free. `cd-backend.yml` adds variables and keeps the rest; `deploy-backend.sh` replaces the whole list. Both already name `api.helioapp.dev` for
  the Sheets callback, so the host is right. `AppOrigin.parse` already has the rules D2 wants to share.
- **Pending and completion flow (D9).** `ConnectorPendingRoutes.mint` validates the raw body and names unknown keys; the re-mint compares the whole `ConnectorAuthShape`; `complete` encrypts, consumes the token, then binds only where the Connector is still
  pending. `ClientCredentialsConnectorOps.plan` refuses any change of block, type or origin while pending. So the origins shown are the ones in use at the submit. The page's "ready to use" text exists today and D9 replaces it for this type.
- **MCP (D9, D10).** `createConnectorSchema` is a strict object with a strict inner block and a denylist; the same shape works for the new block. `helio-mcp` builds its list from `GET /api/connectors`, as D10 now says.
- **Tokens and moves (D8).** The rule now matches the standing requirement "Moving a credentialed Connector takes a signed-in session", including its scenario in which a token replaces only the credential.
- **Mixing up providers.** The state names the Connector, and the verifier and code go only to that Connector's token URL. What is left (a person consenting to a client they did not register) is stated, and the origins are shown before the browser leaves.
- **Reads run side by side.** `InProcessExecutionBackend` loads a run's remote roots with `Future.sequence` (line 76), and one failed root fails the run. This matters for change request 1.

### Stated selection criterion
"What is really the same is shared" (design.md, Context), with, for the lease: "In Twitch it is interleaved with hourly validation and keyed by user; pulling it apart would rewrite Twitch, which this ticket excludes". For the new setting (D2): "A general origin was
chosen over another `..._REDIRECT_URI` because the path then stands in one place, the code, and cannot be mistyped in a deploy file, and the next provider sign-in needs no new setting."

### Prior change requests

- skeptic-design-1.md #1: "**D3 gives two outcomes for one condition.** [...] State how they are told apart, for example: on a mismatch read the Connector row again [...] Add both cases to task 6.1, which today names only 'the stale Connector row'." — RESOLVED.
  D3's last bullet re-reads the row and gives one outcome for each case; the spec has "A read overlaps a re-key" and "A sign-in left from other settings"; task 6.2 names both.
- skeptic-design-1.md #2: "**D6 does not say what happens when a freshly renewed token is refused too.**" Its parts:
  - "what counts as `fromCache` for this type (renewed by this read, joined another read's renewal, or read as stored)" — RESOLVED (D6, "401 from the API").
  - "that a token refused right after its renewal is kept and only recorded in `refused_at`" — RESOLVED (D6, case 3).
  - "what stops the next read of the same source from renewing again at once" — RESOLVED (`refusal_renewed_at`, 10 minutes). The rule brings a new fault; see change request 1.
  - "The spec scenario [...] needs a sibling for 'the renewed token is refused as well', with the number of API and token requests" — RESOLVED (spec, "The renewed token is refused as well").
  - "Add a test with two sources on one Connector." — RESOLVED (task 6.4 and the spec scenario "Two sources on one Connector").
- skeptic-design-1.md #3: "**A revoked sign-in with no refresh token still shows as signed in, and nothing uses `refusedAt`.** [...] Specify in D10 and the spec what the row and the edit section show when `refusedAt` is set, and what the agent-facing `needsSignIn` says then." — RESOLVED.
  D10: a set `refused_at` is `needs_sign_in` with reason `refused`; D11 gives the section and the chip; the spec has "A revoked token that cannot be renewed".
- skeptic-design-1.md #4: "**A reused message is wrong for this type.** [...] Add a text for this type to D7 and to `isMessage`, keep the existing one unchanged for HEL-595, and name the mapping in D5." — RESOLVED. D5's table row for `unauthorized_client` and
  `unsupported_grant_type`, D7's "client not allowed" text, and "HEL-595's own texts do not change".
- skeptic-design-1.md #5: "**Standing specs would contradict the change, and no delta is planned for them.**" Its parts:
  - rotation "MUST refuse those two fields" — RESOLVED (delta in `connectors/connector-management`).
  - "Every other Connector operation a token can use SHALL be unchanged" — RESOLVED: no longer applies. D8 now refuses a token only a move to another origin, which is the standing rule.
  - `mcp-data-source-tools` and `workspace-context-assembly` entries, with `pending` — RESOLVED (both deltas).
  - `frontend-security-headers` token pages — RESOLVED: no longer applies. The return address is an API route, so the app gets no new token page.
  - "The proposal's 'Modified Capabilities' must list them, and also `rest-api-connector`" — RESOLVED (proposal.md).

### Criterion drift
Unchanged. The sharing criterion and the reason for the separate lease read as in round 1. The criterion for the general origin is new, for a decision that was open in round 1, and it stands on its own.

### Verdict: REFUTE

One fault in the new 401 rules. The rest of the design is sound, the rewritten parts included.

### Change Requests

1. **D6: two reads refused at the same time make one of them fail, although the token can be renewed.** Follow D6's three cases in order for two reads A and B that both sent the stored token and both got a 401:
   - A: same generation, read as stored, no renewal by a 401 yet. Case 2: it expires the token, sets `refusal_renewed_at`, and renews.
   - B reports its refusal while A's renewal is still running. The generation is still the one B sent, so case 1 does not apply. `refusal_renewed_at` was set a moment ago, so case 2 does not apply. Case 3: `refused_at` is set and B does not repeat.

   B ends with "The API refused this connector's sign-in", while A gets a new token one second later. This is an ordinary situation: `InProcessExecutionBackend` (line 76) loads a run's remote roots together with `Future.sequence`, so a pipeline that joins two
   sources of one Connector fails as a whole when its token is withdrawn early. The acceptance criterion says the token refreshes "without them noticing". The spec requirement "A refused token is renewed at most once in ten minutes" says the same wrong thing: it lets a
   read repeat "unless a 401 already caused a renewal for this Connector in the last 10 minutes". Read literally, that also forbids case 1's repeat.

   Write down:
   - a case between 1 and 2: the refused token is the stored one, and it is already marked expired (its renewal is due or running). Nothing is written, and the read repeats by joining that renewal, as any other waiter does;
   - that the 10-minute limit restricts a new renewal, never a repeat with a token that is newer than the refused one, or about to be. Change the spec sentence to match;
   - that the three writes (expire with `refusal_renewed_at`, set `refused_at`, clear `refused_at`) each happen in one statement, only where the generation is still the one the read sent. Otherwise B's late `refused_at` can land on A's new token, and the
     Connector shows "Sign in needed" right after a successful renewal.

   Add a spec scenario (two reads at once, both refused, the API accepts the renewed token: both succeed, with exactly one renewal). Name the case in task 6.4, with B's refusal forced between A's expiry and A's store, and on two token sources as in 6.3.

### Non-blocking notes

- D1: compare the reserved parameter names after percent-decoding (`redirect%5Furi`), not only in any letter case, and test one.
- D4 and D8: say what Disconnect means for a sign-in whose state is already spent and whose code is being exchanged. As written, its grant is stored after the Disconnect. A re-key is covered by `bound_to`; a Disconnect is not. Either answer is defensible.
- D4: the table says "the owner" may disconnect. Say whether a personal access token may too, as for Twitch, and add the row to D9's table.
- D9: the completion page on a server that has lost `HELIO_API_URL` since the Connector was prepared has no redirect address to show. Say whether it then still offers the field.
- D4 does not say what happens to the `signIn` status when `signed_out` sends the browser to a page that needs a session. Check in 4.3 that the text still shows after signing in.
- The owner's three answers stand in `design.md` and `workflow-state.md`, but the run log has the `escalation.raised` event and no `escalation.answered`. No verdict here rests on it; record the answer so that the log agrees.
