## Skeptic Report — design gate (round 6, skeptic-design-6.md)

Extra round with the scope the driver set: the round 5 change request, the two notes the plan took, and whether those edits broke anything. Reviewed at HEAD
aa1568811afd71aeb07b6d20794e2ff0a86f6f2e; the change directory is untracked. `prior-reports.sh` answered `READY count=5`; all five reports were read in full. Everything below was read from source; nothing was run against a database.

### What I verified (with evidence)

- **A run shows every Twitch message: sound.**
  - The `s3` arm of `EngineSourceLoadOps` turns a `Left(err)` into a `SourceReadLimitException` when `isLimitError(err)` is true, with `busy = isBusyError(err)`. Registering all the texts through `TwitchMessages.isMessage` therefore covers them all.
  - `PipelineRunTerminalWrites` writes `limit.getMessage` for that exception and `see.getMessage` for a step failure, whatever `busy` says. So the 503 texts reach `errorLog` too, for a primary or a secondary source.
  - A dry run and both step preview paths go through `PipelineRunSupport.executionFailureError`, and the sample through its `SourceReadLimitException` arm. Both keep the text.
- **Statuses: sound, and buildable as described.**
  - `SourceReadRefusal.fromConnectorError` checks `isLimitError` first, then `isBusyError`. The two upstream texts are in both, so they answer 503; the rest answer 422.
  - `.busy` is read in one place in main code (`SourceReadRefusal.fromThrowable`). Nothing in scheduling or automatic runs branches on it, so the new meaning has no side effect there.
  - "`502` was not chosen: the engine's exception can carry only limit or busy" is true. 503 is inside what the driver asked for.
  - `ServiceResponse` adds `Retry-After` from the error; `BusyRetryAfterSeconds` is 10.
  - `SourceReadLimits.scala` has 397 lines, as D7 says, and both functions have an existing line that can take the call.
- **Existing specs: no conflict.** The `source-read-limits` scenario "An upstream failure keeps 502" is about REST, and its requirement keeps the status an upstream failure "answers today", which a new kind does not have. The
  exact expectations of `SourceReadLimitClassificationSpec` are not touched by adding the two Twitch texts.
- **A 200 written with the release: sound.** One `UPDATE` by claim id can release the claim and set the result only where the generation still matches. A waiter then sees rule 3 (fresh) and never rule 4 after a good check.
- **Database clock and 60 s margin: sound.**
  - A 401 sets `access_expires_at = now()`, which the margin makes expired at once, so rule 2 is reached before rule 4.
  - The margin applies to the background's "unexpired" too, so both agree on who is due.
  - A token that enters the margin during a validation sends waiters to a refresh. The late result is then dropped by the generation check, and the refresh counts as a validation. No wait hangs and no refresh is doubled.
  - A refresh forced by a Helix 401 does not depend on expiry: D5's claim asks only for the same generation and no live lease.
- **Tasks and spec follow the design:** 3.4 names both functions; 5.4 covers the five texts in a real run and both statuses; the spec has the statuses and the scheduled-run scenario.
- **Checks:** `openspec validate --strict` says the change is valid; `check-openspec-hygiene.mjs` exits 0. origin/main is still aa1568811, whose last migration is V169.

### Stated selection criterion

For the source kind: "Twitch cannot be one, because an offline channel must read as one row and every dataset has a schema that does not depend on the reply."
For the refresh lock: "Rejected: `SELECT ... FOR UPDATE` around the call (holds a pool connection for seconds) and an in-process lock (two instances)."

### Prior change requests

The entries for rounds 1 to 4 were checked again against the current text of the artifacts, and the driver's queue file (lines 553 and 554) was read.

skeptic-design-1.md #1: "**Deleting a user does not cascade to pipelines, snapshots or history; the database refuses it.**"

- "Correct D8: what cascades from `users` (grant, states, credentials, sources), what blocks, and that Helio has no account deletion today (HEL-1301)." — RESOLVED (D8 "Deleting the Helio account").
- "Rewrite the requirement, scenario and task 5.10 so they are true and testable. ... The spec must name that order." — RESOLVED (D8 guarantees 1 and 2; tasks 5.10 and 5.12; the scenario names the order).
- "Do not change the `NO ACTION` keys in V171 to make the scenario pass; that is HEL-1301's design." — RESOLVED (D8: "This change does not alter those keys").
- "The driver ruling (\"a test proves that deleting the Helio account removes the grant and the stored rows\") rests on the same false premise. Tell the driver." — RESOLVED (driver's queue file, line 553).

skeptic-design-1.md #2: "**A validation claim can expire while its grant is still queued, so two instances can validate one token twice.**"

- "State that limit, and make the claim outlast the worst-case pass (claim in small batches or one grant as a worker frees up, or a longer claim), with the arithmetic shown." — RESOLVED (D6, first bullet).
- "Give the claim an id, as the refresh lease has. Write a result (`last_validated_at`, login, 401 handling) only if the claim and the token generation are still the ones the check started from." — RESOLVED (D3; D6, second bullet).
- "Extend test 5.5: a slow fake, two instances, a full batch, and exactly one validation per token." — RESOLVED (task 5.5).

skeptic-design-1.md #3: "**What a read does after a failed validation is unclear, and one reading blocks reads for up to a minute.**"

- "say which column change ends the wait on success, and that a finished check releases its claim whatever the outcome (or that waiters fail at once)." — RESOLVED (D6, rules 1 to 6).
- "Add a test for a read right after a failed validation." — RESOLVED (task 5.5).

skeptic-design-1.md #4: "**Background checks while the flag is off are undefined.**" ... "Required: pick one in D6 and the spec, give the reason, and cover it in 5.5 or 5.9." — RESOLVED (D6 "Who is checked"; scenario "Flag off for the owner"; task 5.5).

skeptic-design-1.md #5: "**V171 needs an explicit grant to `helio_privileged` for the validation claim.**" ... "Required: add the GRANT (SELECT and UPDATE on `twitch_grants`) to D3 and task 2.1, and have the non-superuser spec run the claim as
`helio_privileged` with the default privileges removed." — RESOLVED (D3, task 2.1).

skeptic-design-2.md #1: "**Deleting a pipeline does not delete its `node_snapshots` rows, so saved follower names outlive the pipeline and the user.**"

- "**(a), recommended:** plan the deletion. In `PipelineWriteOps.delete`, delete the pipeline's `node_snapshots` rows in the same transaction" — RESOLVED: no longer applies here; moved to HEL-2265 by the driver ruling, and the flag stays off until it is on main (D8, C10).
- "Say what happens when a run is still writing ... State the guard or lock that stops this, or name the gap." — RESOLVED: moved with it to HEL-2265.
- "Add a design line, a task and a test that goes red on main today." — RESOLVED: HEL-2265's; the Twitch side is D8 and task 5.12.
- "It applies to every kind of source, so record it in the proposal and tell the driver." — RESOLVED (proposal Non-goals; queue file, line 554).
- "**(b):** if the driver rules (a) out of scope, correct D8, the requirement, the scenario, task 5.10 and the form text to say that the last run's rows remain after the pipeline is deleted, and raise that to the driver" — RESOLVED: the texts are
  false only while HEL-2265 is missing, and D8 keeps the flag off for that time, so no user sees them or can store a Twitch row.
- "Say that no existing orphans need cleaning for Twitch (no Twitch row exists yet), so no data migration joins V171." — RESOLVED: still true; the general cleanup belongs to HEL-2265.

skeptic-design-2.md #2: "**The planned brand entry is rejected by the brand invariant.**"

- "Decide it in D10. ... The rule must still reject a `rest_api` `oauth2` brand with no provider." — RESOLVED (D10, delta).
- "Add it to the delta and to task 3.5, with a test for both sides." — RESOLVED.
- "Plan to select Sheets by id there, and say that C6 (\"Sheets specs unedited\") does not cover this file, or place `twitch` before `google_sheets`." — RESOLVED (the second option is taken: D10, delta, task 3.5).
- "The comment on `ConnectorAuthType.OAuth2` (\"Implemented for the `google_sheets` provider ONLY\") and the same line in the connectors README need updating." — RESOLVED (D10).

skeptic-design-3.md #1: "**A read that waits on a validation fails as \"unavailable\" when Twitch answers 401, although the token is about to be refreshed successfully.**"

- "make the 401 visible in the same statement that releases the claim. ... State the order of the waiter's rules." — RESOLVED (D6, second bullet and rules 1 to 6).
- "If the refused token is marked expired, say what the background does next" — RESOLVED (D6 "Outcomes").
- "Test in 5.5: several reads on two instances wait on one validation that answers 401; there is one refresh and every read returns rows. The same with a refused refresh token: every read gives the reconnect message. Limit \"a waiting read fails with the
  check it waited for\" to timeouts, 5xx and other non-401 answers." — RESOLVED (task 5.5).

skeptic-design-4.md #1: "**\"The brand list SHALL end with `twitch`\" cannot be built within the plan's own rules. Place `twitch` directly before `google_sheets` instead.**"

- "in D10, the connector-brands delta and task 3.5, put `twitch` after the last kind brand (`webhook` once HEL-604 lands, `s3` until then) and directly before `google_sheets`." — RESOLVED (all three).
- "If the last place is kept on purpose, give the reason ..." — RESOLVED: no longer applies.
- "In either case C6 needs one stated exception: the exact flag maps in `FeatureFlagSheetsRoutesSpec` ... must gain `twitchSource`" — RESOLVED (C6, D3).

skeptic-design-5.md #1: "**In a pipeline run, the reconnect, rate-limit and every other Twitch message except \"off\" would be replaced by \"Pipeline execution failed\".**"

- "In D7, say how each fixed message reaches a run's error log, a dry run and a step preview unchanged. ... The rate-limit and wrong-account texts have variable parts, so match them by a fixed prefix." — RESOLVED (D7 "Where messages show"; checked against the code above).
- "Say which HTTP status follows. ... Choose for \"reconnect\", \"not connected\", \"rate limited\" and \"unavailable\", or keep \"unavailable\" an upstream `502` and say how a run still shows its text." — RESOLVED (D7 "Statuses on direct
  requests": 422 for what the user can act on or must wait out, 503 for the two upstream texts, with the reason 502 was not taken; also in the source spec).
- "Update task 3.4, and extend 5.4 and 5.7: the primary source of a real run ends with the reconnect message, and with the rate-limit message, in the run's `errorLog`, never \"Pipeline execution failed\". Do the same for not connected and wrong account." —
  RESOLVED (task 3.4; task 5.4 holds all of these run cases, plus unavailable, so 5.7 did not need them).

### Criterion drift

Unchanged. Both criteria read as rounds 1 to 5 recorded them.

### Verdict: CONFIRM

### Non-blocking notes

- The source spec says a direct request answers "`422` for every other Twitch message", while create without a grant answers `400` and the flag refusals `403`. The specific requirements win, but "a direct read" would be exact.
- "Twitch sent an answer Helio could not read" is the one upstream text that 5.4 does not name. Add it to the run and 503 cases, or to 5.6.
- Besides the comments in `SourceReadLimits.scala`, the header comment of `SourceReadRefusal` ("left to the caller, which answers 502") and the helio-api-contract skill's line on the busy refusals describe 503 as server capacity only. Update both with task 6.1.
- `source-read-limits` could gain one sentence that Twitch's two upstream texts also answer 503. The Twitch spec already states it, so this is optional.
