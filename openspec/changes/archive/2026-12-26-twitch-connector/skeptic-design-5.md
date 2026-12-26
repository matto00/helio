## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed at HEAD aa1568811afd71aeb07b6d20794e2ff0a86f6f2e; the change directory is untracked. `prior-reports.sh` answered `READY count=4`; all four reports were read in full. Everything below was read from source; nothing was run against a database.

### What I verified (with evidence)

- **How a failed read reaches a pipeline run: GAP.** See change request 1. Rounds 1 to 4 missed it.
- **Brand order (D10, delta, task 3.5): fixed.** `twitch` directly before `google_sheets` keeps every `last` assertion and the "generic brands first" rule in `ConnectorBrandRegistrySpec`, and
  "offer the Sheets brand, last" in `FeatureFlagSheetsRoutesSpec`. HEL-604's branch puts `webhook` in the same place, so the text holds after it lands. The narrowed provider rule still refuses the four broken Sheets copies that spec tests.
- **C6 exception: right and sufficient.** Among the Sheets specs, only `FeatureFlagSheetsRoutesSpec` holds exact flag maps. The frontend's uses of a brand's `oauthProvider` all create an `oauth2` Connector, as D10 says.
- **State store (D3): fixed.** The fixture and `GoogleSheetsStatePredicateSpec` construct `new GoogleSheetsGrantStateRepository(ctx)(ec)`, which the thin class keeps.
- **D6 rule 4: sound.** A replaced claim can only follow a check that got no answer or a holder that died: a 200 is caught by rule 3 and a 401 by rule 2.
- **D8: consistent with HEL-2265 and the driver ruling** (`overnight-queue-2026-12-17.md` lines 553 to 555). The inventory cites HEL-1301 at lines 5 and 113, as D8 says.
- **Migration:** `git ls-remote` gives origin/main = aa1568811, which ends at V169. V170 has V169's list plus `webhook` and grants to `helio_privileged` explicitly. V161 grants `SELECT, UPDATE ON users`.
- **`PinnedExchange`, `RunHeartbeatActor`, Sheets refresh order, the BigQuery deadline race:** as the design says.
- **U1 to U6:** nothing relies on one of them being settled one way.
- **Checks:** `openspec validate --strict` says the change is valid; `check-openspec-hygiene.mjs` exits 0.

### Stated selection criterion

For the source kind: "Twitch cannot be one, because an offline channel must read as one row and every dataset has a schema that does not depend on the reply."
For the refresh lock: "Rejected: `SELECT ... FOR UPDATE` around the call (holds a pool connection for seconds) and an in-process lock (two instances)."

### Prior change requests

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

### Criterion drift

Unchanged. Both criteria read as rounds 1 to 4 recorded them.

### Verdict: REFUTE

One defect. It is small to fix, but built as planned it fails two acceptance criteria where users mostly read a source: in a pipeline run.

### Change Requests

1. **In a pipeline run, the reconnect, rate-limit and every other Twitch message except "off" would be replaced by "Pipeline execution failed".**
   - The mechanism: an engine load turns a driver's `Left(err)` into a `SourceReadLimitException` only when `SourceReadLimits.isLimitError(err)` recognises the text, and into a plain `IllegalArgumentException` otherwise (`EngineSourceLoadOps.scala`, the
     `bigquery`, `gcs` and `s3` arms). `PipelineRunTerminalWrites` and `PipelineRunSupport.executionFailureError` keep the message of the first and write the constant "Pipeline execution failed" for the second. `PipelineRunServiceSourceExecutionSpec` pins that constant.
   - The plan: task 3.4 registers only the "off message in `isLimitError`", and D7 lists the messages without saying how a run shows them. An executor copying the `s3` arm, as task 3.4 says, gets the generic text for all of the others.
   - What breaks: the ticket's "A revoked grant gives a clear \"reconnect\" message" and "A Twitch rate-limit answer is retried within bounds, then reported in plain words"; the grant spec's "that read and every later one SHALL fail with a message telling the user to
     reconnect"; the source spec's "Rate limits and failures are bounded and plain" and its wrong-account scenario. A scheduled run is where a user is most likely to meet a revoked grant.
   - The tests would not catch it: 5.4 and 5.7 do not name a run, and 5.9 names one only for the off message.
   - Required:
     - In D7, say how each fixed message reaches a run's error log, a dry run and a step preview unchanged. For example, one `TwitchMessages.isMessage` that `isLimitError` calls, as `MultiObjectMessages.isMessage` does. The rate-limit and wrong-account texts have variable parts, so match them by a fixed prefix.
     - Say which HTTP status follows. A text that `isLimitError` recognises is answered as `422` instead of `502` by `SourceReadRefusal` (or `503` if classed as busy). Choose for "reconnect", "not connected", "rate limited" and "unavailable", or keep "unavailable" an upstream `502` and say
       how a run still shows its text.
     - Update task 3.4, and extend 5.4 and 5.7: the primary source of a real run ends with the reconnect message, and with the rate-limit message, in the run's `errorLog`, never "Pipeline execution failed". Do the same for not connected and wrong account.

### Non-blocking notes

- D6: say that a 200's result is written in the statement that releases the claim, or before it. If the claim is released first, a waiter polling in between takes rule 4 and fails although the token is good.
- D5 and D6 do not say which clock judges "the access token is expired", or whether there is a margin. Sheets refreshes 60 s early by the backend's clock. `access_expires_at = now()` is the database's clock, so with no margin a backend whose clock is
  slightly behind reads a refused token as still valid and falls to rule 4. A 60 s margin on reads, or the database clock, settles both.
- D8's list of what blocks a user delete leaves out the assistant and authoring tables, but points to the full list. Fine as it is.
- Sheets' own revoked message has the same run-time gap on main today (it is not in `isLimitError`). That is outside this ticket; report it to the driver.
