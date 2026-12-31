## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD d6d5ece142abbb25ee645f6d2ca087b2332b1eb1 plus the uncommitted plan edits (design, proposal, tasks, ticket, new
delta `google-sheets-oauth-grant`). Scope: the whole plan, mainly point 2 (D3, D4, tasks 1.7 to 1.12 and 3.x). Checked by reading
code and Google's public pages without a credential. No test was run at this gate; the built points 1 and 3 were read, not re-tested.

### What I verified (with evidence)

- **Google's documentation** (developers.google.com, web-server page, "Token revocation"): the endpoint, access or refresh token,
  `200` for success, `400` with an error code, and "Revocation removes all OAuth 2.0 scopes previously granted to a project,
  invalidating any issued access or refresh tokens for all clients registered under that project" are all there. `invalid_token` =
  "already expired or revoked" is documented in the JavaScript reference only, as design D3 says. The HTTP examples put the token in
  the address; a form body matches the page's own Node.js and Ruby examples, so D3's choice is supported.
- **Order and races** (`GoogleSheetsGrantRepository.removeWhere`, `storeRefreshed`): `removeIfRefreshCredential` compares under
  the row lock, so the token sent is the one of the grant that was removed. A refresh in flight writes nothing after the removal. A
  rotated refresh token or a reconnect makes the comparison fail and the loop starts again. A credential row that vanished between read
  and decrypt ends in the same loop. A concurrent removal ends at "no grant", `204`. A reconnect while the revoke is on its way is
  disclosed under Risks.
- **Unreadable token**: `ConnectorCredentialRepository.decryptForUse` throws on it; D3 step 2 covers it. A database fault there
  meets step 3 and stays an error, without asking Google.
- **Time limit**: 5 s fits Pekko's 20 s request timeout (`application.conf`); the frontend client sets no shorter one. Distinct pool
  settings give a distinct Pekko pool, so refreshes keep their connections.
- **Tests never reach Google**: `StubGoogleTokenClient` is the only subclass that replaces the calls; every other test client sets
  `tokenEndpoint` to `http://127.0.0.1:<port>/token` (`GoogleTokenClientSpec`, `OutboundHeadersNotQuotedSpec`, `realClientEndpoint`),
  so the derived address stays local. The browser test `hel514-google-sheets-return.spec.ts` sends a real `DELETE` and expects
  `204`, but its user has no stored grant (only the status is stubbed), so Google is not asked and `204` holds.
- **Consumers of the shared hook and panel**: Twitch (form, notice, Settings), Google Sheets (form, notice, Settings) and
  `ConnectorSignInSection`. An optional notice and an optional `disconnectNote` change none of the others. `useConnectedAccount` drops
  the DELETE's answer today; D4 and mutation 3.5 name exactly that.
- **Consumers of the DELETE answer**: `googleSheetsGrantService.ts` only; helio-mcp never calls it. `google-sheets-source-ui`
  ("Disconnect") and `google-sheets-feature-flag` stay true, so they need no delta.
- **Places with a Disconnect button for Sheets**: Settings and Add source only; a source's page links to Settings. Both are covered.
- **Texts**: the warning is true whenever Google confirms; the "did not confirm" text is also literally true when Google was not
  asked (unreadable token, grant replaced three times). The added sentences carry the owner's answer quoted in ticket.md.
- **Points 1 and 3**: the committed main code matches D1 and D2 (`sheetsText`, `isUpstream`, `claimRefusalCheck`, claim after
  the token comparison). The plan edits removed only wording there.
- `openspec validate google-sheets-before-switch-on --strict`: valid.

### Stated selection criterion

For D3: "revoke first and delete after (a hanging Google delays the deletion); a background retry (it would have to keep the token the
user asked Helio to delete); an always-`200` body (it breaks the documented `204` for no gain)."
For D2: "It keeps the first check immediate, but needs a migration (V181) for a delay of at most 10 minutes that changes no
message. The driver asked for no migration where possible." and "a time limit in process memory. It does not hold across instances
or a restart."
For D1: "Two texts, because the causes differ". For the retry: "it is specified and helps with a per-minute quota."

### Prior change requests

- skeptic-design-1.md #1: "**The plan rests on a false statement: a Sheets read does not keep "one request per read" on a `429`.**"
  - "Required: decide it in design.md and correct proposal.md." — RESOLVED (design.md D1 last paragraph; proposal.md Non-goals)
  - "say that the engine surfaces try up to 4 times and that the text appears after the last one; say it in the delta spec and
    `GOOGLE-SHEETS.md`" — RESOLVED (delta scenario "Google limits the requests"; `GOOGLE-SHEETS.md` lines 51 to 55)
  - "state in task 2.1 how the spec measures it" — RESOLVED (task 2.1)
- skeptic-design-1.md #2: "**The list of tests that pin today's behaviour is incomplete, and two of the missing ones are the
  token-redaction proofs.**" "Required: add both to the list and to a task, and state that their fixture moves to a status that
  still quotes the reply (for example `409`) with the `[redacted]` assertions kept." — RESOLVED (design.md Planner Notes; task 2.4)
- skeptic-design-1.md #3: "**Say which grants are aged, so that the replaced-token test does not become empty.**" "Required: name
  these two in tasks.md with what each needs."
  - the reconnected grant and the "drop the token comparison" mutation — RESOLVED (tasks 2.5 and 2.6; design.md last bullet)
  - "`GoogleSheetsSourceFlowSpec.scala:238-245`" — RESOLVED (task 2.5)
- skeptic-design-2.md: CONFIRM, no change requests.

### Criterion drift

D1 and D2: refinement. The line that "Unavailable" is wrong for a quota was dropped as a separate sentence; the reason (the causes
differ) stays. D3 is new with point 2, so there is no earlier criterion for it.

### Verdict: CONFIRM

### Non-blocking notes

1. **Say what happens to "Sign in with Google".** Login uses the same Google client (`googleClientId` in `Main.scala`,
   `OAuthRoutes`), so ending the project's access also removes the login consent. Nothing breaks: login stores no Google token and only
   asks for consent again the next time. Neither design.md nor task 1.10 mentions it; add one sentence to D3, `GOOGLE-SHEETS.md` and
   the pull request, so the owner sees it.
2. Google adds that "it might take some time before the revocation has full effect". Put it beside the `204` in the contract skill.
3. `revokeEndpoint`: say what happens when the last segment is not `token`. It must fail or answer `false`, never fall back to Google.
4. In `useOAuthGrant.disconnect` set the notice before the status is read again, so that Settings shows it together with the text that
   takes focus, also when that read fails.
5. After the deadline, discard or cancel a reply that arrives late, so it doesn't hold a connection of the revoke pool. The "reply that
   never ends" case of 3.1 is the place to see it.
6. A `DELETE` repeated after an unconfirmed one answers `204`, because there is no grant any more. Say in the contract skill that `204`
   then means "nothing stored here", not "Google confirmed".
