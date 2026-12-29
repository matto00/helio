## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at fc4b7531acfd41aaafbfc4ba5b364da491aee824 (plan artifacts untracked). No suites were run at this gate, as instructed.

### What I verified (with evidence)
- Prior reports: `prior-reports.sh ... skeptic-design` answered `READY count=0`.
- The gaps are real in the code. `GoogleSheetsOAuthRoutes.statusRoute` is wrapped in `whenSheetsOn`, `disconnectRoute` is not. `RestSignInRepeat.reported` maps only `401` for `oauth2`.
  `RestRowShape.names` writes `The header row has a duplicate column '...'`, and `GoogleSheetsMessagesSpec` lists that text as exempt. `GoogleSheetsReadMessageSpec:280-290` pins `502`/"HTTP 403" and "Pipeline execution failed".
- D2 (422): `SourceReadRefusal.fromConnectorError` gives 422 for every registered text that is not `isUpstream`. `classifyRequestError` does treat 403/404 as "forbidden"/"not-found". The reason holds.
- D3 is implementable. `RestRequestIssuer` marks the request in both `readReply` and `runTest`, including retried statuses. `storeRefreshed` and `removeIfRefreshCredential` are already conditional on the refresh credential, so a
  concurrent reconnect is safe. The gated token source is the right place for the flag check.
- A Sheets connection test uses a derived source config (`SourceInferTestOps.testRest`), not the bare base URL, so a `404` there really concerns the sheet.
- D4/D5: `TwitchConnectionNotice`, `TwitchAccountSection`, `useOAuthGrant` and `returnRecordFor` can take a provider. The Twitch tests and HEL-2283's browser spec select by no `.twitch-connection` class, so the rename is safe.
  `isSheetsConnector` exists and matches the server's rule. Edit settings of a Sheets source edits sheet, tab and range (HEL-2227), so `NotFound` and `WrongRange` point at something that exists.
- The spec deltas for `google-sheets-source` and `google-sheets-feature-flag` replace whole requirements; I diffed them against the main specs and nothing is lost by accident.
- Ownership: sources are owner-only, start and callback are bound to the user, and the return record names its user. No button acts on another user's account.
- ACs 1 to 5 each have a task. No placeholders. No migration, no flag change.

### Stated selection criterion
none stated as one general criterion. The nearest texts, quoted: for the status, "Someone has to change the sheet, its sharing or the source's settings, and a retry cannot help: the reason `Reconnect` is `422`."; for
Reconnect, "The third "on" row is a condition, not a claim, because the page cannot tell a sharing problem from a wrong tab without reading the server's text, which the spec forbids"

### Verdict: REFUTE

### Change Requests
1. **"Reconnect with an account that can open it" is not backed by the request that Reconnect sends.** The `NoAccess` text (D1) and the read-failed notice (D4) both tell the owner to reconnect with ANOTHER Google account.
   `GoogleSheetsGrantService.scala:48` sends `prompt=consent` only, and the main spec ("Read-only consent request") and `GoogleSheetsOAuthStartSpec:28` pin that. `consent` asks for consent again; asking the user to choose an account
   is the separate value `select_account` (Google takes a space-delimited list). Without it nothing guarantees a choice for a browser signed in to one Google account. The user can land on the same account, be told
   "Google Sheets connected", and fail the next preview the same way. Helio cannot show which account is connected (a stated non-goal), so the user cannot see why. Twitch avoids this with `force_verify`
   (`TwitchGrantService.scala:47`), "so the user sees which account they connect". Fakes cannot reveal this and the PR will say the live service was not tested, so the design has to settle it.
   Required: plan `prompt` = `select_account consent` in D4, `proposal.md`, a backend task, the start spec, and a MODIFIED delta of `google-sheets-oauth-grant` "Read-only consent request" (requirement text and scenario).
   Or, if you keep `consent`, record evidence that Google always offers the choice.

2. **Missing contract updates: two main specs would contradict the change.**
   a. `openspec/specs/twitch-oauth-grant/spec.md:147-158` ("Disconnect in Settings") says a user without a Twitch grant "SHALL see no such section", and its scenario says "a user without a Twitch grant opens Settings ... no
      Connected accounts section is shown". Under D5 a user with only a Sheets grant sees that section. Add a MODIFIED delta that speaks of the Twitch row and of the section only when no provider has a grant. List the capability in `proposal.md`.
   b. `openspec/specs/google-sheets-source-ui/spec.md:48-60` ("Grant handoff and return") says that when the app loads with `googleSheets` it SHALL "open the Add source modal on the Google Sheets tile with the saved values". A return
      with a `sourcePage` record must not. Add a MODIFIED delta with that exception, and list the capability.

3. **The 5 s check after a `401` breaks the connection test's time limit.** `ConnectionTestFailure.TestDeadline` is 15 s so that the answer comes before Pekko's 20 s `request-timeout` (`ConnectionTestFailureSpec:151-156` guards it).
   For `oauth2`, `signedTest` puts the 15 s on the request only (`SignInRules.isSignInType` is false for it, so `answeredWithin` is skipped). D3 adds up to 5 s after that, so a slow `401` followed by a slow refresh can reach 20 s
   and answer a bare `503`, against the change's own "a failure or slowness of the check never changes it". Say in D3 how the wait is bounded there: the smaller of 5 s and what is left of the test's limit, or start the
   check without waiting for it in a connection test. If you choose not to wait, adjust "before it is answered" in the `google-sheets-source` delta.

### Non-blocking notes
- D5 does not mention that `TwitchAccountSection` turns a `403` from an older backend into "no grant". Today's backend answers `403` to EVERY Sheets status while the flag is off, so without the same handling a frontend that is live
  before the backend shows "Could not check your Google Sheets connection." to every user in Settings. Name it in D5 and in task 4.2.
- D4 shows Reconnect after any `422`, so also after a repeated header or a row-limit refusal, where it cannot help. The conditional wording keeps it true and Add source already does the same, so I accept it. The reviewers should look
  at it beside the `WrongRange` and repeated-header texts.
- The ADDED spec text "a read started on that page was refused" can be read to include a settings save whose first read failed. D4 says a save only clears the row. One clause in the spec would settle it.
- D4 shows nothing when the Connector list fails to load, so the owner then has no Reconnect and no sign of why. Rare; accept or add a line.
- Task 5.1 should name the "What off means" paragraph of `docs/feature-flags.md` (lines 66-71): it says the status route answers `403`.
- `google-sheets-source-ui` scenarios about the created-but-unreadable state stay true. No change needed there.
