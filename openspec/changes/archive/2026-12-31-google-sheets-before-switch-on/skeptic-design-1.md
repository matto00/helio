## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 37eb84ab50e8be93d94681fea15e845e9ad264a0; the plan itself is untracked. Scope: ticket points 1 and 3.
Point 2 is parked and the artifacts say so openly (ticket.md, proposal.md, design.md), so its absence is not a finding.
Everything below is from reading code; no test was run at this gate.

### What I verified (with evidence)

- **D2, two instances and a burst.** Holds. `claimRefusalCheck` is one conditional `UPDATE` on the row whose key is
  `user_id`. A second instance blocks on the row, re-evaluates `updated_at <= now() - interval '10 minutes'` and changes
  nothing. If the first instance has stored its new token, `access_credential_id` differs too (`storeRefreshed`,
  `GoogleSheetsGrantRepository.scala:112-114`).
- **D2, crash or failure after the claim.** The claim commits before Google is asked, so it is spent. The next check comes
  after 10 minutes. The design says so.
- **D2, reconnect in the middle.** Between the comparison and the claim: `access_credential_id` has changed, no claim.
  Between the claim and the refresh: the old refresh credential is deleted, so `decryptForUse` finds none. During the
  refresh: `storeRefreshed` and `removeIfRefreshCredential` compare the refresh credential under the lock. A newer grant is
  never harmed.
- **D2, row-level security.** The policy is `user_id = app.current_user_id` for `USING` and `WITH CHECK` (V165);
  `withUserContext` sets it in the same transaction; the check runs with `connector.ownerId`. An own-row `UPDATE` passes.
- **Same guarantee as the REST sign-in** (`ConnectorOAuthRepository.expireAfterRefusal`): yes, at most one per 10 minutes
  over all instances.
- **Young-token trade-off.** Acceptable and disclosed. The read's text does not change, and
  `GoogleSheetsConnectionNotice.tsx:32` offers Reconnect from that text while the status is still `connected`. The cost is a
  stale `connected` for a bounded time.
- **`updatedAt` consumers.** `helio-mcp/src/helioApi/googleSheets.ts` reads `connected` only; no frontend code uses the
  value. In the backend only the grant repository and the status route touch it.
- **Consumers of the new `503`.** `SourceReadLimits.isBusyError` and `SourceReadRefusal` give `503` with `Retry-After: 10`;
  the MCP client has no `503` retry; the frontend's Sheets notice already handles an outage text. `isMessage` and
  `isUpstream` are the right two places.
- **Red today.** `5xx` on every surface: red (`502` or the generic text). `429`: red. Log line for `429`/`5xx`: red. Refused
  reads one after another, and two overlapping provider instances: red. One variant cannot be red, see the notes.
- **Delta spec** compared with `openspec/specs/google-sheets-source/spec.md`: no existing text or scenario is lost.

### Stated selection criterion

For D2: "It keeps the first check immediate, but needs a migration (V181) for a delay of at most 10 minutes that changes no
message. The driver asked for no migration where possible." and "A time limit in process memory. It does not hold across
instances or a restart."
For D1: "Two texts, because the causes differ" and "'Unavailable' is wrong for a quota."

### Verdict: REFUTE

### Change Requests

1. **The plan rests on a false statement: a Sheets read does not keep "one request per read" on a `429`.**
   proposal.md (Non-goals) says: "Retrying a busy Google automatically; a Sheets source takes no `rateLimit` setting and keeps
   one request per read." In the code an absent `rateLimit` means the defaults, not "off":
   - `GoogleSheetsSourceConfig.scala:40` stores `rateLimit = None`.
   - `RestRetrier` uses `rateLimit.getOrElse(RestRateLimit.Defaults)` (`RestRetry.scala:101`), with `DefaultMaxRetries = 3`
     and `DefaultMaxWaitSeconds = 60` (`RestRateLimit.scala:20-25`).
   - `fetchInUnit` calls `fetchWithRetry` for every unpaged engine read (`RestApiConnectorDriver.scala:275,286-300`). Nothing
     exempts an `oauth2` Connector.
   - `openspec/specs/rest-source-rate-limit/spec.md` requires it ("A pipeline-run read retries HTTP 429": run, dry run, sample,
     step and Output previews).

   So a run, dry run, sample or step preview that meets a `429` sends up to 4 requests and waits (backoff bases 1 s, 2 s and
   4 s, or Google's `Retry-After`, up to 60 s in total) before it fails. Preview, refresh, infer, test and create use one
   request. Consequences for the plan:
   - Task 2.1 cannot pass as written. `everySurface` asserts `requests.size should be <= 1` per surface
     (`GoogleSheetsReadFixture.scala`), and `readRoutes` builds the driver with the live retry clock, so each such surface
     also sleeps for real.
   - An executor who meets this has to choose between changing production behaviour and loosening the assertion. The plan must
     choose.

   Required: decide it in design.md and correct proposal.md.
   (a) If the existing retry stays (it is specified behaviour and the smaller change): say that the engine surfaces try up to
   4 times and that the text appears after the last one; say it in the delta spec and `GOOGLE-SHEETS.md`; and state in task
   2.1 how the spec measures it (an injected `RestRetryTiming` with a fake sleep, an expected request count per surface, the
   `<= 1` rule kept for every other cause).
   (b) If Sheets is to send one request only: that is a new production change. Name the file, add a delta for
   `rest-source-rate-limit`, and add its test.

2. **The list of tests that pin today's behaviour is incomplete, and two of the missing ones are the token-redaction proofs.**
   design.md (Planner Notes) names three. These also depend on a `500` that quotes Google's reply:
   - `backend/src/test/scala/com/helio/domain/connectors/GoogleSheetsDriverReadSpec.scala:65,195-196` (`/broken` answers `500`;
     expects `HTTP 500:` and `[redacted]`).
   - `backend/src/test/scala/com/helio/services/sources/GoogleSheetsSourceFlowSpec.scala:98,232-235` (`broken` answers `500`;
     expects `[redacted]` in `fetchError`).

   Both turn red with D1. The tempting repair, expecting the new fixed text, would delete the only proof that the token is
   redacted from a quoted reply. Required: add both to the list and to a task, and state that their fixture moves to a status
   that still quotes the reply (for example `409`) with the `[redacted]` assertions kept.

3. **Say which grants are aged, so that the replaced-token test does not become empty.** Task 2.4 says only "Age the grant in
   the specs that check a grant stored moments before".
   - `GoogleSheetsRefusalSpec` "leave a grant that replaced the refused token alone" expects 0 refreshes. After D2 it passes
     even with the token comparison removed, because the reconnect has just written `updated_at`. The reconnected grant must be
     aged past 10 minutes before the awaited `checkEnded(AccessToken1)`, and "drop the token comparison" belongs in the
     mutations of 2.5.
   - `GoogleSheetsSourceFlowSpec.scala:238-245` expects a refresh right after a `401` on a grant that can be younger than 10
     minutes. It breaks with D2 and is not named.

   Required: name these two in tasks.md with what each needs.

### Non-blocking notes

- Task 2.3, "the same refused token starts one refresh, also when both calls overlap": one after the other with a refresh that
  works is already green today, because the stored token has changed. Use a failing refresh for the sequential case, and hold
  the refresh open for the overlapping one, so that both are red first. State which cases are guards.
- The text for `429` says "try again in a few minutes" while the response carries `Retry-After: 10`. Harmless; know it.
- D1's "The last status decides, also when the read ends in another error after such an answer" is right for retries too: a
  read whose retry wait passes its limit still ends in the `429` text. Worth a sentence once request 1 is settled.
- D2 could say that a refresh of an expired token also starts the 10 minutes, so the young-token window recurs about hourly for
  an active user, not only after a connect. The text "a connect or a refresh" implies it.
