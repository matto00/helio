## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD aa1568811afd71aeb07b6d20794e2ff0a86f6f2e; the change directory is untracked. `prior-reports.sh` answered `READY count=2`. Everything below was read from source; nothing was run against a database.

### What I verified (with evidence)

- **Pipeline deletion fix (D8, task 3.6): sound.**
  - Only two production sites delete `pipelines` rows: `PipelineWriteOps.delete` and `WorkspaceTeardownRepository` line 164. Neither clears `node_snapshots`.
  - All three production callers of the snapshot overwrite are covered: two in `RunSucceededWritesChain` (both pass `runGuardAction`) and one in `PipelineRunBackfill`.
  - `runGuardAction` takes the pipeline row `FOR KEY SHARE` first, then fails with `RunNoLongerOpen(Missing)` when the run row is gone. Transactions use the default isolation level, so a delete that waited on the row lock sees the
    rows a run has just committed, and a run that waited sees the pipeline and its run gone.
  - The backfill guard is a plain read today (`PipelineWriteAccess.requireAction`, which fails with `PipelineGone`), as D8 says. Its own comment asks to be placed after the pipeline-row lock, so the planned lock fits.
  - The delete policy is `helio_can_access_pipeline(pipeline_id)` (V94:318). D8 deletes the snapshots before the pipeline row, so the policy still passes.
  - Lock order holds: panels first, then the pipeline rows, as O* in `PipelineDefinitionLocks` requires.
  - Output history, payload history, insights, alert events, `binary_refs`, runs and roots all cascade from pipelines or Outputs.
- **Brand rule (D10, task 3.5): sound.** Narrowing the provider rule to kind `rest_api` leaves Sheets checked and lets `twitch` pass. The connector-brands main spec states no provider rule, so an ADDED requirement contradicts nothing.
- **15 s read limit (D7): sound.** `BigQueryConnectorDriver` races the read against a timer with `firstCompletedOf`, as D7 says. `PinnedExchange.TeardownBound` is 5 s.
- **Validation capacity (D6): arithmetic correct.** 50 checks at 10 s over 4 workers is about 125 to 130 s plus the 60 s gap, so about 16 a minute.
- **Waiting reads when a validation gets a 401 (D6): CONTRADICTION.** See change request 1.
- **HEL-1301 is the wrong citation: TRUE.** Commit 5986340c5 shows HEL-1301 is the e2e throwaway-user teardown; lines 5 and 113 of the inventory cite it. That HEL-562 is the right ticket I could not check: nothing in the repository names it.
- **U1 to U6:** nothing relies on one of them being settled one way.
- **Migration:** origin/main (local ref) ends at V169.

### Stated selection criterion

For the source kind: "Twitch cannot be one, because an offline channel must read as one row and every dataset has a schema that does not depend on the reply."
For the refresh lock: "Rejected: `SELECT ... FOR UPDATE` around the call (holds a pool connection for seconds) and an in-process lock (two instances)."

### Prior change requests

skeptic-design-1.md #1: "**Deleting a user does not cascade to pipelines, snapshots or history; the database refuses it.**"

- "Correct D8: what cascades from `users` (grant, states, credentials, sources), what blocks, and that Helio has no account deletion today (HEL-1301)." — RESOLVED (D8 "Deleting the Helio account"; the ticket number is now HEL-562).
- "Rewrite the requirement, scenario and task 5.10 so they are true and testable. ... The spec must name that order." — RESOLVED (round 2 left this open only because snapshots survived a pipeline delete; D8 and task 3.6 now delete them, and the
  scenario names the order).
- "Do not change the `NO ACTION` keys in V171 to make the scenario pass; that is HEL-1301's design." — RESOLVED (D8: "This change does not alter those keys").
- "The driver ruling (\"a test proves that deleting the Helio account removes the grant and the stored rows\") rests on the same false premise. Tell the driver." — RESOLVED as far as the artifacts show (ticket.md); I did not see the message.

skeptic-design-1.md #2: "**A validation claim can expire while its grant is still queued, so two instances can validate one token twice.**"

- "State that limit, and make the claim outlast the worst-case pass (...), with the arithmetic shown." — RESOLVED (D6 first bullet).
- "Give the claim an id, as the refresh lease has. Write a result (...) only if the claim and the token generation are still the ones the check started from." — RESOLVED (D3, D6 second bullet).
- "Extend test 5.5: a slow fake, two instances, a full batch, and exactly one validation per token." — RESOLVED (task 5.5).

skeptic-design-1.md #3: "**What a read does after a failed validation is unclear, and one reading blocks reads for up to a minute.**"

- "say which column change ends the wait on success, and that a finished check releases its claim whatever the outcome (or that waiters fail at once)." — RESOLVED (D6 "On read"). The same rule now mishandles a 401; that is new, change request 1.
- "Add a test for a read right after a failed validation." — RESOLVED (task 5.5).

skeptic-design-1.md #4: "**Background checks while the flag is off are undefined.**" ... "Required: pick one in D6 and the spec, give the reason, and cover it in 5.5 or 5.9." — RESOLVED (D6 "Who is checked"; spec scenario "Flag off for the owner"; task 5.5).

skeptic-design-1.md #5: "**V171 needs an explicit grant to `helio_privileged` for the validation claim.**" ... "Required: add the GRANT (SELECT and UPDATE on `twitch_grants`) to D3 and task 2.1, and have the non-superuser spec run the claim as `helio_privileged`
with the default privileges removed." — RESOLVED (D3, task 2.1).

skeptic-design-2.md #1: "**Deleting a pipeline does not delete its `node_snapshots` rows, so saved follower names outlive the pipeline and the user.**"

- "**(a), recommended:** plan the deletion. In `PipelineWriteOps.delete`, delete the pipeline's `node_snapshots` rows in the same transaction, after the ownership check and BEFORE the `pipelines` row" — RESOLVED (D8, both delete sites; task 3.6).
- "Say what happens when a run is still writing ... State the guard or lock that stops this, or name the gap." — RESOLVED (D8; checked against `runGuardAction` and the backfill guard above).
- "Add a design line, a task and a test that goes red on main today." — RESOLVED (D8, tasks 3.6 and 5.12).
- "It applies to every kind of source, so record it in the proposal and tell the driver." — RESOLVED for the proposal ("of any source kind"). The artifacts do not record that the driver was told; see the notes.
- "**(b):** if the driver rules (a) out of scope, ..." — RESOLVED: no longer applies, (a) was chosen.
- "Say that no existing orphans need cleaning for Twitch (no Twitch row exists yet), so no data migration joins V171." — RESOLVED (D8).

skeptic-design-2.md #2: "**The planned brand entry is rejected by the brand invariant.**"

- "Decide it in D10. ... The rule must still reject a `rest_api` `oauth2` brand with no provider." — RESOLVED (D10).
- "Add it to the delta and to task 3.5, with a test for both sides." — RESOLVED (delta scenario "Invariant"; task 3.5).
- "Plan to select Sheets by id there, and say that C6 (\"Sheets specs unedited\") does not cover this file, or place `twitch` before `google_sheets`." — RESOLVED (D10, task 3.5).
- "The comment on `ConnectorAuthType.OAuth2` (...) and the same line in the connectors README need updating." — RESOLVED (D10).

### Criterion drift

Unchanged. Both criteria read as rounds 1 and 2 recorded them.

### Verdict: REFUTE

One narrow defect, introduced by this round's D6 revision.

### Change Requests

1. **A read that waits on a validation fails as "unavailable" when Twitch answers 401, although the token is about to be refreshed successfully.** D6 now says that after a 401 the claim "is released before the refresh starts". A waiting read
   polls until "that claim is cleared ..., or the generation changes", and then has three outcomes: `last_validated_at` is fresh; "or the check failed, so fail as 'unavailable' with it"; or the claim expired. After a 401 the claim is cleared, the
   time is not fresh and the generation has not changed yet, so every waiting read takes the second branch. With several reads at once, the one that made the check refreshes and returns rows, and all the others show an error.
   - This contradicts twitch-oauth-grant "Expired tokens refresh once, unseen" ("finds its access token expired **or refused** SHALL refresh it and continue ... Other reads SHALL wait for its result") and the ticket's "An expired token refreshes
     without the user noticing". If the refresh token is refused, the waiters say "unavailable" where the grant spec wants the reconnect message.
   - The waiter cannot tell a 401 from a timeout, because D3 has no column that shows it, and there is a gap between the released claim and the taken lease. Task 5.5's "a waiting read fails with the check it waited for" would pin the wrong behaviour.
   - Required, in D6: make the 401 visible in the same statement that releases the claim. For example, set `access_expires_at` to now where the claim id and `refresh_credential_id` still match. A waiter that then finds the token expired follows D5 (claims the
     lease or waits for it), before the "check failed" rule applies. Taking the refresh lease in that statement also works. State the order of the waiter's rules.
   - If the refused token is marked expired, say what the background does next: a grant whose refresh then fails as "unavailable" is no longer due (due means an unexpired token), so the next read refreshes it. "Leaves it due" needs that exception.
   - Test in 5.5: several reads on two instances wait on one validation that answers 401; there is one refresh and every read returns rows. The same with a refused refresh token: every read gives the reconnect message. Limit "a waiting read fails with the
     check it waited for" to timeouts, 5xx and other non-401 answers.

### Non-blocking notes

- `ConnectorBrandRegistrySpec` depends on the last brand in three places, not two: line 29 also asserts `ids.last shouldBe "google_sheets"`. HEL-604's branch keeps all three.
- D10 says a brand whose own kind holds the grant "must name neither a provider nor a base URL". The delta only stops requiring them. Either add the prohibition to the delta or drop it from D10.
- The proposal's pipeline-deletion change is specified inside `twitch-source-connector`, though it holds for every source kind. A pipeline capability would be easier to find later.
- Tell the driver that pipeline deletion changes for every source kind, if that has not been done; ticket.md records only the account-deletion correction.
- Confirm in Linear that HEL-562 is the account-deletion ticket before the inventory is corrected to it.
