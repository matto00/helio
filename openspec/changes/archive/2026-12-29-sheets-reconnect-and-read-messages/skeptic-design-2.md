## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at fc4b7531acfd41aaafbfc4ba5b364da491aee824 (plan artifacts untracked). No suites were run at this gate, as instructed.

### What I verified (with evidence)
- Prior reports: `prior-reports.sh ... skeptic-design` answered `READY count=1`; I read skeptic-design-1.md in full.
- Every MODIFIED requirement of the five deltas exists in the main specs under the same heading. I diffed each against the main text: only the intended lines change.
- Driver question 1, status while off: `GoogleSheetsOAuthRoutes.statusRoute` calls `service.status(user.id)` = `grants.find(userId)`: own row, no call to Google. D6's table says exactly `{"connected": true|false}` while off and that an access
  token gets its own user's answer. `TwitchOAuthRoutes.routes(user)` has the status ungated and with no `tokenId` check, so the token rule matches Twitch's; the body is narrower than Twitch's (which adds login, scopes and ids), and D6 says so.
  D7 compares the body exactly, and covers another user's grant, the whole table, and start, callback, create, infer and preview staying refused. Mutations gate the status again and ungate start. The frontend reads `scopes` and the dates
  as optional (`googleSheetsGrantService.ts`), so the short body is accepted. Proven by the plan.
- Driver question 2, the editor: `NoAccess` puts both actions to "the source's owner" and says whose account it is; the source delta demands it and D7 has an editor of a shared pipeline read each new cause. The page with the button is the
  owner's only. Proven for that text. See note 2 for a neighbouring one.
- Driver question 3, the log: D3 writes one `WARN` per refused read with the Connector's id and the status, and one with the fixed text for a repeated header; D7 captures the lines and asserts they are distinct and leak-free. This holds
  for runs and reads. See note 1 for the connection test.
- D3 fits the code. The mark is set in both `readReply` and `runTest`; `RestSignInRepeat.reported` is the one place that maps it, for reads and for the test (`signedAs`). `ResolvedCredential.value` is the refused token to compare.
  `storeRefreshed` and `removeIfRefreshCredential` are conditional on the refresh credential, so a reconnect in between is kept. `refused` stays as it is for the two sign-in types.
- D4/D5 fit `TwitchConnectionNotice`, `TwitchAccountSection`, `sourceReadFailures` (two reporters: `useSourcePreview`, `EmptySchemaAffordance`), `returnRecordFor({sourcePage})` and `useOAuthReturn`, which opens a modal only for a `values` record.
- ACs 1 to 5 each have a task and a test. No placeholders, migration or flag change. The browser test choice (none new, HEL-2283's run once) follows the owner's rule and gives its reason.

### Stated selection criterion
none stated as one general criterion. The nearest texts, quoted: for the status, "Someone has to change the sheet, its sharing or the source's settings, and a retry cannot help: the reason `Reconnect` is `422`."; for
Reconnect, "The "last read answered `422`" row is a condition, not a claim, because the page cannot tell a sharing problem from a wrong tab without reading the server's text, which the spec forbids"

### Prior change requests
- skeptic-design-1.md #1: ""Reconnect with an account that can open it" is not backed by the request that Reconnect sends. [...] Required: plan `prompt` = `select_account consent` in D4, `proposal.md`, a backend task, the start spec, and a MODIFIED delta of `google-sheets-oauth-grant` "Read-only consent request" (requirement text and scenario). Or, if you keep `consent`, record evidence that Google always offers the choice."
  — RESOLVED (design D3a; proposal "Connecting Google Sheets always lets the user choose"; tasks 1.5 and 3.1 with `GoogleSheetsOAuthStartSpec`; MODIFIED delta, both requirement text and scenario)
- skeptic-design-1.md #2a: "`openspec/specs/twitch-oauth-grant/spec.md:147-158` ("Disconnect in Settings") says a user without a Twitch grant "SHALL see no such section" [...] Add a MODIFIED delta that speaks of the Twitch row and of the section only when no provider has a grant. List the capability in `proposal.md`."
  — RESOLVED (specs/twitch-oauth-grant/spec.md; proposal, Modified Capabilities)
- skeptic-design-1.md #2b: "`openspec/specs/google-sheets-source-ui/spec.md:48-60` ("Grant handoff and return") says that when the app loads with `googleSheets` it SHALL "open the Add source modal on the Google Sheets tile with the saved values". A return with a `sourcePage` record must not. Add a MODIFIED delta with that exception, and list the capability."
  — RESOLVED (specs/google-sheets-source-ui/spec.md "SHALL go back to that page and open no modal"; proposal)
- skeptic-design-1.md #3: "The 5 s check after a `401` breaks the connection test's time limit. [...] Say in D3 how the wait is bounded there: the smaller of 5 s and what is left of the test's limit, or start the check without waiting for it in a connection test. If you choose not to wait, adjust "before it is answered" in the `google-sheets-source` delta."
  — RESOLVED another way (the wait is now at most 3 s, then the check goes on alone; 15 s + 3 s is under Pekko's 20 s, and a spec asserts the sum beside `ConnectionTestFailureSpec`'s). What is left is a token fetched BEFORE the test's 15 s start, which is so today and outside this change.

### Criterion drift
Unchanged. The same two reasons are given for the status and for Reconnect.

### Verdict: CONFIRM

### Non-blocking notes
1. **Connection test and the log.** Its `logFailure` line stays "as today", and D3 calls it "redacted". `ConnectionTestFailure.secretsOf` redacts header and query values, not the path, so an excerpt of a Google `400` such as "Unable to parse
   range: <tab>!A1:B3" puts the TAB NAME in the log. That line is older than this change and no page starts such a test (the route and the assistant can). But the spec delta asks for a leak-free line for a refused connection test too, so the
   new `WARN` has to be written there as well: it follows from putting it in `RestSignInRepeat`; do not skip it. Better: for an `oauth2` Connector leave the excerpt out of `logFailure` (status and host are enough), and let the
   captured-log test cover the test route. Otherwise the PR must not claim that no log line holds the tab name.
2. **The repeated-header text speaks to the reader.** D1 says "every step is put to the source's owner", but `headerCellsRepeat` ends "Give each column its own name", an order an editor may be unable to follow. "Each column needs its own name"
   says what to do without addressing anyone. The spec delta permits either.
3. Add a test for "slowness never changes the answer": a refresh that does not answer leaves the read at `Reconnect` after the bound. D3 claims it; D7 names only the status after a `401` and the asserted sum. The bound should be injectable, so the test takes no 3 s.
4. The main spec scenario "Status after a grant" (`google-sheets-oauth-grant`, "Tokens never on the wire") says a connected user's `GET` has scopes and timestamps, with no word on the flag. The new requirement says otherwise while off. Add "with the flag on" there.
5. A run already logs its curated error at WARN with the `Source "<name>": ` prefix, so a captured-log assertion on the SOURCE's name has to look at the new lines only. Do not weaken the assertions on sheet id, tab, column, token and Google's words to fit that.
6. Reconnect also appears after a `422` that it cannot cure (repeated header, row limit). Accepted because it is worded as a condition; the final reviewers should look at it beside those texts.
7. `docs/feature-flags.md:66` says the status route answers `403`; task 5.1 covers it.
