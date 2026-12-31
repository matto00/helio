## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 37eb84ab50e8be93d94681fea15e845e9ad264a0; the plan itself is untracked. Scope: ticket points 1 and 3.
Point 2 is parked, and ticket.md, proposal.md and design.md each say so openly. Everything below is from reading code; no test
was run at this gate.

### What I verified (with evidence)

- **Retry facts the plan now states.** `RestRetrier` uses `rateLimit.getOrElse(Defaults)` (`RestRetry.scala:101`); `fetchInUnit`
  goes through `fetchWithRetry`; preview, infer and the test do not (`signedFirstPage`, `signedTest`). `503` is retried only with
  `retryOn503` (line 106). Matches proposal.md (Non-goals) and design.md D1.
- **The text can appear after retries.** `RestSignIn.mark` runs before the retry branch (`RestRequestIssuer.scala:216-223`), and all
  attempts of one read share one credential, so the last status is right after the final `429` and after an early stop.
- **`5xx` and `429` in the map.** `sheetsRefusal` is the only place a status becomes a text; `reported` calls it only for a failed
  `oauth2` read, so a later `200` clears an earlier `429`. Infer, test, create and paged paths all pass through it.
- **Status `503`.** `isUpstream` feeds `SourceReadLimits.isBusyError`, which `SourceReadRefusal` reads; `isMessage` covers a run.
- **Reconnect is not offered** for either text: `GoogleSheetsConnectionNotice.tsx:32` matches "reconnect Google Sheets" only.
- **The claim (D2).** One conditional `UPDATE` keyed on `user_id` under the owner policy of V165; `updated_at` is `NOT NULL`. The
  claim takes the access credential id that the same lookup compared, so a reconnect in between changes nothing. The pattern is
  the one of `ConnectorOAuthRepository.expireAfterRefusal` (line 200).
- **Fake timing is feasible.** The driver takes `retryTiming`, and `testsupport/FakeRetryTiming.scala` already gives a sleep that
  only advances a fake clock, which the read's time limit also uses. No production change is needed for task 2.1.
- **Tests that pin today's behaviour.** I searched the backend specs that mention Sheets for `5xx` and `429` fixtures and for
  callers of `refused`. All that change are now named: `GoogleSheetsReadMessageSpec`, `GoogleSheetsRefreshSpec`,
  `GoogleSheetsDriverReadSpec`, `GoogleSheetsSourceFlowSpec`, `GoogleSheetsRefusalSpec`, `GoogleSheetsMessagesSpec`.
- **Delta spec.** Compared with `openspec/specs/google-sheets-source/spec.md`: only intended lines differ; no scenario is lost.

### Stated selection criterion

For D2: "It keeps the first check immediate, but needs a migration (V181) for a delay of at most 10 minutes that changes no
message. The driver asked for no migration where possible." and "A time limit in process memory. It does not hold across
instances or a restart."
For D1: "Two texts, because the causes differ" and "'Unavailable' is wrong for a quota." For the retry: "it is specified, it helps
with a per-minute quota, and the smaller change is to leave it."

### Prior change requests

- skeptic-design-1.md #1: "**The plan rests on a false statement: a Sheets read does not keep "one request per read" on a `429`.**"
  — RESOLVED. Option (a) was chosen. By part:
  - "decide it in design.md and correct proposal.md" — RESOLVED (design.md D1, "The retry of a `429` stays as it is"; proposal.md
    Non-goals, "already send up to 4 requests under the default rate-limit settings").
  - "say that the engine surfaces try up to 4 times and that the text appears after the last one; say it in the delta spec and
    `GOOGLE-SHEETS.md`" — RESOLVED (design.md D1; delta scenario "Google limits the requests", its `AND` line; task 1.6).
  - "state in task 2.1 how the spec measures it (an injected `RestRetryTiming` with a fake sleep, an expected request count per
    surface, the `<= 1` rule kept for every other cause)" — RESOLVED (task 2.1 states all three; the counts, 4 and 1, match the code).
- skeptic-design-1.md #2: "**The list of tests that pin today's behaviour is incomplete, and two of the missing ones are the
  token-redaction proofs.**" "Required: add both to the list and to a task, and state that their fixture moves to a status that
  still quotes the reply (for example `409`) with the `[redacted]` assertions kept." — RESOLVED (design.md Planner Notes, third
  bullet; task 2.4). `409` has no fixed text and takes the same quoting path as the `500` did.
- skeptic-design-1.md #3: "**Say which grants are aged, so that the replaced-token test does not become empty.**" "Required: name
  these two in tasks.md with what each needs."
  - "The reconnected grant must be aged past 10 minutes before the awaited `checkEnded(AccessToken1)`" — RESOLVED (design.md last
    bullet, task 2.5).
  - "'drop the token comparison' belongs in the mutations of 2.5" — RESOLVED (now task 2.6). With the grant aged this mutation does
    turn the test red, because the claim would then succeed on the reconnected credential.
  - "`GoogleSheetsSourceFlowSpec.scala:238-245` expects a refresh right after a `401` on a grant that can be younger than 10
    minutes" — RESOLVED (task 2.5, "`GoogleSheetsSourceFlowSpec`'s 401 test").

### Criterion drift

Unchanged for D1's two texts and for D2. One addition, for a choice round 1 asked for (leave the retry alone): refinement.

### Verdict: CONFIRM

### Non-blocking notes

- The delta's line "shows it only after the retries of its rate-limit settings were used up" is narrower than design.md, which
  rightly adds the early stop when Google's `Retry-After` is longer than the allowance. Add "or could not be made" while the spec
  is still being edited.
- Use a separate rig for each status in task 2.1: `everySurface` expects exactly one stored run error per pipeline.
- `GoogleSheetsDriverReadSpec:195` also asserts the prefix `HTTP 500:`. It becomes `HTTP 409:`; that is the only assertion there
  that may change.
- Correct line 50 of `GOOGLE-SHEETS.md` ("`429` and `5xx` quote Google, so they stay out of a run's error") and the "soon stops
  reading as connected" near line 55; both become false. Task 1.6 covers the file but does not name these lines.
